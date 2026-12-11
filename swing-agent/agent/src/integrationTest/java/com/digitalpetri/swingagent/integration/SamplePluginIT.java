package com.digitalpetri.swingagent.integration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.digitalpetri.swingagent.testing.AgentClient;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * The sample application with its plugin, found in a plugin directory, against the packaged agent
 * on a display.
 */
@DrivesSampleApp(options = "-Dsample.process.tab=on", plugins = DrivesSampleApp.Plugins.NAMED)
@Tag("display")
class SamplePluginIT {

  private static final String TOOLS = "com.digitalpetri.swingagent/tools";
  private static final String PLUGINS = "com.digitalpetri.swingagent/plugins";

  private static final ObjectMapper JSON = new ObjectMapper();

  /**
   * The plugin is read from its directory once the window shows, on a thread of the agent's: a
   * moment later.
   */
  @BeforeEach
  void waitForThePluginAndShowTheProcessTab(AgentClient agent) throws InterruptedException {
    long deadline = System.nanoTime() + 60_000_000_000L;

    while (!toolNames(agent).contains("sample_valve")) {
      assertTrue(
          System.nanoTime() < deadline,
          "the plugin's tool never came: " + agent.mcp().discover().path("_meta").path(PLUGINS));

      Thread.sleep(100);
    }

    agent.ok(
        "perform", Map.of("action", "select", "query", Map.of("name", "tabs"), "item", "Process"));
    agent.ok("settle");
  }

  // The end-to-end run of the sample plugin as an environment mounts it: found in the plugin
  // directory and named in discovery.
  @Test
  void thePluginOfTheDirectoryIsLoadedAndDiscoverySaysWhichItIs(AgentClient agent) {
    JsonNode discovered = agent.mcp().discover();
    JsonNode plugins = discovered.path("_meta").path(PLUGINS);

    assertTrue(plugins.get("api").asBoolean(), plugins.toString());
    assertEquals("read", plugins.get("directory").asText());
    assertEquals(0, plugins.get("refused").size(), plugins.toString());

    // Its jar names the application's class it links against, which was there at the first look.
    assertEquals(0, plugins.get("waiting").size(), plugins.toString());

    JsonNode sample = plugins.get("loaded").get(0);

    assertEquals("sample", sample.get("id").asText());
    assertEquals("1", sample.get("version").asText());
    assertEquals("directory", sample.get("from").asText());
    assertEquals(
        List.of("sample_valve", "sample_idle"),
        List.of(sample.get("tools").get(0).asText(), sample.get("tools").get(1).asText()));

    JsonNode describes = sample.get("describes").get(0);

    assertEquals("com.digitalpetri.swingagent.sample.ValveMimic", describes.get("type").asText());
    assertFalse(describes.has("off"), describes.toString());

    // The agent's own tools are the first seven, as they were, and the list says by its number that
    // it
    // has changed since the agent started. The agent does not say that it will tell anyone.
    assertEquals(
        List.of(
            "observe",
            "locate",
            "describe",
            "perform",
            "settle",
            "read",
            "screenshot",
            "sample_valve",
            "sample_idle"),
        toolNames(agent));
    assertEquals(2, discovered.path("_meta").path(TOOLS).get("revision").asInt());
    assertEquals(
        2,
        agent
            .mcp()
            .request("tools/list", JSON.createObjectNode())
            .path("_meta")
            .path(TOOLS)
            .get("revision")
            .asInt());
    assertFalse(discovered.get("capabilities").get("tools").get("listChanged").asBoolean());

    JsonNode idle = agent.ok("sample_idle", Map.of("wait", true));
    assertTrue(idle.get("idle").asBoolean(), idle.toString());
    assertEquals(0, idle.get("inFlight").asInt(), idle.toString());
  }

  private static List<String> toolNames(AgentClient agent) {
    List<String> names = new ArrayList<>();

    for (JsonNode tool : agent.mcp().request("tools/list", JSON.createObjectNode()).get("tools")) {
      names.add(tool.get("name").asText());
    }

    return names;
  }
}
