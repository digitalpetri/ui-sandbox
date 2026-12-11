package com.digitalpetri.swingagent.integration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.digitalpetri.swingagent.testing.AgentClient;
import com.digitalpetri.swingagent.testing.McpException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.jar.JarFile;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * The plugin point against the packaged agent, in an application with no window: where the plugin
 * API is, what an application's own code registers, and what the agent is without the API. It needs
 * no display.
 *
 * <p>The plugins of a directory are found once the application has a window, so those are for the
 * tests that show one.
 */
class PluginPointIT {

  private static final String TOKEN = "secret";

  private static final String TOOLS = "com.digitalpetri.swingagent/tools";
  private static final String PLUGINS = "com.digitalpetri.swingagent/plugins";

  private static final List<String> BUILT_IN =
      List.of("observe", "locate", "describe", "perform", "settle", "read", "screenshot");

  private static final Path AGENT_JAR = Path.of(System.getProperty("swingagent.agentJar"));

  private static final ObjectMapper JSON = new ObjectMapper();

  // The plugin API is on the bootstrap class path from the jar beside the agent's: two copies would
  // be two sets of types.
  @Test
  void theApiIsAJarOfItsOwnBesideTheAgentsNamedByTheAgentsManifest() throws Exception {
    String named;

    try (JarFile agent = new JarFile(AGENT_JAR.toFile())) {
      named = agent.getManifest().getMainAttributes().getValue("Boot-Class-Path");

      // Nothing of the API is in the agent's own jar: two copies would be two sets of types.
      assertTrue(
          agent.stream().noneMatch(entry -> entry.getName().contains("swingagent/plugin/")),
          "the agent's jar carries the plugin API");
    }

    assertEquals("swing-agent-plugin-api.jar", named);

    try (JarFile api = new JarFile(AGENT_JAR.resolveSibling(named).toFile())) {
      List<String> classes =
          api.stream()
              .map(entry -> entry.getName())
              .filter(name -> name.endsWith(".class"))
              .toList();

      // Its own package and nothing else: what goes on the bootstrap class path is seen by
      // everything.
      assertFalse(classes.isEmpty());
      assertTrue(
          classes.stream().allMatch(name -> name.startsWith("com/digitalpetri/swingagent/plugin/")),
          classes.toString());
    }
  }

  // The end-to-end run of the plugin point against the agent as it ships: what an application
  // registers is served.
  @Test
  void whatAnApplicationRegistersIsServedWhetherItCameBeforeTheAgentOrAfter() throws Exception {
    int port = ProbeProcess.freePort();

    // Registered in main before the application has an event thread: before the agent serves.
    // The probe has no window, so keep its headless event thread alive while the test runs:
    // otherwise AWT auto-shuts it down after ~1 s of idleness before early_whoami hops to it.
    try (ProbeProcess probe =
        ProbeProcess.named("plugin")
            .serving(TOKEN, port)
            .flag("--plugin")
            .flag("--keep-event-thread")
            .start()) {
      probe.awaitReady();
      probe.await("the agent to serve", () -> ProbeProcess.serves(port));
      probe.await("the agent to announce its address", () -> probe.servedPort() == port);

      try (AgentClient agent = AgentClient.connect(port, TOKEN)) {
        // The plugin is taken in on a thread of its own, a moment after the agent starts.
        probe.await("the plugin's tool", () -> toolNames(agent).contains("early_whoami"));

        JsonNode plugins = agent.mcp().discover().path("_meta").path(PLUGINS);

        assertTrue(plugins.get("api").asBoolean(), plugins.toString());
        // A directory is looked for once the application has a window, which this one never has.
        assertEquals(
            "waiting for the application's first window", plugins.get("directory").asText());
        assertEquals("early", plugins.get("loaded").get(0).get("id").asText());
        assertEquals("7", plugins.get("loaded").get(0).get("version").asText());
        assertEquals("registered", plugins.get("loaded").get(0).get("from").asText());

        // The agent's own tools first, as they were, and the plugin's after them.
        List<String> expected = new ArrayList<>(BUILT_IN);
        expected.add("early_whoami");

        assertEquals(expected, toolNames(agent));
        assertFalse(
            agent.discovered().get("capabilities").get("tools").get("listChanged").asBoolean());

        // The list has a number, in every result. One plugin's tools arrived: it is 2.
        assertEquals(2, revision(agent.mcp().request("tools/list", JSON.createObjectNode())));
        assertEquals(2, revision(agent.mcp().discover()));

        // The tool runs in the application's class loader, links against the API from the bootstrap
        // class path, and reaches the event thread through the agent.
        JsonNode who = agent.ok("early_whoami", Map.of("word", "hello"));

        assertEquals("early", who.get("plugin").asText());
        assertEquals("true", who.get("loader").asText());
        assertEquals("null", who.get("api").asText(), "the API is not on the bootstrap class path");
        assertTrue(who.get("eventThread").asText().startsWith("AWT-EventQueue"), who.toString());
        assertEquals("hello", who.get("given").get("word").asText());

        // Its failure is a tool's failure, in the agent's own codes.
        assertEquals("not_found", agent.errorCode("early_whoami", Map.of("fail", "no such thing")));

        // A second plugin, registered while the application runs: the number goes up, and a client
        // that
        // sees it lists again.
        probe.ask("register-plugin");
        probe.await("the second plugin's tool", () -> toolNames(agent).contains("late_whoami"));

        assertEquals(3, revision(agent.mcp().request("tools/list", JSON.createObjectNode())));
        assertEquals("late", agent.ok("late_whoami").get("plugin").asText());

        // A tool that is not there says the number too.
        McpException unknown =
            assertThrows(
                McpException.class,
                () ->
                    agent
                        .mcp()
                        .request("tools/call", JSON.createObjectNode().put("name", "nobody_home")));

        assertEquals(
            3, unknown.data().get("tools").get("revision").asInt(), String.valueOf(unknown.data()));
      }

      // Whatever threads the plugins were given, none carries the agent's class loader and all are
      // daemons.
      probe.assertNoThreadCarriesTheAgentsLoader();

      probe.finish();

      // The agent's one line and nothing else: taking a plugin in is said in discovery, and not
      // written.
      assertEquals(
          List.of("[swing-agent] MCP server listening on http://127.0.0.1:" + port + "/mcp"),
          probe.errors());
    }
  }

  // Where the API's jar is missing the JVM says nothing: the agent must serve without plugins and
  // say so.
  @Test
  void withoutTheApisJarBesideItTheAgentServesAsItDidAndSaysThatPluginsAreOff(
      @TempDir Path elsewhere) throws Exception {

    // The agent's jar alone, where no plugin API sits beside it.
    Path alone = Files.copy(AGENT_JAR, elsewhere.resolve(AGENT_JAR.getFileName()));
    int port = ProbeProcess.freePort();

    try (ProbeProcess probe =
        ProbeProcess.named("no-api")
            .agentJar(alone)
            .serving(TOKEN, port)
            .environment("SWING_AGENT_PLUGIN_DIR", elsewhere)
            .flag("--keep-event-thread")
            .start()) {
      probe.awaitReady();
      probe.await("the agent to serve", () -> ProbeProcess.serves(port));
      probe.await("the agent to announce its address", () -> probe.servedPort() == port);

      try (AgentClient agent = AgentClient.connect(port, TOKEN)) {
        JsonNode plugins = agent.discovered().path("_meta").path(PLUGINS);

        assertFalse(plugins.get("api").asBoolean(), plugins.toString());
        assertTrue(plugins.get("directory").asText().startsWith("not read"), plugins.toString());
        assertEquals(0, plugins.get("loaded").size());
        assertEquals(0, plugins.get("waiting").size());

        assertEquals(BUILT_IN, toolNames(agent));
        assertEquals(1, revision(agent.mcp().discover()));
        assertTrue(agent.ok("settle", Map.of("quiet_ms", 10)).get("settled").asBoolean());
      }

      probe.finish();

      assertEquals(
          List.of("[swing-agent] MCP server listening on http://127.0.0.1:" + port + "/mcp"),
          probe.errors());
    }
  }

  private static List<String> toolNames(AgentClient agent) {
    List<String> names = new ArrayList<>();

    for (JsonNode tool : agent.mcp().request("tools/list", JSON.createObjectNode()).get("tools")) {
      names.add(tool.get("name").asText());
    }

    return names;
  }

  private static int revision(JsonNode result) {
    JsonNode tools = result.path("_meta").path(TOOLS);

    assertNotNull(tools.get("revision"), result.toString());
    assertNull(tools.get("listChanged"));

    return tools.get("revision").asInt();
  }
}
