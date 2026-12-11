package com.digitalpetri.swingagent;

import java.io.IOException;
import java.io.InputStream;
import java.lang.instrument.Instrumentation;
import java.lang.reflect.InvocationTargetException;
import java.nio.file.Path;
import java.security.ProtectionDomain;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BooleanSupplier;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;
import java.util.jar.JarInputStream;
import org.jspecify.annotations.Nullable;

/**
 * Entry point for {@code -javaagent:swing-agent.jar}.
 *
 * <p>This class is the only one in the agent jar's own class path, so it is the only one an
 * application's class loader sees. The rest of the agent rides inside the jar as one jar under
 * {@code lib/}. It is read into memory and its classes are defined from there, by a class loader
 * whose parent is the platform loader: the agent links against the JDK and nothing else, and
 * nothing of it can be loaded by the application by accident.
 *
 * <p>The agent is a guest in the application's JVM:
 *
 * <ul>
 *   <li><b>It says at once what it can't work with.</b> A missing token, a port that is no port, or
 *       a Java runtime without the JDK's HTTP server is one line on stderr before anything else,
 *       since an application with no UI would otherwise never be told.
 *   <li><b>It waits for the application.</b> Beyond that it does nothing until the application's
 *       event thread exists. Until then the application's {@code main} may still be setting the
 *       time zone, logging or the look and feel, and anything the agent touched first would settle
 *       them for good. An application that never has a UI is waited for as long as it runs, is
 *       given no port, and hears nothing of it.
 *   <li><b>There is one of it.</b> Given to a JVM twice, the second does nothing, and says nothing:
 *       where every JVM of a container is given the agent, a launcher that names it too is no news.
 *   <li><b>It never takes the application down.</b> Startup runs on a daemon thread and reports a
 *       failure as one line on stderr.
 *   <li><b>It writes no file.</b> Nothing is unpacked, so there is nothing to lock, to remove when
 *       the JVM exits, or to clean up after a JVM that did not exit normally.
 * </ul>
 */
public final class Agent {

  private static final String SERVER_CLASS = "com.digitalpetri.swingagent.server.AgentServer";

  /** Where in the agent jar the jar of the agent's other classes is. */
  private static final String LIBRARIES = "lib/";

  /** The module of the JDK that holds its HTTP server, which the agent's server is built on. */
  private static final String HTTP_SERVER_MODULE = "jdk.httpserver";

  /** What the version is called where no jar says. */
  private static final String UNRELEASED = "dev";

  /** The event thread's class is not public. Its name is how any code but AWT's own can know it. */
  private static final String EVENT_THREAD_CLASS = "java.awt.EventDispatchThread";

  private static final long EVENT_THREAD_POLL_MS = 100;

  /**
   * After how long without an event thread the agent looks for one less often. An application that
   * has shown nothing for a minute is likely one that never will, and the agent in it should cost
   * it next to nothing.
   */
  private static final long LOOK_LESS_OFTEN_AFTER_MS = 60_000;

  private static final long EVENT_THREAD_SLOW_POLL_MS = 1000;

  /** Set by the first agent to load in this JVM. Every later one finds it set. */
  private static final AtomicBoolean LOADED = new AtomicBoolean();

  private Agent() {}

  /**
   * Where the server listens and what it demands from callers, read from the environment.
   *
   * @param host the interface to bind; {@code 0.0.0.0} binds all of them.
   * @param firstPort the first TCP port to try. The agent takes the first of the range that is
   *     free.
   * @param lastPort the last TCP port to try, which is the first again where one port is meant.
   * @param token the bearer token every request must present.
   * @param ownDisplay whether the display the application is on is the application's own, as a
   *     container's is, and not a person's. Only then does the agent move its pointer, press its
   *     keys and read its screen.
   */
  record Settings(
      String host,
      int firstPort,
      int lastPort,
      String token,
      boolean ownDisplay,
      @Nullable String pluginDirectory) {

    static final String HOST_VARIABLE = "SWING_AGENT_HOST";
    static final String PORT_VARIABLE = "SWING_AGENT_PORT";
    static final String TOKEN_VARIABLE = "SWING_AGENT_TOKEN";
    static final String OWN_DISPLAY_VARIABLE = "SWING_AGENT_OWN_DISPLAY";
    static final String PLUGIN_DIR_VARIABLE = "SWING_AGENT_PLUGIN_DIR";

    static final String DEFAULT_HOST = "127.0.0.1";

    /**
     * A range by default, so that a second application given the same settings as the first, as
     * every JVM of a container is, has a port to take.
     */
    static final int DEFAULT_FIRST_PORT = 7800;

    static final int DEFAULT_LAST_PORT = 7815;

    /** More ports than this is no range of the agent's: a caller has to ask each who is there. */
    static final int MAX_PORTS = 256;

    private static final int MAX_PORT = 65535;

    /**
     * @throws IllegalStateException if the token is missing or is not ASCII, or the port is neither
     *     a port nor a range of ports. The agent refuses to serve without a token rather than serve
     *     unauthenticated.
     */
    static Settings from(Map<String, String> environment) {
      String token = environment.get(TOKEN_VARIABLE);

      if (token == null || token.isBlank()) {
        throw new IllegalStateException(
            TOKEN_VARIABLE + " is not set; refusing to serve without a bearer token");
      }

      // A header is bytes, and which bytes stand for a letter outside ASCII is for each client to
      // guess. A
      // token with one in it would be taken from some clients and refused from others. The token
      // itself is
      // never written out.
      if (!token.trim().chars().allMatch(c -> c > ' ' && c <= '~')) {
        throw new IllegalStateException(
            TOKEN_VARIABLE
                + " holds a character that is not visible ASCII; refusing to serve with a token"
                + " that clients would not all send the same way");
      }

      String host = environment.getOrDefault(HOST_VARIABLE, DEFAULT_HOST).trim();

      int[] ports = ports(environment.get(PORT_VARIABLE));

      return new Settings(
          host.isEmpty() ? DEFAULT_HOST : host,
          ports[0],
          ports[1],
          token.trim(),
          ownDisplay(environment.get(OWN_DISPLAY_VARIABLE)),
          pluginDirectory(environment.get(PLUGIN_DIR_VARIABLE)));
    }

    /**
     * The directory plugins' jars are in, as it was named; null if none was. It is not looked at
     * here.
     */
    private static @Nullable String pluginDirectory(@Nullable String value) {
      return value == null || value.isBlank() ? null : value.trim();
    }

    /**
     * The application's own only when its launcher says so. What says neither is refused: a
     * launcher that meant yes must not get no, and one that meant no must never get yes.
     */
    private static boolean ownDisplay(@Nullable String value) {
      String said = value == null ? "" : value.trim();

      if (said.isEmpty() || said.equalsIgnoreCase("no")) {
        return false;
      }

      if (said.equalsIgnoreCase("yes")) {
        return true;
      }

      throw new IllegalStateException(OWN_DISPLAY_VARIABLE + " is neither yes nor no: " + value);
    }

    /**
     * One port, as {@code 7800}, or a range, as {@code 7800-7815}. And 0, which lets the operating
     * system choose: then only the line the agent writes says which port it is.
     *
     * @return the first port and the last.
     */
    private static int[] ports(@Nullable String value) {
      if (value == null || value.isBlank()) {
        return new int[] {DEFAULT_FIRST_PORT, DEFAULT_LAST_PORT};
      }

      String said = value.trim();
      int dash = said.indexOf('-');

      try {
        if (dash < 0) {
          int port = Integer.parseInt(said);

          if (port >= 0 && port <= MAX_PORT) {
            return new int[] {port, port};
          }
        } else {
          int first = Integer.parseInt(said.substring(0, dash).trim());
          int last = Integer.parseInt(said.substring(dash + 1).trim());

          if (first >= 1 && first <= last && last <= MAX_PORT) {
            if (last - first >= MAX_PORTS) {
              throw new IllegalStateException(
                  PORT_VARIABLE + " is a range of more than " + MAX_PORTS + " ports: " + value);
            }

            return new int[] {first, last};
          }
        }
      } catch (NumberFormatException e) {
        // Reported below, with the value as it was given.
      }

      throw new IllegalStateException(
          PORT_VARIABLE
              + " is neither a port from 0 to "
              + MAX_PORT
              + " nor a range of ports, as 7800-7815 is: "
              + value);
    }
  }

  /**
   * Called by the JVM before the application's {@code main}, for {@code -javaagent}.
   *
   * @param args the agent's arguments. It takes none: its configuration is the process environment.
   * @param instrumentation unused.
   */
  public static void premain(@Nullable String args, Instrumentation instrumentation) {
    load();
  }

  /**
   * Called by the JVM when the agent is attached dynamically to a running application.
   *
   * @param args the agent's arguments. It takes none: its configuration is the process environment.
   * @param instrumentation unused.
   */
  public static void agentmain(@Nullable String args, Instrumentation instrumentation) {
    load();
  }

  /** Starts the agent on a daemon thread, unless one was started in this JVM before. */
  private static void load() {
    // A launcher and JAVA_TOOL_OPTIONS can both name the agent, and where every JVM of a container
    // is given it that is the ordinary case. The second does nothing and says nothing.
    if (!LOADED.compareAndSet(false, true)) {
      return;
    }

    // Check before touching any class of the module or starting a thread: a jlinked runtime
    // without jdk.httpserver declines cleanly so the application still runs for display tools.
    if (ModuleLayer.boot().findModule(HTTP_SERVER_MODULE).isEmpty()) {
      System.err.println(
          "[swing-agent] not started: this Java lacks "
              + HTTP_SERVER_MODULE
              + "; add it to the runtime or pass --add-modules "
              + HTTP_SERVER_MODULE);
      return;
    }

    Thread thread = new Thread(Agent::start, "swing-agent-bootstrap");
    thread.setDaemon(true);
    thread.start();
  }

  private static void start() {
    try {
      // Checked before the wait. They need nothing from the application, and an application that
      // never has
      // a UI would otherwise never be told.
      Settings settings = Settings.from(System.getenv());

      requireHttpServer(ModuleLayer.boot());

      awaitEventThread(
          Agent::hasEventThread,
          EVENT_THREAD_POLL_MS,
          LOOK_LESS_OFTEN_AFTER_MS,
          EVENT_THREAD_SLOW_POLL_MS);

      // No thread is given this loader as its context class loader, the agent's own threads
      // included. They
      // keep the one this thread inherited, which is the application's. Whatever the JDK sets up
      // for the
      // whole JVM on one of them, with the class loader of the thread that asked first, it then
      // sets up as
      // it would have for the application.
      implementationLoader()
          .loadClass(SERVER_CLASS)
          .getMethod(
              "start",
              String.class,
              int.class,
              int.class,
              String.class,
              String.class,
              boolean.class,
              String.class)
          .invoke(
              null,
              settings.host(),
              settings.firstPort(),
              settings.lastPort(),
              settings.token(),
              version(),
              settings.ownDisplay(),
              settings.pluginDirectory() != null
                  ? settings.pluginDirectory()
                  : besideTheAgent("plugins"));
    } catch (Throwable t) {
      Throwable cause =
          t instanceof InvocationTargetException && t.getCause() != null ? t.getCause() : t;

      System.err.println("[swing-agent] not started: " + cause);
    }
  }

  /**
   * Makes sure the Java runtime has the JDK's HTTP server, which a runtime image made for one
   * application may leave out, and which a modular application gets only if something asks for it.
   *
   * @param runtime the modules the JVM started with.
   * @throws IllegalStateException if the HTTP server is not among them.
   */
  static void requireHttpServer(ModuleLayer runtime) {
    if (runtime.findModule(HTTP_SERVER_MODULE).isEmpty()) {
      throw new IllegalStateException(
          "this Java runtime was started without the module "
              + HTTP_SERVER_MODULE
              + ", which the agent's server is built on; if the runtime has it, add --add-modules "
              + HTTP_SERVER_MODULE);
    }
  }

  /**
   * A directory by its name in the directory the agent's jar is in: where plugins are, unless one
   * is named.
   */
  private static @Nullable String besideTheAgent(String name) {
    try {
      Path agentJar =
          Path.of(Agent.class.getProtectionDomain().getCodeSource().getLocation().toURI());

      return agentJar.resolveSibling(name).toString();
    } catch (Exception e) {
      // Nobody knows where the agent's jar is, so nothing is beside it.
      return null;
    }
  }

  /** The version from the manifest of the agent jar. */
  private static String version() {
    String version = Agent.class.getPackage().getImplementationVersion();

    return version != null ? version : UNRELEASED;
  }

  /**
   * Waits until the application has an event dispatch thread, for as long as that takes, and says
   * nothing while it waits: an application with no UI is no fault, and in a container most JVMs are
   * one.
   *
   * @param found whether there is an event thread now. Asking must start nothing.
   * @param pollMs how long to wait between two looks.
   * @param slowAfterMs after how long without an event thread to look less often.
   * @param slowPollMs how long to wait between two looks from then on.
   */
  static void awaitEventThread(
      BooleanSupplier found, long pollMs, long slowAfterMs, long slowPollMs)
      throws InterruptedException {

    long start = System.nanoTime();

    while (!found.getAsBoolean()) {
      long waitedMs = (System.nanoTime() - start) / 1_000_000;

      // A pause after each look, and never a look to make up for one that came late: a thread that
      // was
      // held up looks again a whole pause after it last looked.
      Thread.sleep(lookAgainAfter(waitedMs, pollMs, slowAfterMs, slowPollMs));
    }
  }

  /** How long to wait before looking again, after so long without an event thread. */
  static long lookAgainAfter(long waitedMs, long pollMs, long slowAfterMs, long slowPollMs) {
    return waitedMs < slowAfterMs ? pollMs : slowPollMs;
  }

  /**
   * Whether the application has an event dispatch thread. Looking for one asks AWT nothing and
   * starts nothing: the thread is looked for among the JVM's threads.
   */
  static boolean hasEventThread() {
    ThreadGroup root = Thread.currentThread().getThreadGroup();

    while (root.getParent() != null) {
      root = root.getParent();
    }

    Thread[] threads = new Thread[root.activeCount() * 2 + 16];
    int count = root.enumerate(threads, true);

    for (int i = 0; i < count; i++) {
      if (threads[i].isAlive() && threads[i].getClass().getName().equals(EVENT_THREAD_CLASS)) {
        return true;
      }
    }

    return false;
  }

  private static ClassLoader implementationLoader() throws Exception {
    Path agentJar =
        Path.of(Agent.class.getProtectionDomain().getCodeSource().getLocation().toURI());

    try (JarFile jar = new JarFile(agentJar.toFile())) {
      return new Implementation(classesIn(jar), Agent.class.getProtectionDomain());
    }
  }

  /**
   * Reads the agent's classes out of the jars nested under {@code lib/}, into memory. No class
   * loader can read a jar inside a jar in place, and the agent writes no file to read one from.
   *
   * @return the bytes of each class, by the name of its file: {@code com/example/Type.class}.
   */
  static Map<String, byte[]> classesIn(JarFile agentJar) throws IOException {
    Map<String, byte[]> classes = new HashMap<>();

    for (JarEntry nested : agentJar.stream().toList()) {
      String name = nested.getName();

      if (!name.startsWith(LIBRARIES) || !name.endsWith(".jar")) {
        continue;
      }

      try (InputStream in = agentJar.getInputStream(nested);
          JarInputStream library = new JarInputStream(in)) {

        for (JarEntry entry = library.getNextJarEntry();
            entry != null;
            entry = library.getNextJarEntry()) {
          if (entry.getName().endsWith(".class")) {
            classes.put(entry.getName(), library.readAllBytes());
          }
        }
      }
    }

    return classes;
  }

  /**
   * The class loader of the agent's own classes, which it defines from memory.
   *
   * <p>Its parent is the platform loader, so the agent sees the JDK and nothing of the application,
   * and the application, which never holds this loader, sees nothing of the agent. Asked for a
   * class the agent does not have, it has none: it reads no file and no class path.
   */
  static final class Implementation extends ClassLoader {

    private final Map<String, byte[]> classes;
    private final @Nullable ProtectionDomain domain;

    /**
     * @param classes the bytes of each class, by the name of its file. The loader keeps the map and
     *     takes a class's bytes out of it when it defines the class.
     * @param domain what the classes are given as their protection domain, which is the agent
     *     jar's: whatever the application's policy grants the agent, it grants all of it.
     */
    Implementation(Map<String, byte[]> classes, @Nullable ProtectionDomain domain) {
      super("swing-agent", ClassLoader.getPlatformClassLoader());

      this.classes = classes;
      this.domain = domain;
    }

    @Override
    protected Class<?> findClass(String name) throws ClassNotFoundException {
      byte[] bytes;

      // A class is defined once, so its bytes are needed once.
      synchronized (classes) {
        bytes = classes.remove(name.replace('.', '/') + ".class");
      }

      if (bytes == null) {
        throw new ClassNotFoundException(name);
      }

      return defineClass(name, bytes, 0, bytes.length, domain);
    }
  }
}
