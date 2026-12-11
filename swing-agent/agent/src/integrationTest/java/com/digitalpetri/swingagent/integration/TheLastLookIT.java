package com.digitalpetri.swingagent.integration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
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
 * The last look at where a real drag is dropped: made with the button held, in the turn of the
 * event thread whose last statement lets the button go. On a real display, with real input: a drag
 * a component follows with its own listeners, and one that drag and drop carries.
 */
@Tag("display")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class TheLastLookIT {

  private static final String TOKEN = "last-look-token";

  private static final Map<String, Object> GRIP = Map.of("name", "grip");
  private static final Map<String, Object> CHIPS = Map.of("name", "chips");
  private static final Map<String, Object> CANVAS = Map.of("name", "canvas");

  private static final List<Integer> SIZE = List.of(200, 120);
  private static final List<Integer> AROUND = List.of(40, 50, 20, 20);

  private Probed probed;

  @BeforeAll
  void startProbed() throws Exception {
    probed = Probed.start("last-look-shared");
  }

  @AfterAll
  void stopProbed() {
    if (probed != null) {
      probed.close();
    }
  }

  // By real input the button was let go 0.6 s or more after the far end was looked at, on whatever
  // was there by then.
  @Test
  @Order(1)
  void aDropIsLetGoOnWhatTheLastLookSawAndTheAnswerSaysBothPicturesAndHowSoonItWasTaken()
      throws Exception {
    AgentClient agent = probed.agent;
    String atRest = shown(agent);

    // Followed by the grip's own listeners: no drag and drop, and the application hears the
    // release.
    JsonNode followed =
        agent.ok("perform", Map.of("action", "drag", "query", GRIP, "to", held(atRest, null)));

    assertEquals("robot", followed.get("method").asText(), followed.toString());
    assertEquals(atRest, followed.get("dropped").get("seen").get("hash").asText());
    assertEquals(atRest, followed.get("dropped").get("seen").get("atRelease").asText());
    assertFalse(followed.get("dropped").has("accepted"), followed.toString());

    // Carried by drag and drop, onto a canvas that takes the drop.
    JsonNode carried =
        agent.ok(
            "perform",
            Map.of("action", "drag", "query", CHIPS, "item", "Chip", "to", held(atRest, null)));

    assertTrue(carried.get("dropped").get("accepted").asBoolean(), carried.toString());
    assertEquals(atRest, carried.get("dropped").get("seen").get("atRelease").asText());
    assertEquals("drops|1", probed.probe.ask("drops").get(0));

    System.out.println(
        "[last-look] from the release being sent to the application taking it: "
            + followed.get("dropped").get("takenAfterMs")
            + " ms for a drag a component follows itself, "
            + carried.get("dropped").get("takenAfterMs")
            + " ms for one that drag and drop carries");
  }

  // A drop target paints where a drop would go while a drag is held over it: one picture refuses
  // it, two let it through.
  @Test
  @Order(2)
  void aTargetThatShowsADragOverItIsRefusedAtTheLastLookOnOnePictureAndDroppedOnWithTwo()
      throws Exception {
    AgentClient agent = probed.agent;
    String atRest = shown(agent);

    probed.probe.ask("feedback");

    Map<String, Object> drag =
        Map.of("action", "drag", "query", CHIPS, "item", "Chip", "to", held(atRest, null));

    // With the button held the canvas shows the drag over it. Held to the one picture, nothing is
    // dropped.
    JsonNode refused = agent.error("perform", drag);

    assertEquals("ambiguous", refused.get("code").asText(), refused.toString());
    assertTrue(refused.get("lastLook").asBoolean(), refused.toString());
    assertEquals(atRest, refused.get("expected").get("hash").asText());

    String underTheDrag = refused.get("seen").get("hash").asText();

    assertNotEquals(atRest, underTheDrag);

    // A drag and drop was under way, so it was given up as a person gives one up: with Escape.
    assertTrue(refused.get("escape").asBoolean(), refused.toString());
    assertTrue(refused.get("sent").toString().contains("Escape"), refused.toString());

    agent.ok("settle", Map.of("quiet_ms", 20));

    assertEquals("drops|1", probed.probe.ask("drops").get(0));
    assertEquals(atRest, shown(agent), "the canvas after the drag was given up");

    // A caller that kept the picture of that moment too gives both, and the drop is made.
    JsonNode made =
        agent.ok(
            "perform",
            Map.of(
                "action",
                "drag",
                "query",
                CHIPS,
                "item",
                "Chip",
                "to",
                held(atRest, underTheDrag)));

    assertEquals(underTheDrag, made.get("dropped").get("seen").get("atRelease").asText());
    assertTrue(made.get("dropped").get("accepted").asBoolean(), made.toString());
    assertEquals("drops|2", probed.probe.ask("drops").get(0));
  }

  // A canvas that repaints under a held drag must get no drop, and the release must not leave a key
  // held.
  @Test
  @Order(3)
  void aCanvasThatRepaintsUnderADragIsRefusedWithNoKeyAndOneThatNeverHoldsStillSaysSo()
      throws Exception {
    AgentClient agent = probed.agent;
    String atRest = shown(agent);

    probed.probe.ask("recolor-under-drag");

    JsonNode refused =
        agent.error("perform", Map.of("action", "drag", "query", GRIP, "to", held(atRest, null)));

    assertEquals("ambiguous", refused.get("code").asText(), refused.toString());
    assertTrue(refused.get("lastLook").asBoolean(), refused.toString());

    // No drag and drop was under way: no key was pressed, and the button was let go where it went
    // down.
    assertFalse(refused.get("escape").asBoolean(), refused.toString());
    assertEquals(4, refused.get("sent").size(), refused.toString());
    assertEquals(
        refused.get("sent").get(0).get("press"), refused.get("sent").get(3).get("release"));

    // The button is up: the next drag is made, on the canvas as it shows now.
    String now = shown(agent);

    assertTrue(
        agent
            .ok("perform", Map.of("action", "drag", "query", GRIP, "to", held(now, null)))
            .has("dropped"));

    // A canvas that asks to be painted again each time it has painted has no moment to be held
    // to.
    probed.probe.ask("animate");

    JsonNode restless =
        agent.error(
            "perform", Map.of("action", "drag", "query", GRIP, "to", held(shown(agent), null)));

    assertEquals("ambiguous", restless.get("code").asText(), restless.toString());
    assertEquals("kept_repainting", restless.get("why").asText(), restless.toString());
    assertTrue(restless.get("lastLook").asBoolean(), restless.toString());
  }

  private static Map<String, Object> held(String hash, String atRelease) {
    Map<String, Object> seen =
        atRelease == null
            ? Map.of("region", AROUND, "hash", hash)
            : Map.of("region", AROUND, "hash", hash, "atRelease", atRelease);

    return Map.of("query", CANVAS, "at", List.of(50, 60), "size", SIZE, "seen", seen);
  }

  private static String shown(AgentClient agent) {
    AgentClient.Result picture =
        agent.call("screenshot", Map.of("query", CANVAS, "region", AROUND));

    assertFalse(picture.isError(), picture.text());

    return picture.body().get("hash").asText();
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
