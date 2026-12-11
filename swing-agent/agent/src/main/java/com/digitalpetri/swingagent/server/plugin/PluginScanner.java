package com.digitalpetri.swingagent.server.plugin;

import com.digitalpetri.swingagent.plugin.AgentPlugin;
import com.digitalpetri.swingagent.ui.SwingDriver;
import java.awt.Window;
import java.io.File;
import java.net.MalformedURLException;
import java.net.URL;
import java.net.URLClassLoader;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.ServiceConfigurationError;
import java.util.ServiceLoader;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executor;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BiConsumer;
import java.util.function.LongSupplier;
import javax.swing.JDialog;
import javax.swing.JFrame;
import javax.swing.JWindow;
import javax.swing.UIManager;
import org.jspecify.annotations.Nullable;

/**
 * Scans the configured plugin directory, tracks jars waiting on an application class, resolves
 * candidate class loaders, and loads {@link AgentPlugin} providers via {@link ServiceLoader}.
 */
final class PluginScanner {

  @FunctionalInterface
  interface RefusalSink {
    void refuse(@Nullable String id, @Nullable String jar, String why);
  }

  /** Jars that wait for a class, and how often it has been looked for. */
  private static final class Waiting {

    private final PluginJars.Group jars;
    private final AtomicInteger looks = new AtomicInteger();

    Waiting(PluginJars.Group jars) {
      this.jars = jars;
    }

    Map<String, Object> described() {
      Map<String, Object> json = new LinkedHashMap<>();
      json.put("jars", jars.names());
      json.put("for", jars.needs());
      json.put("looks", looks.get());

      return json;
    }
  }

  private final SwingDriver driver;
  private final @Nullable String directory;
  private final long lookEveryNanos;
  private final Executor taking;
  private final BiConsumer<AgentPlugin, String> onPlugin;
  private final RefusalSink refusals;
  private final LongSupplier nanoTime;

  private final AtomicBoolean directoryRead = new AtomicBoolean();
  private volatile String directoryState;

  /** The jars of the directory that wait for a class, by that class. */
  private final List<Waiting> waiting = new CopyOnWriteArrayList<>();

  /** Whether a look for what is waited for is under way, and when the last one ended. */
  private final AtomicBoolean looking = new AtomicBoolean();

  private final AtomicBoolean lookFailed = new AtomicBoolean();

  private volatile long lookedAtNanos;

  /**
   * The classes of the plugins that the directory's class loaders have offered. A plugin the
   * application carries is found through each of those loaders, and is taken in once.
   */
  private final Set<Class<?>> offered = ConcurrentHashMap.newKeySet();

  PluginScanner(
      SwingDriver driver,
      @Nullable String directory,
      long lookEveryNanos,
      Executor taking,
      BiConsumer<AgentPlugin, String> onPlugin,
      RefusalSink refusals,
      LongSupplier nanoTime) {
    this.driver = driver;
    this.directory = directory;
    this.lookEveryNanos = lookEveryNanos;
    this.taking = taking;
    this.onPlugin = onPlugin;
    this.refusals = refusals;
    this.nanoTime = nanoTime;
    this.directoryState = directory == null ? "none" : "waiting for the application's first window";
  }

  String directoryState() {
    return directoryState;
  }

  List<Object> describedWaiting() {
    List<Object> waits = new ArrayList<>();

    for (Waiting group : waiting) {
      waits.add(group.described());
    }

    return waits;
  }

  void lookForTheDirectory() {
    if (directory == null) {
      return;
    }

    if (!directoryRead.get()) {
      if (aWindowShows() && directoryRead.compareAndSet(false, true)) {
        directoryState = "being read";

        taking.execute(this::readTheDirectory);
      }

      return;
    }

    // Nothing of the agent's watches the application for a class either: a request is what looks,
    // and a JVM that nobody asks anything is left alone.
    if (!waiting.isEmpty()
        && nanoTime.getAsLong() - lookedAtNanos >= lookEveryNanos
        && looking.compareAndSet(false, true)) {
      // Re-check under the looking guard: a concurrent look may have finished and updated
      // lookedAtNanos between the fast-path time check above and the compareAndSet.
      if (waiting.isEmpty() || nanoTime.getAsLong() - lookedAtNanos < lookEveryNanos) {
        looking.set(false);

        return;
      }

      try {
        taking.execute(this::lookAndNote);
      } catch (RuntimeException e) {
        looking.set(false);

        throw e;
      }
    }
  }

  /**
   * Reads the directory, once. The jars that name no class are taken in at once, with those the
   * application carries, through a class loader over them whose parent is the application's own, so
   * that a plugin links against the application's classes. The jars that name a class wait for it,
   * and are looked for here for the first time.
   */
  void readTheDirectory() {
    // Once, and the first look is this one's own: a request that comes meanwhile asks for neither
    // again.
    directoryRead.set(true);
    looking.set(true);

    try {
      listAndTakeIn();
    } catch (RuntimeException | LinkageError e) {
      directoryState = "not read: " + e;

      System.err.println("[swing-agent] the plugin directory could not be read: " + e);
    }

    lookAndNote();
  }

  /**
   * Looks once for the class each group of waiting jars named, among the application's class
   * loaders as they are at this moment, and takes in the groups whose class is there.
   */
  void look() {
    if (waiting.isEmpty()) {
      return;
    }

    List<ClassLoader> candidates = candidates();

    for (Waiting group : waiting) {
      group.looks.incrementAndGet();

      ClassLoader has = PluginJars.firstThatHas(candidates, group.jars.needs());

      if (has == null) {
        continue;
      }

      waiting.remove(group);

      try {
        takeInTheJars(group.jars.jars(), has);
      } catch (RuntimeException | LinkageError e) {
        refusals.refuse(
            null,
            null,
            "the jars that waited for " + group.jars.needs() + " could not be taken in: " + e);
      }
    }
  }

  /**
   * The application's class loader: the first that exists of the one the application names to
   * Swing, the one the class of its first showing window comes from, unless that is the JDK's, and
   * the system's.
   */
  static ClassLoader applicationsLoader(
      @Nullable Object namedToSwing,
      @Nullable ClassLoader ofTheFirstWindow,
      ClassLoader ofTheSystem) {

    if (namedToSwing instanceof ClassLoader named) {
      return named;
    }

    if (ofTheFirstWindow != null && ofTheFirstWindow != ClassLoader.getPlatformClassLoader()) {
      return ofTheFirstWindow;
    }

    return ofTheSystem;
  }

  private void listAndTakeIn() {
    PluginJars.Listing listing = PluginJars.of(new File(String.valueOf(directory)));

    if (!listing.isRead()) {
      directoryState = listing.state();

      if (!listing.state().equals(PluginJars.Listing.NONE)) {
        System.err.println("[swing-agent] the plugin directory is " + listing.state());
      }

      return;
    }

    for (PluginJars.Unread unread : listing.unread()) {
      refusals.refuse(null, unread.jar(), unread.why());
    }

    // Chosen now, with the application's window up, and not when the agent started: a launcher
    // loads an application in a class loader that did not exist then.
    takeInTheJars(listing.atOnce(), applicationsLoader());

    for (PluginJars.Group group : listing.waiting()) {
      waiting.add(new Waiting(group));
    }

    directoryState = PluginJars.Listing.READ;
  }

  /**
   * Looks, and notes when it did. What a class loader of the application's throws while it is asked
   * is said once, and the next look is as due as it was.
   */
  private void lookAndNote() {
    try {
      look();
    } catch (RuntimeException | LinkageError e) {
      if (lookFailed.compareAndSet(false, true)) {
        System.err.println(
            "[swing-agent] the classes that plugin jars wait for could not be looked for: " + e);
      }
    } finally {
      lookedAtNanos = nanoTime.getAsLong();
      looking.set(false);
    }
  }

  /**
   * Where a class of the application's may be, at this moment, in the order in which they are
   * asked: the class loader the application named to Swing; the one each showing window's class
   * comes from, unless it is the JDK's; the one the event thread carries; the system's.
   */
  private List<ClassLoader> candidates() {
    List<ClassLoader> ofWindows = new ArrayList<>();
    boolean swingIsUp = false;

    for (Window window : Window.getWindows()) {
      if (!window.isShowing()) {
        continue;
      }

      swingIsUp = swingIsUp || isSwings(window);

      ClassLoader loader = window.getClass().getClassLoader();

      if (loader != null && loader != ClassLoader.getPlatformClassLoader()) {
        ofWindows.add(loader);
      }
    }

    List<ClassLoader> candidates = new ArrayList<>();

    // Swing is asked only where a window of Swing's is up: before that, asking would be what sets
    // Swing up.
    if (swingIsUp && UIManager.get("ClassLoader") instanceof ClassLoader named) {
      candidates.add(named);
    }

    for (ClassLoader loader : ofWindows) {
      addOnce(candidates, loader);
    }

    addOnce(candidates, driver.eventThreadsLoaderNow());
    addOnce(candidates, ClassLoader.getSystemClassLoader());

    return candidates;
  }

  /**
   * Adds a class loader that is not among them yet, while there is room. By identity: it is asked
   * nothing.
   */
  private static void addOnce(List<ClassLoader> candidates, @Nullable ClassLoader loader) {
    if (loader == null || candidates.size() == PluginHost.MAX_CANDIDATES) {
      return;
    }

    for (ClassLoader candidate : candidates) {
      if (candidate == loader) {
        return;
      }
    }

    candidates.add(loader);
  }

  /**
   * Takes in the plugins of some jars, through a class loader over them with that parent. The
   * loader is never closed. A plugin lives as long as the JVM.
   */
  private void takeInTheJars(List<File> jars, ClassLoader parent) {
    List<URL> urls = new ArrayList<>();

    for (File jar : jars) {
      try {
        urls.add(jar.toURI().toURL());
      } catch (MalformedURLException | RuntimeException e) {
        refusals.refuse(null, jar.getName(), "it has no address a class loader can use: " + e);
      }
    }

    ClassLoader overTheJars = new URLClassLoader(urls.toArray(URL[]::new), parent);

    // While it takes these in, this thread carries the loader they link against, and not the one
    // the event thread had when the agent started: a library a plugin uses looks through what the
    // thread carries.
    Thread thread = Thread.currentThread();
    ClassLoader carried = thread.getContextClassLoader();

    thread.setContextClassLoader(parent);

    try {
      takeInThePluginsOf(overTheJars);
    } finally {
      thread.setContextClassLoader(carried);
    }
  }

  private void takeInThePluginsOf(ClassLoader overTheJars) {
    Iterator<ServiceLoader.Provider<AgentPlugin>> found =
        ServiceLoader.load(AgentPlugin.class, overTheJars).stream().iterator();

    // A jar that names a class that can't be loaded fails here, and the next is still looked for.
    // Bounded, in case something fails in the same way for ever.
    for (int looked = 0; looked < 2 * PluginHost.MAX_PLUGINS; looked++) {
      AgentPlugin plugin;

      try {
        if (!found.hasNext()) {
          break;
        }

        ServiceLoader.Provider<AgentPlugin> provider = found.next();

        // One that another of the directory's loaders offered already is the application's own,
        // found again through this loader's parent. It is not made a second time.
        if (!offered.add(provider.type())) {
          continue;
        }

        plugin = provider.get();
      } catch (ServiceConfigurationError | LinkageError | RuntimeException e) {
        refusals.refuse(null, null, "a plugin of the directory could not be loaded: " + e);

        continue;
      }

      onPlugin.accept(plugin, "directory");
    }
  }

  /**
   * The application's class loader as it is at this moment, with the application's window showing.
   */
  private static ClassLoader applicationsLoader() {
    Object namedToSwing = null;
    ClassLoader ofTheFirstWindow = null;
    boolean anyShows = false;

    for (Window window : Window.getWindows()) {
      if (!window.isShowing()) {
        continue;
      }

      if (!anyShows) {
        ofTheFirstWindow = window.getClass().getClassLoader();
        anyShows = true;
      }

      // Swing is asked only where a window of Swing's is up: before that, asking would be what sets
      // Swing up.
      if (isSwings(window)) {
        namedToSwing = UIManager.get("ClassLoader");

        break;
      }
    }

    return applicationsLoader(namedToSwing, ofTheFirstWindow, ClassLoader.getSystemClassLoader());
  }

  private static boolean aWindowShows() {
    for (Window window : Window.getWindows()) {
      if (window.isShowing()) {
        return true;
      }
    }

    return false;
  }

  private static boolean isSwings(Window window) {
    return window instanceof JFrame || window instanceof JDialog || window instanceof JWindow;
  }
}
