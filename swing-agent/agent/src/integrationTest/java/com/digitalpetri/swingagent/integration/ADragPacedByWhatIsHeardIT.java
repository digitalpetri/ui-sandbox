package com.digitalpetri.swingagent.integration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import com.digitalpetri.swingagent.testing.AgentClient;
import com.fasterxml.jackson.databind.JsonNode;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.TestMethodOrder;

/**
 * A real drag on an application that is busy or starts drag and drop on the press: the gesture
 * waits for the application at the two moments that decide a drop.
 */
@Tag("display")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class ADragPacedByWhatIsHeardIT {

  private static final String TOKEN = "paced-drag-token";

  private static final Map<String, Object> CHIPS = Map.of("name", "chips");
  private static final Map<String, Object> CANVAS = Map.of("name", "canvas");

  private static final Map<String, Object> ONTO_THE_CANVAS =
      Map.of("query", CANVAS, "at", List.of(50, 60));

  private Probed probed;

  @BeforeAll
  void startProbed() throws Exception {
    probed = Probed.start("paced-shared");
  }

  @AfterAll
  void stopProbed() {
    if (probed != null) {
      probed.close();
    }
  }

  // A component that begins drag and drop on the press gets no drag event, and such a drag waited
  // out 1.5 s every time.
  @Test
  @Order(1)
  void aDragThatBeginsOnThePressItselfIsHeardFromDragAndDropAndNotWaitedOutFor() throws Exception {
    // Drag and drop has such a drag before the pointer has moved, and no component is sent a
    // drag event for it. That the drag is under way is heard from drag and drop itself: waited
    // for as a drag event, it would take a second and a half longer every time.
    long began = System.nanoTime();

    JsonNode dragged =
        probed.agent.ok(
            "perform",
            Map.of("action", "drag", "query", Map.of("name", "presser"), "to", ONTO_THE_CANVAS));

    long tookMs = (System.nanoTime() - began) / 1_000_000;

    assertTrue(dragged.get("dropped").path("takenUp").asBoolean(), dragged.toString());
    assertTrue(dragged.get("dropped").path("accepted").asBoolean(), dragged.toString());
    assertEquals(
        "transfer_handler", dragged.get("dropped").path("readyBy").asText(), dragged.toString());
    assertFalse(dragged.get("dropped").has("attempts"), dragged.toString());
    assertEquals("drops|1", probed.probe.ask("drops").get(0));

    System.out.println(
        "[paced-drag] a drag that begins on the press, from the call to its answer: "
            + tookMs
            + " ms");
  }

  // A drag sent on a clock to a busy application found nothing to carry: what its press set up was
  // undone first.
  @Test
  @Order(2)
  void aDropIsTakenThoughTheEventThreadIsKeptWhileTheDragIsOnItsWay() throws Exception {
    // From the press on, the application does 900 ms of work on its event thread: longer than
    // the pointer is on its way. Sent without a wait, every move is over before drag and drop
    // begins, the canvas hears nothing of the drag, and the drop is not taken.
    probed.probe.ask("busy-under-drag");

    JsonNode dragged =
        probed.agent.ok(
            "perform",
            Map.of(
                "action",
                "drag",
                "query",
                CHIPS,
                "item",
                "Chip",
                "to",
                ONTO_THE_CANVAS,
                "timeout_ms",
                15000));

    assertTrue(dragged.get("dropped").path("accepted").asBoolean(), dragged.toString());
    assertFalse(dragged.get("dropped").has("attempts"), dragged.toString());
    assertEquals("drops|2", probed.probe.ask("drops").get(0));
  }

  /** A probe with its editor window, told that the display is its own. */
  private record Probed(ProbeProcess probe, AgentClient agent) implements AutoCloseable {

    static Probed start(String name) throws Exception {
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

        AgentClient agent = AgentClient.connect(port, TOKEN);

        agent.ok("settle", Map.of("quiet_ms", 20));

        return new Probed(probe, agent);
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
