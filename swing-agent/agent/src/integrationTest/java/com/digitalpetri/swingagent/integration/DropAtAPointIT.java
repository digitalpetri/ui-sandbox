package com.digitalpetri.swingagent.integration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import com.digitalpetri.swingagent.testing.AgentClient;
import com.fasterxml.jackson.databind.JsonNode;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.util.List;
import java.util.Map;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.TestMethodOrder;

/**
 * A drag that ends at a point of a component the agent can't see into, held to what its caller saw
 * before, and the picture of a part of that component that a caller keeps beside it. On a real
 * display, with real input and real peers: a second window of the JVM, and a component the
 * operating system draws.
 */
@Tag("display")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class DropAtAPointIT {

  private static final String TOKEN = "drop-at-a-point-token";

  private static final Map<String, Object> GRIP = Map.of("name", "grip");
  private static final Map<String, Object> CANVAS = Map.of("name", "canvas");

  private static final List<Integer> SIZE = List.of(200, 120);

  private Editor editor;

  @BeforeAll
  void startEditor() throws Exception {
    editor = Editor.start("drop-shared");
  }

  @AfterAll
  void stopEditor() {
    if (editor != null) {
      editor.close();
    }
  }

  // Only a real display has native peers, whose blank patch would match itself whatever they show.
  @Test
  @Order(1)
  void aRegionsPictureIsThatRegionOfTheWholeComponentsPictureAndWhatCanNotBeKeptIsRefused()
      throws Exception {
    AgentClient agent = editor.agent;

    agent.ok("settle", Map.of("quiet_ms", 20));

    BufferedImage whole = picture(agent, Map.of("query", CANVAS));
    AgentClient.Result part =
        agent.call("screenshot", Map.of("query", CANVAS, "region", List.of(18, 28, 64, 48)));

    assertFalse(part.isError(), part.text());

    BufferedImage region = ImageIO.read(new ByteArrayInputStream(part.image()));

    assertEquals(64, region.getWidth());
    assertEquals(48, region.getHeight());
    assertTrue(part.text().contains("\"region\":[18,28,64,48]"), part.text());

    for (int y = 0; y < 48; y++) {
      for (int x = 0; x < 64; x++) {
        assertEquals(whole.getRGB(18 + x, 28 + y), region.getRGB(x, y), "at " + x + "," + y);
      }
    }

    // A component the operating system draws paints nothing into an image: refused, and never
    // blank.
    JsonNode drawnElsewhere =
        agent.error(
            "screenshot",
            Map.of("query", Map.of("name", "native"), "region", List.of(0, 0, 20, 20)));

    assertEquals("unsupported", drawnElsewhere.get("code").asText(), drawnElsewhere.toString());
    assertEquals("native_peer", drawnElsewhere.get("why").asText());
  }

  // On a real display: a held drop goes only where a person could drop, never under another window
  // of the JVM.
  @Test
  @Order(2)
  void anotherWindowOfTheJvmThatHoldsThePointIsInTheWay() throws Exception {
    AgentClient agent = editor.agent;

    editor.probe.ask("cover");
    agent.ok("settle", Map.of("quiet_ms", 20));

    JsonNode covered =
        agent.error(
            "perform",
            Map.of(
                "action",
                "drag",
                "query",
                GRIP,
                "to",
                Map.of("query", CANVAS, "at", List.of(50, 60), "size", SIZE)));

    assertEquals("obscured", covered.get("code").asText(), covered.toString());
    assertEquals("Cover", covered.get("window").get("text").asText(), covered.toString());

    // Sent as events, which would reach the canvas whatever lies over it, a held drop is refused
    // as well.
    JsonNode asEvents =
        agent.error(
            "perform",
            Map.of(
                "action",
                "drag",
                "query",
                GRIP,
                "to",
                Map.of("query", CANVAS, "at", List.of(50, 60), "size", SIZE),
                "method",
                "events"));

    assertEquals("obscured", asEvents.get("code").asText(), asEvents.toString());
    assertEquals("Cover", asEvents.get("window").get("text").asText(), asEvents.toString());

    // One that is not held goes through as events, as it always did.
    JsonNode notHeld =
        agent.ok(
            "perform",
            Map.of(
                "action",
                "drag",
                "query",
                GRIP,
                "to",
                Map.of("query", CANVAS, "at", List.of(50, 60)),
                "method",
                "events"));

    assertEquals("events", notHeld.get("method").asText(), notHeld.toString());

    // Iconified, the other window still says it is showing, and it is over nothing: the held drop
    // is made.
    editor.probe.ask("iconify-cover");
    agent.ok("settle", Map.of("quiet_ms", 20));

    JsonNode underNothing =
        agent.ok(
            "perform",
            Map.of(
                "action",
                "drag",
                "query",
                GRIP,
                "to",
                Map.of("query", CANVAS, "at", List.of(50, 60), "size", SIZE),
                "method",
                "events"));

    assertEquals("[200,120]", underNothing.get("dropped").get("size").toString());
  }

  private static BufferedImage picture(AgentClient agent, Map<String, Object> arguments)
      throws IOException {
    AgentClient.Result result = agent.call("screenshot", arguments);

    assertFalse(result.isError(), result.text());

    return ImageIO.read(new ByteArrayInputStream(result.image()));
  }

  /** A probe with its editor window, told that the display is its own. */
  private record Editor(ProbeProcess probe, AgentClient agent) implements AutoCloseable {

    static Editor start(String name) throws Exception {
      // Only where the run says so. Anywhere else the display may be a person's.
      assumeTrue(
          Boolean.getBoolean("swingagent.ownDisplay"), "this needs a display of the tests' own");

      int port = ProbeProcess.freePort();

      ProbeProcess probe =
          ProbeProcess.named(name)
              .serving(TOKEN, port)
              .environment("SWING_AGENT_OWN_DISPLAY", "yes")
              .withWindow()
              .flag("--canvas")
              .start();

      try {
        probe.awaitReady();
        probe.await("the agent to serve", () -> ProbeProcess.serves(port));

        return new Editor(probe, AgentClient.connect(port, TOKEN));
      } catch (Exception | Error e) {
        probe.close();

        throw e;
      }
    }

    @Override
    public void close() {
      agent.close();
      probe.close();
    }
  }
}
