package com.digitalpetri.swingagent.integration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.digitalpetri.swingagent.testing.AgentClient;
import com.fasterxml.jackson.databind.JsonNode;
import java.util.Map;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * The agent installed with a directory named {@code plugins} beside its jar, and told of no plugin
 * directory: it finds the plugins there.
 */
@DrivesSampleApp(
    options = "-Dsample.process.tab=on",
    plugins = DrivesSampleApp.Plugins.BESIDE_THE_AGENT)
@Tag("display")
class PluginsBesideTheAgentIT {

  private static final String PLUGINS = "com.digitalpetri.swingagent/plugins";

  // Where no plugin directory is named, the agent looks in plugins beside its own jar, where a
  // container's image can install them.
  @Test
  void thePluginsBesideTheAgentAreFoundWithNoDirectoryNamed(AgentClient agent)
      throws InterruptedException {
    long deadline = System.nanoTime() + 60_000_000_000L;

    JsonNode plugins = agent.mcp().discover().path("_meta").path(PLUGINS);

    // Read once the window shows, on a thread of the agent's: a moment after the first request that
    // finds one.
    while (!plugins.get("directory").asText().equals("read")) {
      assertTrue(System.nanoTime() < deadline, "the directory was never read: " + plugins);

      Thread.sleep(100);

      plugins = agent.mcp().discover().path("_meta").path(PLUGINS);
    }

    assertEquals("sample", plugins.get("loaded").get(0).get("id").asText(), plugins.toString());
    assertEquals("directory", plugins.get("loaded").get(0).get("from").asText());

    // And its tool answers, once the picture it speaks of shows.
    agent.ok(
        "perform", Map.of("action", "select", "query", Map.of("name", "tabs"), "item", "Process"));
    agent.ok("settle");

    assertEquals(0, agent.ok("sample_valve").get("turns").asInt());
  }
}
