package com.digitalpetri.swingagent.integration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import com.digitalpetri.swingagent.testing.AgentClient;
import com.fasterxml.jackson.databind.JsonNode;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * A drag that was drag and drop before, as its caller says, and that drag and drop does not take
 * up: the agent sends the same gesture once more, and its answer says so. On the sample
 * application, told to let the first drag out of each of its sources come to nothing, as a busy
 * application does now and then: it has nothing to hand over when the drag begins, and Swing then
 * starts no drag and drop and tells nobody.
 *
 * <p>The caller that says so made the drag before, and kept what carried it. And a drag that is no
 * drag and drop, which a component follows with its own listeners: sent once, and answered as it
 * always was.
 */
@DrivesSampleApp(
    options = {
      "-Dsample.process.tab=on",
      "-Dsample.process.spare=on",
      "-Dsample.process.drags.lost=1"
    })
@Tag("display")
class ADragTakenUpAtTheSecondAttemptIT {

  private static final Map<String, Object> PARTS = Map.of("name", "parts");
  private static final Map<String, Object> SPARE = Map.of("name", "spare");
  private static final Map<String, Object> LINES = Map.of("name", "lines");

  @BeforeEach
  void showTheProcessTab(AgentClient agent) {
    assumeTrue(
        Boolean.getBoolean("swingagent.ownDisplay"),
        "real input needs a display of the tests' own");

    agent.ok(
        "perform", Map.of("action", "select", "query", Map.of("name", "tabs"), "item", "Process"));
    agent.ok("settle", Map.of("quiet_ms", 20));
  }

  // On the sample application, as a busy one does now and then: a lost drag out of a list is sent
  // once more, and dropped once.
  @Test
  void aDragOutOfAListThatSwingDragsFromIsSentOnceMoreAndDroppedOnce(
      SampleApp application, AgentClient agent) throws Exception {

    JsonNode dragged =
        agent.ok(
            "perform",
            Map.of(
                "action",
                "drag",
                "query",
                PARTS,
                "item",
                "Valve",
                "to",
                Map.of("query", LINES, "item", "Line 2"),
                "carriedBy",
                "drag_and_drop"));

    application.settle();

    // The first gesture came to nothing, the second was taken up, and the answer says both.
    JsonNode dropped = dragged.get("dropped");

    assertEquals(2, dropped.path("attempts").asInt(), dragged.toString());
    assertTrue(dropped.path("takenUp").asBoolean(), dragged.toString());
    assertTrue(dropped.path("accepted").asBoolean(), dragged.toString());

    // How the agent told that drag and drop stood ready: a list of Swing's that is set to drag.
    assertEquals("drag_enabled", dropped.path("readyBy").asText(), dragged.toString());

    // The list heard the drag that it did not take up: it is the application that let it go.
    assertEquals(1, dropped.path("dragsHeard").size(), dragged.toString());
    assertTrue(dropped.path("dragsHeard").get(0).asInt() >= 1, dragged.toString());

    assertEquals(List.of("Valve on Line 2"), dropsOf("Valve", application));

    // The next drag out of the same list is taken up at once, and says nothing of a second.
    JsonNode next =
        agent.ok(
            "perform",
            Map.of(
                "action",
                "drag",
                "query",
                PARTS,
                "item",
                "Tank",
                "to",
                Map.of("query", LINES, "item", "Line 1")));

    application.settle();

    assertFalse(next.get("dropped").has("attempts"), next.toString());
    assertFalse(next.get("dropped").has("dragsHeard"), next.toString());
    assertTrue(next.get("dropped").path("takenUp").asBoolean(), next.toString());
    assertTrue(next.get("dropped").path("accepted").asBoolean(), next.toString());
    assertEquals("drag_enabled", next.get("dropped").path("readyBy").asText(), next.toString());

    assertEquals(List.of("Tank on Line 1"), dropsOf("Tank", application));
  }

  // The same for a drag an application's own listener begins.
  @Test
  void aDragThatAListenerOfTheApplicationsOwnBeginsIsSentOnceMoreToo(
      SampleApp application, AgentClient agent) throws Exception {

    // The spare part is no list and has no drag enabled: a transfer handler of the application's,
    // and a mouse listener of its own that exports it as a drag.
    JsonNode dragged =
        agent.ok(
            "perform",
            Map.of(
                "action",
                "drag",
                "query",
                SPARE,
                "to",
                Map.of("query", LINES, "item", "Line 3"),
                "carriedBy",
                "drag_and_drop"));

    application.settle();

    assertEquals("robot", dragged.get("method").asText(), dragged.toString());
    assertEquals(2, dragged.get("dropped").path("attempts").asInt(), dragged.toString());
    assertTrue(dragged.get("dropped").path("takenUp").asBoolean(), dragged.toString());
    assertTrue(dragged.get("dropped").path("accepted").asBoolean(), dragged.toString());
    assertEquals(
        "transfer_handler", dragged.get("dropped").path("readyBy").asText(), dragged.toString());

    assertEquals(List.of("Gasket on Line 3"), dropsOf("Gasket", application));
  }

  /** The drops of one part that the application's own file holds, as "part on line". */
  private static List<String> dropsOf(String part, SampleApp application) throws Exception {
    List<String> drops = new ArrayList<>();

    for (JsonNode gesture : application.state().path("gestures")) {
      if (gesture.path("kind").asText().equals("drop")
          && gesture.path("what").asText().equals(part)) {
        drops.add(part + " on " + gesture.path("where").asText());
      }
    }

    return drops;
  }
}
