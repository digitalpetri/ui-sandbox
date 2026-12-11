package com.digitalpetri.swingagent.integration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import com.digitalpetri.swingagent.testing.AgentClient;
import com.fasterxml.jackson.databind.JsonNode;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * Real input on a tree's node that the agent itself has to bring into view first: a node under a
 * collapsed one, in a tree whose scroll pane shows a row or two.
 *
 * <p>The agent expands the node's parent and scrolls the node into view in the turn that aims the
 * click, and looks again before it sends real input. A node that is still settling into its place
 * between those two looks is refused as a target that moved. This holds that the sample
 * application's tree gives no such refusal.
 */
@DrivesSampleApp
@Tag("display")
class TreeNodeUnderACollapsedOneIT {

  private static final Map<String, Object> PLANT_TREE = Map.of("name", "plantTree");
  private static final Map<String, Object> STATUS = Map.of("name", "status");

  private static final List<String> LINE = List.of("Plant", "Line 1");
  private static final List<String> MOTOR = List.of("Plant", "Line 1", "Motor A");

  /** Twenty were made when this was written, on each Java, and none was refused. */
  private static final int ATTEMPTS = 2;

  /**
   * The tree's rows while Line 1 is collapsed, as every node under the root is at first, and while
   * it is not.
   */
  private static final int COLLAPSED = 4;

  private static final int EXPANDED = 6;

  // A caller met this refused as a target that had moved; it did not happen here, and is held so it
  // stays so.
  @Test
  void aDoubleClickOnANodeUnderACollapsedOneIsSentOnceTheAgentHasRevealedIt(AgentClient agent) {
    assumeTrue(
        Boolean.getBoolean("swingagent.ownDisplay"),
        "real input needs a display of the tests' own");

    List<String> refused = new ArrayList<>();

    for (int attempt = 1; attempt <= ATTEMPTS; attempt++) {
      assertEquals(COLLAPSED, rows(agent), "Line 1 is collapsed before attempt " + attempt);

      AgentClient.Result clicked =
          agent.call(
              "perform", Map.of("action", "double_click", "query", PLANT_TREE, "path", MOTOR));

      agent.ok("settle", Map.of("quiet_ms", 20));

      if (clicked.isError()) {
        refused.add("attempt " + attempt + ": " + clicked.text());
      } else {
        assertEquals("robot", clicked.body().get("method").asText(), clicked.text());
        assertEquals(
            "Selected: Plant / Line 1 / Motor A", agent.read(STATUS).get("value").asText());
      }

      // A double click on an expanded node collapses it: the tree is as it was for the next
      // attempt.
      if (rows(agent) == EXPANDED) {
        agent.ok("perform", Map.of("action", "double_click", "query", PLANT_TREE, "path", LINE));
        agent.ok("settle", Map.of("quiet_ms", 20));
      }
    }

    assertEquals(List.of(), refused, refused.size() + " of " + ATTEMPTS + " were refused");
  }

  private static int rows(AgentClient agent) {
    JsonNode count = agent.read(PLANT_TREE).findValue("rowCount");

    if (count == null) {
      count = agent.ok("describe", Map.of("query", PLANT_TREE)).findValue("rowCount");
    }

    return count.asInt();
  }
}
