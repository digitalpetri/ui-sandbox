package com.digitalpetri.swingagent.integration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.digitalpetri.swingagent.testing.AgentClient;
import com.fasterxml.jackson.databind.JsonNode;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * More than one application with the agent on one machine, as in a container where every JVM is
 * given it through {@code JAVA_TOOL_OPTIONS} and all of them have the same settings.
 *
 * <p>The applications here are headless JVMs: they have an event thread, so the agent serves, and
 * no window.
 */
class SeveralJvmsIT {

  private static final String TOKEN = "several-jvms-token";

  /** Where the answer to {@code server/discover} says which JVM the agent is in. */
  private static final String JVM = "com.digitalpetri.swingagent/jvm";

  // Every JVM of a container is given the agent: one with no UI must not take a port of the range
  // or hear from it.
  @Test
  void aJvmWithNoUiTakesNoPortAndHearsNothingFromTheAgent() throws Exception {
    int first = ProbeProcess.freePorts(3);

    try (ProbeProcess quiet =
        ProbeProcess.named("no-ui")
            .application(NoUi.class)
            .throughToolOptions()
            .environment("SWING_AGENT_TOKEN", TOKEN)
            .environment("SWING_AGENT_PORT", first + "-" + (first + 2))
            .start()) {

      quiet.await("the application to run", () -> quiet.output().contains("running"));

      // Long enough for an agent that meant to serve to have done so: it looks for an event thread
      // ten times a second.
      Thread.sleep(400);

      for (int port = first; port <= first + 2; port++) {
        assertFalse(listens(port), "something listens on " + port);
      }

      quiet.finish();

      assertEquals(List.of("running", "finished"), quiet.output());

      // Nothing from the agent. The one line there is, is the JVM's own, about what it was given.
      assertEquals(List.of(), quiet.agentLines());
      assertEquals(1, quiet.errors().size(), quiet.errors().toString());
      assertTrue(
          quiet.errors().get(0).startsWith("Picked up JAVA_TOOL_OPTIONS: -javaagent:"),
          quiet.errors().get(0));
    }
  }

  // Applications started together with one range each take a port of their own, and discovery tells
  // them apart.
  @Test
  void twoApplicationsStartedTogetherWithTheSameRangeEachTakeAPortAndDiscoverySaysWhichIsWhich()
      throws Exception {
    int first = ProbeProcess.freePorts(3);
    String range = first + "-" + (first + 2);

    try (ProbeProcess one = inAContainer("together-1", range).start();
        ProbeProcess two = inAContainer("together-2", range).start()) {

      one.await("the first agent to serve", () -> one.servedPort() != 0);
      two.await("the second agent to serve", () -> two.servedPort() != 0);

      // Each took a port of the range, and not the same one. Which took which is not to be known
      // from
      // the port: it is whichever bound first.
      assertNotEquals(one.servedPort(), two.servedPort());

      for (ProbeProcess application : List.of(one, two)) {
        int port = application.servedPort();

        assertTrue(port >= first && port <= first + 2, port + " is not in " + range);
        assertEquals(
            List.of("[swing-agent] MCP server listening on http://127.0.0.1:" + port + "/mcp"),
            application.agentLines());

        // Asked who is there, each agent names its own JVM.
        try (AgentClient agent = AgentClient.connect(port, TOKEN)) {
          JsonNode jvm = agent.discovered().get("_meta").get(JVM);

          assertEquals(application.pid(), jvm.get("pid").asLong(), jvm.toString());
          assertEquals(Probe.class.getName(), jvm.get("main").asText());
          assertTrue(
              jvm.get("startedAtEpochMs").asLong() <= System.currentTimeMillis(), jvm.toString());

          assertEquals(0, agent.ok("observe").get("windows").size());
        }
      }

      one.finish();
      two.finish();
    }
  }

  // With port zero the agent's line is the only way a launcher learns the port.
  @Test
  void portZeroIsLeftToTheSystemAndTheAgentsLineSaysWhichItChose() throws Exception {
    try (ProbeProcess anywhere = inAContainer("port-zero", "0").start()) {
      anywhere.await("the agent to serve", () -> anywhere.servedPort() != 0);

      assertTrue(ProbeProcess.serves(anywhere.servedPort()));

      anywhere.finish();
    }
  }

  /**
   * An application as a container starts one: the agent and its settings come from the environment.
   */
  private static ProbeProcess.Launch inAContainer(String name, String ports) {
    return ProbeProcess.named(name)
        .throughToolOptions()
        .environment("SWING_AGENT_TOKEN", TOKEN)
        .environment("SWING_AGENT_PORT", ports);
  }

  private static boolean listens(int port) {
    try (Socket socket = new Socket()) {
      socket.connect(new InetSocketAddress(InetAddress.getLoopbackAddress(), port), 200);

      return true;
    } catch (IOException e) {
      return false;
    }
  }
}
