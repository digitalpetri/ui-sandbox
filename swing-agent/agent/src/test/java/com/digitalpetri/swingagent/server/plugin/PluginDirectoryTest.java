package com.digitalpetri.swingagent.server.plugin;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.digitalpetri.swingagent.plugin.AgentContext;
import com.digitalpetri.swingagent.plugin.AgentPlugin;
import com.digitalpetri.swingagent.plugin.AgentTool;
import com.digitalpetri.swingagent.protocol.Tools;
import com.digitalpetri.swingagent.server.SwingTools;
import com.digitalpetri.swingagent.ui.Stage;
import java.io.IOException;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import javax.swing.JButton;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * The plugins of a directory: a jar that names no class is taken in when the directory is read, and
 * one that names a class waits until a class loader of the application's has that class's file.
 *
 * <p>The jars here hold a manifest and a line that names a plugin among this test's own classes,
 * which is what an application that carries a plugin looks like to the agent.
 */
class PluginDirectoryTest {

  /** A class no class loader has, until a test makes one that has its file. */
  private static final String NEEDED = "late.Needed";

  @TempDir Path directory;

  @TempDir Path applications;

  private Stage stage;
  private PluginHost host;

  @BeforeEach
  void openStage() {
    stage = Stage.open();
    stage.window("Sample", content -> content.add(new JButton("Save")));

    host = new PluginHost(stage.driver(), directory.toString(), Tools.BUILT_IN);

    AtOnce.made.set(0);
    Late.made.set(0);
    Late.carried = null;
  }

  @AfterEach
  void closeStage() {
    host.close();
    stage.close();
  }

  // A plugin taken in before a launcher loaded the application ended under the launcher's class
  // loader and could not link.
  @Test
  void aJarThatNamesAClassWaitsUntilAClassLoaderOfTheApplicationsHasItsFile() throws Exception {
    PluginJarsTest.jar(directory, "now.jar", null, AtOnce.class.getName());

    // It names the plugin of the other jar too, as every class loader over an application names
    // what the
    // application itself carries.
    PluginJarsTest.jar(
        directory, "later.jar", NEEDED, AtOnce.class.getName(), Late.class.getName());

    host.readTheDirectory();

    // The one that names no class is in. The other waits, and discovery says for what.
    assertEquals("read", host.described().get("directory"));
    assertEquals(List.of("at_once"), loaded());
    assertEquals(List.of(), host.described().get("refused"));
    assertEquals(2, host.revision());
    assertEquals(
        List.of(Map.of("jars", List.of("later.jar"), "for", NEEDED, "looks", 1)),
        host.described().get("waiting"));

    // A look that finds nothing is counted and changes nothing.
    host.look();

    assertEquals(
        List.of(Map.of("jars", List.of("later.jar"), "for", NEEDED, "looks", 2)),
        host.described().get("waiting"));
    assertEquals(0, Late.made.get());

    // The application arrives: its class loader is the one the event thread carries from now on.
    Files.createDirectories(applications.resolve("late"));
    Files.write(applications.resolve("late/Needed.class"), new byte[] {1, 2, 3});

    ClassLoader tests = PluginDirectoryTest.class.getClassLoader();
    ClassLoader application = new URLClassLoader(new URL[] {applications.toUri().toURL()}, tests);

    ClassLoader before =
        stage.get(() -> {
          ClassLoader carried = Thread.currentThread().getContextClassLoader();

          Thread.currentThread().setContextClassLoader(application);

          return carried;
        });

    try {
      host.look();
    } finally {
      stage.run(() -> Thread.currentThread().setContextClassLoader(before));
    }

    // Taken in, under the class loader that had the class, which its thread carried meanwhile.
    assertEquals(List.of("at_once", "late"), loaded());
    assertEquals(List.of(), host.described().get("waiting"));
    assertEquals(3, host.revision());
    assertSame(application, Late.carried);
    assertEquals(
        List.of("at_once_hello", "late_hello"),
        host.tools().stream().map(SwingTools.Tool::name).toList());

    // The plugin both jars named was made once, and its second naming is no refusal.
    assertEquals(1, AtOnce.made.get());
    assertEquals(1, Late.made.get());
    assertEquals(List.of(), host.described().get("refused"));

    // Nothing waits any more, and a look is nothing.
    host.look();

    assertEquals(1, Late.made.get());
  }

  // While jars wait, every request would look for their classes: at most once per interval.
  // Driven by a controlled clock so scheduling pauses cannot push a burst past the interval or
  // let a second look fire before the test asserts on the first.
  @Test
  void whileJarsWaitARequestLooksAtMostOnceASecond() throws Exception {
    var nowNanos = new AtomicLong();
    host.close();
    host =
        new PluginHost(
            stage.driver(),
            directory.toString(),
            Tools.BUILT_IN,
            PluginHost.LOOK_EVERY_NANOS,
            PluginHost.SLOW_NANOS,
            PluginHost.TOO_SLOW_NANOS,
            PluginHost.TOO_SLOW_IN_ONE_LOOK_NANOS,
            nowNanos::get);

    PluginJarsTest.jar(directory, "later.jar", NEEDED, Late.class.getName());

    host.readTheDirectory();

    assertEquals(1, looks());

    // Requests that come at once after the directory was read look for nothing: it was just looked
    // for.
    for (int i = 0; i < 200; i++) {
      host.lookForTheDirectory();
    }

    host.awaitPendingWork();
    assertEquals(1, looks());

    // Still within the interval, one nanosecond short: requests still look for nothing.
    nowNanos.set(PluginHost.LOOK_EVERY_NANOS - 1);

    for (int i = 0; i < 200; i++) {
      host.lookForTheDirectory();
    }

    host.awaitPendingWork();
    assertEquals(1, looks());

    // At the interval the next request looks, once, however many come with it.
    nowNanos.set(PluginHost.LOOK_EVERY_NANOS);

    for (int i = 0; i < 200; i++) {
      host.lookForTheDirectory();
    }

    host.awaitPendingWork();
    assertEquals(2, looks());

    // Requests immediately after that look still look for nothing until another interval elapses.
    for (int i = 0; i < 200; i++) {
      host.lookForTheDirectory();
    }

    host.awaitPendingWork();
    assertEquals(2, looks());
  }

  // A plugin that can't be read is refused by its name, and the others are still taken in.
  @Test
  void aJarThatCanNotBeOpenedIsRefusedByItsNameAndADirectoryThatCanNotBeListedSaysSo()
      throws IOException {
    PluginJarsTest.jar(directory, "now.jar", null, AtOnce.class.getName());

    Files.writeString(directory.resolve("broken.jar"), "this is no jar");

    host.readTheDirectory();

    // The jar that could be read is in, and the one that could not is said: it is not passed over.
    assertEquals("read", host.described().get("directory"));
    assertEquals(List.of("at_once"), loaded());

    List<?> refused = (List<?>) host.described().get("refused");

    assertEquals(1, refused.size(), refused.toString());
    assertEquals("broken.jar", ((Map<?, ?>) refused.get(0)).get("jar"));
    assertTrue(
        String.valueOf(((Map<?, ?>) refused.get(0)).get("why"))
            .startsWith("it could not be opened: "),
        refused.toString());

    // Something that is there and is no directory: the state is the directory's own.
    PluginHost other =
        new PluginHost(stage.driver(), directory.resolve("now.jar").toString(), Tools.BUILT_IN);

    try {
      other.readTheDirectory();

      assertTrue(
          String.valueOf(other.described().get("directory")).startsWith("not read: "),
          String.valueOf(other.described()));
    } finally {
      other.close();

      // The agent's server has one plugin host, and the last one made is the one that is asked.
      com.digitalpetri.swingagent.ui.Describers.use(host);
    }
  }

  // What the tests are made of.

  private List<Object> loaded() {
    return ((List<?>) host.described().get("loaded"))
        .stream().map(plugin -> ((Map<?, ?>) plugin).get("id")).map(Object.class::cast).toList();
  }

  private int looks() {
    List<?> waiting = (List<?>) host.described().get("waiting");

    return (Integer) ((Map<?, ?>) waiting.get(0)).get("looks");
  }

  /** A plugin of a jar that names no class. */
  public static final class AtOnce implements AgentPlugin {

    static final AtomicInteger made = new AtomicInteger();

    /** For {@code ServiceLoader}. */
    public AtOnce() {
      made.incrementAndGet();
    }

    @Override
    public String id() {
      return "at_once";
    }

    @Override
    public List<AgentTool> tools(AgentContext context) {
      return List.of(new Hello());
    }
  }

  /** A plugin of a jar that names a class, which notes what the thread that took it in carried. */
  public static final class Late implements AgentPlugin {

    static final AtomicInteger made = new AtomicInteger();

    static volatile @Nullable ClassLoader carried;

    /** For {@code ServiceLoader}. */
    public Late() {
      made.incrementAndGet();
    }

    @Override
    public String id() {
      return "late";
    }

    @Override
    public List<AgentTool> tools(AgentContext context) {
      carried = Thread.currentThread().getContextClassLoader();

      return List.of(new Hello());
    }
  }

  private static final class Hello implements AgentTool {

    @Override
    public String name() {
      return "hello";
    }

    @Override
    public String description() {
      return "A tool of a test's.";
    }

    @Override
    public Map<String, Object> inputSchema() {
      return Map.of("type", "object");
    }

    @Override
    public boolean readOnly() {
      return true;
    }

    @Override
    public Map<String, Object> call(Map<String, Object> arguments) {
      return Map.of("hello", true);
    }
  }
}
