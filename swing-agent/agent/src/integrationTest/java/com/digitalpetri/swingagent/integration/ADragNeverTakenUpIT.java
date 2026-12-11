package com.digitalpetri.swingagent.integration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import com.digitalpetri.swingagent.testing.AgentClient;
import com.fasterxml.jackson.databind.JsonNode;
import java.util.LinkedHashMap;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * A real drag that drag and drop does not take up, on the sample application, told to let the first
 * two drags out of each of its sources come to nothing.
 *
 * <p>One that was drag and drop before, as its caller says: the agent sends it twice, and then says
 * that it was taken up at neither attempt, as a failure of its own. It sends it no third time. One
 * of a caller's own: the agent sends it once, however often it comes to nothing, and says each time
 * what it heard. Whether to drag again is that caller's to say.
 */
@DrivesSampleApp(
    options = {
      "-Dsample.process.tab=on",
      "-Dsample.process.spare=on",
      "-Dsample.process.drags.lost=2"
    })
@Tag("display")
class ADragNeverTakenUpIT {

  private static final Map<String, Object> PARTS = Map.of("name", "parts");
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

  // On the sample application: a drag lost twice is sent no third time, and fails saying what was
  // heard.
  @Test
  void aDragThatWasDragAndDropBeforeAndIsTakenUpAtNeitherAttemptIsAFailureThatSaysWhatWasHeard(
      SampleApp application, AgentClient agent) throws Exception {

    Map<String, Object> drag =
        Map.of(
            "action",
            "drag",
            "query",
            PARTS,
            "item",
            "Pump",
            "to",
            Map.of("query", LINES, "item", "Line 2"));

    Map<String, Object> madeBefore = new LinkedHashMap<>(drag);

    madeBefore.put("carriedBy", "drag_and_drop");

    JsonNode refused = agent.error("perform", madeBefore);

    assertEquals("drag_not_taken_up", refused.get("code").asText(), refused.toString());
    assertEquals(2, refused.path("attempts").asInt(), refused.toString());
    assertFalse(refused.has("why"), refused.toString());
    assertEquals("drag_enabled", refused.path("readyBy").asText(), refused.toString());

    // Both times the list heard the drag, and let it go.
    assertEquals(2, refused.path("dragsHeard").size(), refused.toString());
    assertTrue(refused.path("dragsHeard").get(0).asInt() >= 1, refused.toString());
    assertTrue(refused.path("dragsHeard").get(1).asInt() >= 1, refused.toString());

    // It says what was heard, and not what became of the application: that is not the agent's to
    // know of a component in general, though this one did nothing.
    assertFalse(
        refused.path("message").asText().contains("othing was dropped"), refused.toString());

    // It says what it was aimed at, as any failure after the target was found does.
    assertEquals("parts", refused.path("target").path("name").asText(), refused.toString());

    application.settle();

    assertEquals(0, application.state().path("gestures").size(), "nothing was dropped");

    // No button is left held and no drag under way: the same drag, asked for again, is made.
    JsonNode made = agent.ok("perform", drag);

    application.settle();

    assertTrue(made.get("dropped").path("accepted").asBoolean(), made.toString());
    assertFalse(made.get("dropped").has("attempts"), made.toString());

    JsonNode gestures = application.state().path("gestures");

    assertEquals(1, gestures.size(), gestures.toString());
    assertEquals("Pump", gestures.get(0).path("what").asText());
    assertEquals("Line 2", gestures.get(0).path("where").asText());
  }
}
