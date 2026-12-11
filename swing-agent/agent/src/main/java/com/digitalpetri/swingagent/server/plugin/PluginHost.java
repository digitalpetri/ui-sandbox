package com.digitalpetri.swingagent.server.plugin;

import com.digitalpetri.swingagent.plugin.AgentPlugin;
import com.digitalpetri.swingagent.plugin.AgentPlugins;
import com.digitalpetri.swingagent.protocol.Fields;
import com.digitalpetri.swingagent.server.PluginPoint;
import com.digitalpetri.swingagent.server.SwingTools;
import com.digitalpetri.swingagent.server.plugin.PluginDescriberHost.Speaker;
import com.digitalpetri.swingagent.server.plugin.PluginSchemas.Refused;
import com.digitalpetri.swingagent.ui.Described;
import com.digitalpetri.swingagent.ui.Describers;
import com.digitalpetri.swingagent.ui.SwingDriver;
import java.awt.Component;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.LongSupplier;
import org.jspecify.annotations.Nullable;

/**
 * Takes plugins in, serves their tools and asks their describers. Loaded only where the optional
 * plugin API is present: see {@link PluginPoint#of}.
 *
 * <p><b>A plugin is the application's code, and the agent trusts it no further than it trusts a
 * component.</b> What a plugin says of itself is checked when it is taken in, on a thread of the
 * agent's that is not the event thread and not a caller's, and a plugin that breaks a rule is
 * refused whole. A tool runs on a thread of its own, bounded. A describer runs on the event thread,
 * where nothing can stop it, so it is timed: it is asked only of the class it named, and it is
 * switched off when it takes too long.
 */
public final class PluginHost implements PluginPoint, Describers.Source {

  public static final int MAX_PLUGINS = 32;
  public static final int MAX_TOOLS = 64;
  public static final int MAX_DESCRIBERS = 256;
  public static final int MAX_JARS = PluginJars.MAX_JARS;

  /** How many class loaders are asked for a class that jars wait for, in one look. */
  public static final int MAX_CANDIDATES = 16;

  /**
   * Jars that wait for a class are looked for no more often than this, and only when a request
   * arrives.
   */
  public static final long LOOK_EVERY_NANOS = TimeUnit.SECONDS.toNanos(1);

  public static final int MAX_REFUSALS = PluginSchemas.MAX_REFUSALS;
  public static final int MAX_DESCRIPTION_CHARS = PluginSchemas.MAX_DESCRIPTION_CHARS;
  public static final int MAX_SCHEMA_CHARS = PluginSchemas.MAX_SCHEMA_CHARS;
  public static final int MAX_VERSION_CHARS = PluginSchemas.MAX_VERSION_CHARS;

  /** A describer's call that takes longer than this is counted. */
  public static final long SLOW_NANOS = TimeUnit.MILLISECONDS.toNanos(50);

  /** A describer whose one call takes longer than this is switched off. */
  public static final long TOO_SLOW_NANOS = TimeUnit.SECONDS.toNanos(1);

  /**
   * A describer whose calls within one look at the UI take longer than this together is switched
   * off.
   */
  public static final long TOO_SLOW_IN_ONE_LOOK_NANOS = TimeUnit.SECONDS.toNanos(2);

  private final List<Loaded> loaded = new CopyOnWriteArrayList<>();
  private final List<Map<String, Object>> refused = new CopyOnWriteArrayList<>();
  private final AtomicInteger revision = new AtomicInteger(1);

  private final PluginToolHost toolHost;
  private final PluginDescriberHost describerHost;
  private final PluginScanner scanner;

  /**
   * The one thread that takes plugins in: it runs a plugin's own code, which may take as long as it
   * likes, and must hold up neither the application nor a caller. It ends when it has nothing to
   * do.
   */
  private final ThreadPoolExecutor taking;

  private final Runnable disconnect;

  public PluginHost(SwingDriver driver, @Nullable String directory, List<String> builtInTools) {
    this(
        driver,
        directory,
        builtInTools,
        LOOK_EVERY_NANOS,
        SLOW_NANOS,
        TOO_SLOW_NANOS,
        TOO_SLOW_IN_ONE_LOOK_NANOS);
  }

  public PluginHost(
      SwingDriver driver,
      @Nullable String directory,
      List<String> builtInTools,
      long lookEveryNanos,
      long slowNanos,
      long tooSlowNanos,
      long tooSlowInOneLookNanos) {
    this(
        driver,
        directory,
        builtInTools,
        lookEveryNanos,
        slowNanos,
        tooSlowNanos,
        tooSlowInOneLookNanos,
        System::nanoTime);
  }

  PluginHost(
      SwingDriver driver,
      @Nullable String directory,
      List<String> builtInTools,
      long lookEveryNanos,
      long slowNanos,
      long tooSlowNanos,
      long tooSlowInOneLookNanos,
      LongSupplier nanoTime) {
    this.toolHost = new PluginToolHost(driver, builtInTools);
    this.describerHost = new PluginDescriberHost(slowNanos, tooSlowNanos, tooSlowInOneLookNanos);

    this.taking =
        new ThreadPoolExecutor(
            0,
            1,
            1,
            TimeUnit.SECONDS,
            new LinkedBlockingQueue<>(),
            work -> {
              Thread thread = new Thread(work, "swing-agent-plugins");
              thread.setDaemon(true);
              thread.setContextClassLoader(driver.applicationClassLoader());

              return thread;
            });

    this.scanner =
        new PluginScanner(
            driver, directory, lookEveryNanos, taking, this::takeIn, this::refuse, nanoTime);

    Describers.use(this);

    this.disconnect = connect();
  }

  /** Takes what the application's own code registers, before now and from now on. */
  private Runnable connect() {
    try {
      return AgentPlugins.connect(plugin -> taking.execute(() -> takeIn(plugin, "registered")));
    } catch (IllegalStateException e) {
      // Another agent's server has the registrations of this JVM. Only tests start two.
      return () -> {};
    }
  }

  @Override
  public List<SwingTools.Tool> tools() {
    return toolHost.tools();
  }

  @Override
  public int revision() {
    return revision.get();
  }

  @Override
  public void close() {
    disconnect.run();
    taking.shutdownNow();

    Describers.use(null);
  }

  @Override
  public void lookForTheDirectory() {
    scanner.lookForTheDirectory();
  }

  /** Reads the configured plugin directory immediately. Used by tests and the scanner thread. */
  public void readTheDirectory() {
    scanner.readTheDirectory();
  }

  /** Looks once for classes waited on by deferred plugin jars. Used by tests and the scanner. */
  public void look() {
    scanner.look();
  }

  /** Waits until all tasks already queued on the plugin thread have finished. Used by tests. */
  void awaitPendingWork() throws Exception {
    taking.submit(() -> {}).get(5, TimeUnit.SECONDS);
  }

  /**
   * The application's class loader: the first that exists of the one the application names to
   * Swing, the one the class of its first showing window comes from, unless that is the JDK's, and
   * the system's.
   */
  public static ClassLoader applicationsLoader(
      @Nullable Object namedToSwing,
      @Nullable ClassLoader ofTheFirstWindow,
      ClassLoader ofTheSystem) {
    return PluginScanner.applicationsLoader(namedToSwing, ofTheFirstWindow, ofTheSystem);
  }

  /**
   * Takes one plugin in, or refuses it whole. Runs the plugin's own code, on the thread that is for
   * that.
   *
   * @param from how the plugin was found: {@code directory} or {@code registered}.
   */
  public void takeIn(AgentPlugin plugin, String from) {
    String id = null;

    try {
      id = plugin.id();

      if (!PluginSchemas.isValidName(id)) {
        throw new Refused(
            "its id is not a lower-case letter followed by letters, digits and underscores, "
                + "32 characters at most");
      }

      if (loaded.size() >= MAX_PLUGINS) {
        throw new Refused("there are " + MAX_PLUGINS + " plugins already");
      }

      for (Loaded other : loaded) {
        if (other.id.equals(id)) {
          throw new Refused("a plugin with that id is loaded already");
        }
      }

      String version = PluginSchemas.cut(String.valueOf(plugin.version()), MAX_VERSION_CHARS);

      List<SwingTools.Tool> itsTools = toolHost.toolsOf(plugin, id);
      List<Speaker> itsSpeakers = describerHost.speakersOf(plugin, id);

      // Checked whole before any of it is taken, so that a plugin is in or out and never half.
      describerHost.install(itsSpeakers);

      loaded.add(new Loaded(id, version, from, itsTools, itsSpeakers));

      if (!itsTools.isEmpty()) {
        toolHost.addAll(itsTools);
        revision.incrementAndGet();
      }
    } catch (Refused e) {
      refuse(id, null, e.getMessage(), e.published);
    } catch (RuntimeException | LinkageError | AssertionError e) {
      refuse(id, null, "it failed while it was taken in: " + e);
    }
  }

  @Override
  public @Nullable Described of(Component component) {
    return describerHost.of(component);
  }

  @Override
  public void lookBegins() {
    describerHost.lookBegins();
  }

  @Override
  public void aCallRanOut() {
    describerHost.aCallRanOut();
  }

  @Override
  public Map<String, Object> described(boolean forFixturesToo) {
    List<Object> plugins = new ArrayList<>();

    for (Loaded plugin : loaded) {
      plugins.add(plugin.described(forFixturesToo));
    }

    Map<String, Object> json = new LinkedHashMap<>();
    json.put(Fields.API, true);
    json.put(Fields.DIRECTORY, scanner.directoryState());
    json.put(Fields.LOADED, plugins);
    json.put("waiting", scanner.describedWaiting());
    json.put(Fields.REFUSED, new ArrayList<Object>(refused));

    return json;
  }

  /**
   * Notes a plugin that was refused, or a jar that was, and says so once on standard error.
   *
   * @param id the plugin's id, where it got as far as saying one.
   * @param jar the jar's file name, where it is the jar that is refused and not a plugin of it.
   */
  private void refuse(@Nullable String id, @Nullable String jar, String why) {
    refuse(id, jar, why, why);
  }

  /**
   * As {@link #refuse(String, String, String)}, where what discovery says is less than what is
   * written.
   */
  private void refuse(@Nullable String id, @Nullable String jar, String why, String published) {
    String who =
        id != null
            ? "plugin " + PluginSchemas.cut(id, 64)
            : jar != null ? "the plugin jar " + PluginSchemas.cut(jar, 200) : "a plugin";

    System.err.println("[swing-agent] " + who + " is refused: " + PluginSchemas.cut(why, 500));

    if (refused.size() < MAX_REFUSALS) {
      Map<String, Object> json = new LinkedHashMap<>();

      if (id != null) {
        json.put("id", PluginSchemas.cut(id, 64));
      }

      if (jar != null) {
        json.put("jar", PluginSchemas.cut(jar, 200));
      }

      json.put(Fields.WHY, PluginSchemas.cut(published, 500));

      refused.add(json);
    }
  }

  /** A plugin that was taken in. */
  private record Loaded(
      String id, String version, String from, List<SwingTools.Tool> tools, List<Speaker> speakers) {

    Map<String, Object> described(boolean forFixturesToo) {
      List<Object> served = new ArrayList<>();
      List<Object> describes = new ArrayList<>();

      for (SwingTools.Tool tool : tools) {
        if (tool.isFor(forFixturesToo)) {
          served.add(tool.name());
        }
      }

      for (Speaker speaker : speakers) {
        describes.add(speaker.described());
      }

      Map<String, Object> json = new LinkedHashMap<>();
      json.put("id", id);
      json.put("version", version);
      json.put(Fields.FROM, from);
      json.put("tools", served);
      json.put(Fields.DESCRIBES, describes);

      return json;
    }
  }
}
