package com.digitalpetri.swingagent.integration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.digitalpetri.swingagent.testing.AgentClient;
import java.io.BufferedWriter;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStreamWriter;
import java.net.BindException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;

/** {@link Probe} in its own JVM, on the Java under test, with the packaged agent attached. */
final class ProbeProcess implements AutoCloseable {

  static final Duration PATIENCE = Duration.ofSeconds(30);

  /**
   * The ports a test gives an agent: six thousand numbers below the range from which the system
   * gives a port to a process that asks for any, which starts at 32768 on Linux and at 49152 on
   * macOS.
   */
  private static final Pattern LISTENING =
      Pattern.compile("\\[swing-agent] MCP server listening on http://127\\.0\\.0\\.1:(\\d+)/mcp");

  private static final int FIRST_PORT = 24000;

  private static final int PORTS = 6000;
  private static final int PORT_ATTEMPTS = 50;

  /**
   * The names of the agent's threads: those it creates, and the JDK's HTTP server's, which it
   * renames.
   */
  static final String AGENT_THREAD = "swing-agent-.*";

  /** What the JDK's HTTP server calls its threads, before the agent gives them its name. */
  static final String UNNAMED_SERVER_THREAD =
      "HTTP-Dispatcher|idle-timeout-task|req-rsp-timeout-task|server-timer.*";

  private final Process process;
  private final BufferedWriter questions;
  private final Path output;
  private final Path errors;

  private ProbeProcess(Process process, Path output, Path errors) {
    this.process = process;
    this.questions =
        new BufferedWriter(
            new OutputStreamWriter(process.getOutputStream(), StandardCharsets.UTF_8));
    this.output = output;
    this.errors = errors;
  }

  /** How a probe is started. */
  static final class Launch {

    private final String name;
    private final List<String> jvmArguments = new ArrayList<>();
    private final List<String> arguments = new ArrayList<>();
    private final Map<String, String> environment = new LinkedHashMap<>();

    private @Nullable Path temporary;
    private @Nullable Path working;

    /**
     * How many times the agent is given to the JVM on its command line: once, unless a test says
     * otherwise.
     */
    private int agents = 1;

    /**
     * Whether the agent is given through {@code JAVA_TOOL_OPTIONS}, as every JVM of a container
     * gets it.
     */
    private boolean throughToolOptions;

    /** The application: the probe, unless a test has another. */
    private Class<?> main = Probe.class;

    /** The agent's jar, if it is not the one that was built. */
    private @Nullable Path agentJar;

    private Launch(String name) {
      this.name = name;

      // No display is needed, and none is used, unless a test asks for a window.
      jvmArguments.add("-Djava.awt.headless=true");
    }

    /** Gives the agent its token and a port. Without this the agent has neither. */
    Launch serving(String token, int port) {
      environment.put("SWING_AGENT_TOKEN", token);
      environment.put("SWING_AGENT_PORT", String.valueOf(port));

      return this;
    }

    Launch environment(String variable, Object value) {
      environment.put(variable, String.valueOf(value));

      return this;
    }

    /** Where the probe's JVM, and so the agent in it, keeps temporary files. */
    Launch temporaryDirectory(Path directory) {
      temporary = directory;

      return this;
    }

    /** The directory the probe's JVM runs in. Unless a test chooses one, it is the tests' own. */
    Launch workingDirectory(Path directory) {
      working = directory;

      return this;
    }

    /** One more argument for the JVM itself, such as a system property or a heap size. */
    Launch jvmArgument(String argument) {
      jvmArguments.add(argument);

      return this;
    }

    /**
     * Loads the agent from another jar than the one that was built: a copy of it somewhere else.
     */
    Launch agentJar(Path jar) {
      agentJar = jar;

      return this;
    }

    /**
     * Gives the agent to the JVM twice, as a launcher and {@code JAVA_TOOL_OPTIONS} together can.
     */
    Launch agentTwice() {
      agents = 2;

      return this;
    }

    /**
     * Gives the agent through {@code JAVA_TOOL_OPTIONS} and not on the command line: the way a JVM
     * gets it that somebody else's launcher starts. With {@link #agentTwice()} it is given both
     * ways, once each.
     */
    Launch throughToolOptions() {
      throughToolOptions = true;

      return this;
    }

    /** Runs another application than the probe. */
    Launch application(Class<?> mainClass) {
      main = mainClass;

      return this;
    }

    /** Starts the probe with no agent at all, to show what an application does by itself. */
    Launch withoutAgent() {
      agents = 0;

      return this;
    }

    /** Has the probe show a real window, which needs a display. */
    Launch withWindow() {
      requireWindowsAllowed();

      jvmArguments.remove("-Djava.awt.headless=true");
      arguments.add("--window");

      return this;
    }

    /** An option of the probe's that takes no value. */
    Launch flag(String name) {
      arguments.add(name);

      return this;
    }

    Launch argument(String name, Object value) {
      arguments.add(name);
      arguments.add(String.valueOf(value));

      return this;
    }

    ProbeProcess start() throws IOException {
      Path directory =
          Files.createDirectories(Path.of(System.getProperty("swingagent.workDirectory")));

      Path output = directory.resolve("probe-" + name + ".out");
      Path errors = directory.resolve("probe-" + name + ".err");

      // Unless a test chose one, the temporary directory is in the build directory, so that nothing
      // a probe
      // leaves behind lands in the machine's.
      Path temporaryDirectory =
          temporary != null
              ? temporary
              : Files.createDirectories(directory.resolve("tmp-probe-" + name));

      List<String> command = new ArrayList<>();
      command.add(System.getProperty("swingagent.sampleAppJava"));

      String agent =
          "-javaagent:"
              + (agentJar != null
                  ? agentJar.toString()
                  : System.getProperty("swingagent.agentJar"));

      for (int i = throughToolOptions ? 1 : 0; i < agents; i++) {
        command.add(agent);
      }

      command.add("-Djava.io.tmpdir=" + temporaryDirectory);
      command.addAll(jvmArguments);
      command.add("-cp");
      command.add(System.getProperty("java.class.path"));
      command.add(main.getName());
      command.addAll(arguments);

      ProcessBuilder launch = new ProcessBuilder(command);

      // Whatever the test JVM itself was given does not reach the probe.
      launch
          .environment()
          .keySet()
          .removeIf(variable ->
              variable.startsWith("SWING_AGENT_") || variable.equals("JAVA_TOOL_OPTIONS"));
      launch.environment().putAll(environment);

      if (throughToolOptions && agents > 0) {
        launch.environment().put("JAVA_TOOL_OPTIONS", agent);
      }

      if (working != null) {
        launch.directory(working.toFile());
      }

      launch.redirectOutput(output.toFile());
      launch.redirectError(errors.toFile());

      return new ProbeProcess(launch.start(), output, errors);
    }
  }

  static Launch named(String name) {
    return new Launch(name);
  }

  /**
   * Stops a test that is about to open a window in a run that opens none. A window takes the
   * keyboard from whoever works at the machine, so a test that needs one carries the tag {@code
   * display} and runs where the display is the tests' own. One that opens a window without the tag
   * fails here, and nothing pops up.
   */
  static void requireWindowsAllowed() {
    if ("none".equals(System.getProperty("swingagent.windows"))) {
      throw new IllegalStateException(
          "this run opens no window: a test that needs one carries the tag \"display\"");
    }
  }

  /**
   * A port for an agent to serve on: free at this moment, and not one the system hands out by
   * itself.
   *
   * <p>The agent takes the number of its port from its settings, so a test has to choose the number
   * before the agent exists, and nothing holds the port between then and the moment the agent binds
   * it. In a test of an agent that is meant not to serve, nothing ever does.
   *
   * <p>A number the system chooses, by binding port 0 and letting go, comes from the range it gives
   * every process that asks for any port. On a machine where other test suites run, another
   * process's server can be given the same number meanwhile. That happened once: a test of an agent
   * that never serves asked the port for the agent's refusal and was answered, in part, by
   * something else. So the number is taken from below that range, on macOS and on Linux, where a
   * port goes only to a process that asks for that very one.
   */
  static int freePort() throws IOException {
    for (int attempt = 0; attempt < PORT_ATTEMPTS; attempt++) {
      int port = FIRST_PORT + ThreadLocalRandom.current().nextInt(PORTS);

      try (ServerSocket socket = new ServerSocket()) {
        // Not to be shared, so that the bind fails if anything at all listens on the port.
        socket.setReuseAddress(false);
        socket.bind(new InetSocketAddress(InetAddress.getLoopbackAddress(), port));

        return port;
      } catch (BindException e) {
        // Taken. Another number, then.
      }
    }

    throw new IOException(
        "none of " + PORT_ATTEMPTS + " ports from " + FIRST_PORT + " up was free");
  }

  /**
   * So many ports in a row, free at this moment, for agents that are given a range. Like {@link
   * #freePort()} they are below the ports the system hands out by itself.
   *
   * @return the first of them.
   */
  static int freePorts(int count) throws IOException {
    for (int attempt = 0; attempt < PORT_ATTEMPTS; attempt++) {
      int first = FIRST_PORT + ThreadLocalRandom.current().nextInt(PORTS - count);
      boolean allFree = true;

      for (int port = first; allFree && port < first + count; port++) {
        try (ServerSocket socket = new ServerSocket()) {
          socket.setReuseAddress(false);
          socket.bind(new InetSocketAddress(InetAddress.getLoopbackAddress(), port));
        } catch (BindException e) {
          allFree = false;
        }
      }

      if (allFree) {
        return first;
      }
    }

    throw new IOException("found no " + count + " free ports in a row from " + FIRST_PORT + " up");
  }

  /**
   * Whether the agent answers on a port: its 401 to a request without the token, and nobody else's.
   */
  static boolean serves(int port) {
    try {
      HttpResponse<String> answer = AgentClient.post(port, null);

      return answer.statusCode() == 401 && answer.body().equals("{\"error\":\"unauthorized\"}");
    } catch (IOException e) {
      return false;
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();

      return false;
    }
  }

  /**
   * Sends text to a port as it is, for requests no HTTP client would send, and returns what comes
   * back until the other side closes the connection or says nothing for two seconds.
   */
  static String raw(int port, String request) throws IOException {
    try (Socket socket = new Socket("127.0.0.1", port)) {
      socket.setSoTimeout(1000);
      socket.getOutputStream().write(request.getBytes(StandardCharsets.ISO_8859_1));
      socket.getOutputStream().flush();

      ByteArrayOutputStream answer = new ByteArrayOutputStream();
      byte[] piece = new byte[8192];

      try {
        for (int read = socket.getInputStream().read(piece);
            read >= 0;
            read = socket.getInputStream().read(piece)) {
          answer.write(piece, 0, read);
        }
      } catch (IOException e) {
        // Nothing more came. What came so far is the answer.
      }

      return answer.toString(StandardCharsets.ISO_8859_1);
    }
  }

  long pid() {
    return process.pid();
  }

  boolean isAlive() {
    return process.isAlive();
  }

  /** Waits for something that happens in the background, while the probe is still running. */
  void await(String what, BooleanSupplier condition) throws InterruptedException {
    long deadline = System.nanoTime() + PATIENCE.toNanos();

    while (!condition.getAsBoolean()) {
      assertTrue(process.isAlive(), "the probe ended while waiting for " + what + ": " + errors());
      assertTrue(System.nanoTime() < deadline, "gave up waiting for " + what + ": " + errors());

      Thread.sleep(20);
    }
  }

  /** Waits until a probe given {@code --awt-when-told} is up and waits to touch AWT. */
  void awaitWaiting() throws InterruptedException {
    await("the probe to wait before its UI", () -> output().contains("waiting"));
  }

  /** Tells a probe given {@code --awt-when-told} to go on and start its UI. */
  void startUi() throws IOException {
    questions.newLine();
    questions.flush();
  }

  /** Waits until the probe has started its UI and is answering questions. */
  void awaitReady() throws InterruptedException {
    await("the probe to start its UI", () -> output().contains("ready"));
  }

  /**
   * Asks the probe a question and returns its answer.
   *
   * @return the lines it wrote in answer, without the line that ends the answer.
   */
  List<String> ask(String question) throws IOException, InterruptedException {
    int before = output().size();

    questions.write(question);
    questions.newLine();
    questions.flush();

    await(
        "the answer to " + question,
        () ->
            output().contains("end|" + question)
                && output().lastIndexOf("end|" + question) >= before);

    List<String> all = output();

    return List.copyOf(all.subList(before, all.lastIndexOf("end|" + question)));
  }

  /**
   * Asserts that no thread carries the agent's class loader as its context class loader, the
   * agent's own included, and that each of the agent's threads is a daemon with the agent's name,
   * so that none of them keeps the application's JVM alive.
   */
  void assertNoThreadCarriesTheAgentsLoader() throws IOException, InterruptedException {
    List<String> threads = ask("threads");

    List<String> agents =
        threads.stream()
            .map(thread -> thread.split("\\|")[1])
            .filter(name -> name.matches(AGENT_THREAD))
            .sorted()
            .toList();

    // Kept in the test report, so that whoever checks a run can see which threads these were.
    System.out.println("the agent's threads: " + agents);

    // The server's dispatcher and the watch on its workers are there for as long as the server is.
    assertTrue(
        agents.contains("swing-agent-http-dispatcher"),
        "the probe found no dispatcher: " + threads);
    assertTrue(agents.contains("swing-agent-http-watch"), "the probe found no watch: " + threads);

    for (String thread : threads) {
      String name = thread.split("\\|")[1];

      assertFalse(
          thread.endsWith("|agent"), "a thread carries the agent's class loader: " + thread);

      if (name.matches(AGENT_THREAD)) {
        assertTrue(thread.contains("|daemon|"), "an agent thread is not a daemon: " + thread);
      }

      assertFalse(
          name.matches(UNNAMED_SERVER_THREAD),
          "a thread of the agent's server has no name of its: " + name);
    }
  }

  /** Ends the probe's only thread and asserts that the JVM then ends by itself, cleanly. */
  void finish() throws IOException, InterruptedException {
    questions.close();

    assertTrue(
        process.waitFor(PATIENCE.toSeconds(), TimeUnit.SECONDS),
        "the JVM is still alive "
            + PATIENCE.toSeconds()
            + " s after the application's last thread"
            + " ended: something is keeping it alive");

    assertEquals(0, process.exitValue(), errors().toString());
  }

  /** Ends the probe the way a crash would: at once, with no chance to clean up. */
  void kill() throws InterruptedException {
    process.destroyForcibly();
    process.waitFor(PATIENCE.toSeconds(), TimeUnit.SECONDS);
  }

  List<String> output() {
    return lines(output);
  }

  /** What the probe's JVM wrote to stderr: the application's lines and the agent's. */
  List<String> errors() {
    return lines(errors);
  }

  /**
   * The lines the agent wrote. The JVM writes one of its own when it is given options through the
   * environment.
   */
  List<String> agentLines() {
    return errors().stream().filter(line -> line.startsWith("[swing-agent]")).toList();
  }

  /**
   * The port the agent says it serves on, in the line it writes when it starts; 0 while it has not
   * said.
   */
  int servedPort() {
    for (String line : agentLines()) {
      Matcher listening = LISTENING.matcher(line);

      if (listening.matches()) {
        return Integer.parseInt(listening.group(1));
      }
    }

    return 0;
  }

  @Override
  public void close() {
    process.destroyForcibly();
  }

  private static List<String> lines(Path file) {
    try {
      return Files.readAllLines(file);
    } catch (IOException e) {
      throw new AssertionError("could not read " + file, e);
    }
  }
}
