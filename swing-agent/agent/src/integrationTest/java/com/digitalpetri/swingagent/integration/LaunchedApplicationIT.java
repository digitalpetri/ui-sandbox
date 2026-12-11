package com.digitalpetri.swingagent.integration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.digitalpetri.swingagent.testing.AgentClient;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.jar.Attributes;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;
import java.util.jar.JarOutputStream;
import java.util.jar.Manifest;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * An application that a launcher loads later, in a class loader of its own, with plugins in the
 * plugin directory that link against it.
 *
 * <p>When the agent starts, the only class loader there is, is the launcher's, and the event thread
 * carries it. A plugin whose class loader had that one as its parent could not find a class of the
 * application's, for as long as the JVM lives. A jar that names no class gets its parent when the
 * directory is read, from the application's window. Where the launcher has a window of its own
 * first, that is too soon, and a jar says which class it waits for.
 */
@Tag("display")
class LaunchedApplicationIT {

  private static final String TOKEN = "secret";

  private static final String TOOLS = "com.digitalpetri.swingagent/tools";
  private static final String PLUGINS = "com.digitalpetri.swingagent/plugins";

  private static final String NEEDS_CLASS = "Swing-Agent-Needs-Class";

  private static final String APPLICATIONS_CLASS =
      "com/digitalpetri/swingagent/sample/SampleApp.class";

  /**
   * By its name and not by its class: this JVM, the tests' own, has no plugin API, and could not
   * load a plugin.
   */
  private static final String PLACED_PLUGIN =
      "com.digitalpetri.swingagent.integration.ProbePluginOfADirectory";

  private static final ObjectMapper JSON = new ObjectMapper();

  // In an application a launcher loads later, a plugin under the launcher's loader never found a
  // class of the application's.
  @Test
  void aPluginOfTheDirectoryLinksAgainstAnApplicationThatWasLoadedAfterTheAgentStarted()
      throws Exception {
    int port = ProbeProcess.freePort();

    // The sample plugin's jar with the class it names taken out: a jar that names none, whose class
    // loader gets the parent the directory's reading chooses.
    Path plugins = aPluginDirectory("plugins-launched", false);
    Path start = Path.of(System.getProperty("swingagent.workDirectory"), "start-launched");
    Files.deleteIfExists(start);

    try (ProbeProcess launched =
        ProbeProcess.named("launched")
            .application(LaunchedInAChildLoader.class)
            .withWindow()
            .serving(TOKEN, port)
            .environment("SWING_AGENT_PLUGIN_DIR", plugins)
            .jvmArgument("-Dsample.process.tab=on")
            .argument("--application", System.getProperty("swingagent.sampleAppJar"))
            .argument("--start-when", start)
            .start()) {

      // The agent serves while the launcher is still alone: before the application's loader exists.
      launched.await("the agent to serve", () -> ProbeProcess.serves(port));

      assertTrue(
          launched.output().contains("launcher|event-thread-has-application|false"),
          "this test needs an event thread whose class loader has none of the application: "
              + launched.output());

      Files.writeString(start, "now");

      try (AgentClient agent = AgentClient.connect(port, TOKEN)) {
        // The directory is read once the application's window shows, and the plugin taken in a
        // moment
        // later. Its tool is there only if its classes found the application's.
        awaitTheSamplePlugin(launched, agent);

        JsonNode discovered = agent.mcp().discover().path("_meta").path(PLUGINS);

        assertEquals(0, discovered.get("refused").size(), discovered.toString());
        assertEquals(0, discovered.get("waiting").size(), discovered.toString());
        assertEquals(
            List.of("placed", "sample"),
            discovered.get("loaded").findValuesAsText("id"),
            discovered.toString());

        // The thread that took them in carried the application's loader while it did, and not the
        // launcher's: what a plugin's own libraries look through finds the application.
        assertTrue(
            agent
                .ok("placed_carried", Map.of("resource", APPLICATIONS_CLASS))
                .get("found")
                .asBoolean(),
            "the thread that took the plugins in carried a loader without the application");

        theValveIsReadThroughThePlugin(agent);
      }
    }
  }

  // A launcher's own first window made the directory's jars link against the launcher.
  @Test
  void aJarThatNamesAClassWaitsWhileTheLaunchersWindowShowsAndIsTakenInWhenTheApplicationArrives()
      throws Exception {

    int port = ProbeProcess.freePort();

    // The sample plugin's jar as it is built: its manifest names the application's class it links
    // against.
    Path plugins = aPluginDirectory("plugins-waiting", true);

    Path start = Path.of(System.getProperty("swingagent.workDirectory"), "start-the-application");

    Files.deleteIfExists(start);

    try (ProbeProcess launched =
        ProbeProcess.named("waiting")
            .application(LaunchedInAChildLoader.class)
            .withWindow()
            .serving(TOKEN, port)
            .environment("SWING_AGENT_PLUGIN_DIR", plugins)
            .jvmArgument("-Dsample.process.tab=on")
            .argument("--application", System.getProperty("swingagent.sampleAppJar"))
            .argument("--start-when", start)
            .flag("--launcher-window")
            .start()) {

      launched.await("the agent to serve", () -> ProbeProcess.serves(port));

      try (AgentClient agent = AgentClient.connect(port, TOKEN)) {
        // The launcher's window shows, so the directory is read: too soon for a plugin of the
        // application's, which is nowhere yet.
        launched.await(
            "the directory to be read",
            () ->
                "read"
                    .equals(
                        agent
                            .mcp()
                            .discover()
                            .path("_meta")
                            .path(PLUGINS)
                            .path("directory")
                            .asText()));

        JsonNode early = agent.mcp().discover().path("_meta");
        JsonNode waiting = early.path(PLUGINS).path("waiting");

        // The jar that names no class is in. The one that names a class waits, and discovery says
        // which jar, for which class, and that it has been looked for.
        assertEquals(
            List.of("placed"),
            early.path(PLUGINS).get("loaded").findValuesAsText("id"),
            early.toString());
        assertEquals(0, early.path(PLUGINS).get("refused").size(), early.toString());

        assertEquals(1, waiting.size(), early.toString());
        assertEquals(1, waiting.get(0).get("jars").size(), waiting.toString());
        assertTrue(
            waiting.get(0).get("jars").get(0).asText().matches("sample-plugin.*\\.jar"),
            waiting.toString());
        assertEquals(
            "com.digitalpetri.swingagent.sample.ValveMimic", waiting.get(0).get("for").asText());
        assertTrue(waiting.get(0).get("looks").asInt() >= 1, waiting.toString());

        assertEquals(2, early.path(TOOLS).get("revision").asInt());
        assertFalse(hasTool(agent, "sample_valve"));

        // While only the launcher's window shows, a second and more of requests find nothing, and
        // count.
        int looks = waiting.get(0).get("looks").asInt();

        launched.await(
            "another look",
            () ->
                agent
                        .mcp()
                        .discover()
                        .path("_meta")
                        .path(PLUGINS)
                        .path("waiting")
                        .path(0)
                        .path("looks")
                        .asInt()
                    > looks);

        assertFalse(hasTool(agent, "sample_valve"));

        // The launcher starts the application, in a class loader it makes now.
        Files.writeString(start, "now");

        awaitTheSamplePlugin(launched, agent);

        JsonNode late = agent.mcp().discover().path("_meta");

        assertEquals(0, late.path(PLUGINS).get("waiting").size(), late.toString());
        assertEquals(0, late.path(PLUGINS).get("refused").size(), late.toString());
        assertEquals(
            List.of("placed", "sample"),
            late.path(PLUGINS).get("loaded").findValuesAsText("id"),
            late.toString());

        // The list of tools changed when the plugin came, and says so by its number.
        assertEquals(3, late.path(TOOLS).get("revision").asInt());

        theValveIsReadThroughThePlugin(agent);
      }
    }
  }

  // A tool's thread carried the launcher's loader, which has neither the plugin's jar nor the
  // application.
  @Test
  void aToolsThreadCarriesItsPluginsOwnLoaderWhichFindsThePluginsJarAndTheApplication()
      throws Exception {
    int port = ProbeProcess.freePort();

    // A plugin in a jar that is on no class path: not the launcher's, and not the application's.
    Path plugins = Path.of(System.getProperty("swingagent.workDirectory"), "plugins-context");
    Path fixture = Path.of(System.getProperty("swingagent.fixturePluginJar"));

    Files.createDirectories(plugins);
    Files.copy(
        fixture, plugins.resolve(fixture.getFileName()), StandardCopyOption.REPLACE_EXISTING);

    Path start = Path.of(System.getProperty("swingagent.workDirectory"), "start-context");
    Files.deleteIfExists(start);

    try (ProbeProcess launched =
        ProbeProcess.named("context")
            .application(LaunchedInAChildLoader.class)
            .withWindow()
            .serving(TOKEN, port)
            .environment("SWING_AGENT_PLUGIN_DIR", plugins)
            .argument("--application", System.getProperty("swingagent.sampleAppJar"))
            .argument("--start-when", start)
            .start()) {

      launched.await("the agent to serve", () -> ProbeProcess.serves(port));
      Files.writeString(start, "now");

      try (AgentClient agent = AgentClient.connect(port, TOKEN)) {
        launched.await("the plugin's tool", () -> hasTool(agent, "fixture_context"));

        JsonNode found =
            agent.ok(
                "fixture_context",
                Map.of(
                    "resource", "com/digitalpetri/swingagent/fixture/own.txt",
                    "class", "com.digitalpetri.swingagent.sample.SampleApp"));

        // What launched the application has neither the plugin's jar nor the application.
        assertFalse(found.get("launcherHasTheResource").asBoolean(), found.toString());
        assertFalse(found.get("launcherHasTheClass").asBoolean(), found.toString());

        // The tool's thread carries the loader of the plugin's own class, which finds both: the
        // plugin's
        // jar itself, and the application through its parent.
        assertTrue(found.get("carriesThePluginsOwn").asBoolean(), found.toString());
        assertEquals("the fixture plugin's own", found.get("resource").asText());
        assertTrue(found.get("class").asBoolean(), found.toString());
      }
    }
  }

  /** Asks until the sample plugin's tool is served. Asking is what has the agent look. */
  private static void awaitTheSamplePlugin(ProbeProcess launched, AgentClient agent)
      throws InterruptedException {
    long deadline = System.nanoTime() + 90_000_000_000L;

    while (!hasTool(agent, "sample_valve")) {
      JsonNode sofar = agent.mcp().discover().path("_meta").path(PLUGINS);

      assertEquals(0, sofar.path("refused").size(), "the plugin was refused: " + sofar);
      assertTrue(launched.isAlive(), "the launched application ended: " + launched.errors());
      assertTrue(System.nanoTime() < deadline, "the plugin was never taken in: " + sofar);

      Thread.sleep(200);
    }
  }

  /** The plugin works against the application's own classes: the picture of the valve is one. */
  private static void theValveIsReadThroughThePlugin(AgentClient agent) {
    agent.ok(
        "perform", Map.of("action", "select", "query", Map.of("name", "tabs"), "item", "Process"));
    agent.ok("settle");

    assertEquals(0, agent.ok("sample_valve").get("turns").asInt());
    assertEquals(
        1,
        agent
            .ok("locate", Map.of("query", Map.of("label", "Valve", "state", "closed")))
            .get("matchCount")
            .asInt());
  }

  /**
   * The sample application's plugin beside a jar that holds one line: the name of a plugin among
   * the launcher's own classes, which says what the thread that took it in carried.
   *
   * @param namingItsClass whether the sample plugin's jar keeps the class its manifest names, as it
   *     is built, or is a jar that names none.
   */
  private static Path aPluginDirectory(String name, boolean namingItsClass) throws IOException {
    Path directory = Path.of(System.getProperty("swingagent.workDirectory"), name);

    Files.createDirectories(directory);

    try (Stream<Path> built =
        Files.list(Path.of(System.getProperty("swingagent.pluginDirectory")))) {
      for (Path jar : built.toList()) {
        copy(jar, directory.resolve(jar.getFileName()), namingItsClass);
      }
    }

    try (JarOutputStream jar =
        new JarOutputStream(Files.newOutputStream(directory.resolve("placed.jar")))) {
      jar.putNextEntry(
          new ZipEntry("META-INF/services/com.digitalpetri.swingagent.plugin.AgentPlugin"));
      jar.write((PLACED_PLUGIN + "\n").getBytes(StandardCharsets.UTF_8));
      jar.closeEntry();
    }

    return directory;
  }

  /** Copies a jar, with the class its manifest names or without. */
  private static void copy(Path from, Path to, boolean namingItsClass) throws IOException {
    try (JarFile jar = new JarFile(from.toFile())) {
      Manifest manifest = new Manifest(jar.getManifest());

      assertNotNull(
          manifest.getMainAttributes().getValue(NEEDS_CLASS),
          "the sample plugin's jar names the class it links against");

      if (!namingItsClass) {
        manifest.getMainAttributes().remove(new Attributes.Name(NEEDS_CLASS));
      }

      try (JarOutputStream copy = new JarOutputStream(Files.newOutputStream(to), manifest)) {
        for (JarEntry entry : Collections.list(jar.entries())) {
          if (entry.isDirectory() || entry.getName().equalsIgnoreCase(JarFile.MANIFEST_NAME)) {
            continue;
          }

          copy.putNextEntry(new ZipEntry(entry.getName()));

          try (InputStream content = jar.getInputStream(entry)) {
            content.transferTo(copy);
          }

          copy.closeEntry();
        }
      }
    }
  }

  private static boolean hasTool(AgentClient agent, String name) {
    for (JsonNode tool : agent.mcp().request("tools/list", JSON.createObjectNode()).get("tools")) {
      if (tool.get("name").asText().equals(name)) {
        return true;
      }
    }

    return false;
  }
}
