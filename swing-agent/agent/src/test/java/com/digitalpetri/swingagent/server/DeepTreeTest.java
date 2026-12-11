package com.digitalpetri.swingagent.server;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.digitalpetri.swingagent.ui.Bounds;
import com.digitalpetri.swingagent.ui.Stage;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.awt.BorderLayout;
import java.awt.Container;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import javax.swing.JButton;
import javax.swing.JPanel;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * A tree of components is as deep as an application made it, and the agent reports it however deep
 * that is.
 *
 * <p>These go through the tools, as a call does, so that the answer is written as JSON and read
 * back by a reader the agent did not write: an application of forty panels, one inside the next,
 * once got no answer from {@code observe} at all.
 */
class DeepTreeTest {

  /** A reader in common use, with the limits it comes with. */
  private static final ObjectMapper JSON = new ObjectMapper();

  private Stage stage;
  private SwingTools tools;

  private final AtomicInteger clicks = new AtomicInteger();

  @BeforeEach
  void openStage() {
    stage = Stage.open();
    tools = new SwingTools(stage.driver());
  }

  @AfterEach
  void closeStage() {
    stage.close();
  }

  // A window of forty nested panels got no answer from observe: the writer refused what the agent
  // itself had built.
  @Test
  void aTreeDeeperThanARequestMayBeIsReportedWhole() throws Exception {
    nest(40);

    for (Map<String, Object> arguments :
        List.of(Map.<String, Object>of(), Map.<String, Object>of("window", "probe"))) {
      JsonNode observed = call("observe", arguments);

      List<JsonNode> path = pathDown(observed);

      // The window, the forty panels and the button in the last of them.
      assertEquals(42, observed.get("nodeCount").asInt());
      assertEquals(42, path.size());
      assertNull(observed.get("truncated"));

      assertEquals("nest-40", path.get(40).get("name").asText());
      assertEquals("button", path.get(41).get("role").asText());
      assertEquals("Deep", path.get(41).get("text").asText());
    }

    // And everything else works on what is at the bottom, as it did before.
    Map<String, Object> button = Map.of("role", "button", "text", "Deep");

    assertEquals(1, call("locate", Map.of("query", button)).get("matchCount").asInt());
    assertEquals(41, call("describe", Map.of("query", button)).get("ancestors").size());

    call("perform", Map.of("action", "click", "query", button));

    assertEquals(1, clicks.get());
  }

  // A tree as deep as an application made it is reported to a stated depth, and says where it
  // stopped.
  @Test
  void aTreeHundredsOfNodesDeepIsReportedToAStatedDepthAndSaysWhereItStops() throws Exception {
    nest(300);

    JsonNode observed = call("observe", Map.of());

    List<JsonNode> path = pathDown(observed);

    assertEquals(Bounds.TREE_MAX_DEPTH, path.size());
    assertEquals(Bounds.TREE_MAX_DEPTH, observed.get("nodeCount").asInt());

    // The answer says that it is not the whole of it, and the node where it stops says that it
    // holds more.
    JsonNode last = path.get(path.size() - 1);

    assertTrue(observed.get("truncated").asBoolean());
    assertTrue(last.get("truncated").asBoolean());
    assertNull(last.get("children"));
    assertEquals("nest-" + (Bounds.TREE_MAX_DEPTH - 1), last.get("name").asText());

    for (JsonNode above : path.subList(0, path.size() - 1)) {
      assertNull(above.get("truncated"), above.path("name").asText());
    }

    // From that node on, the rest is reported, down to the button.
    JsonNode rest = call("observe", Map.of("root", last.get("name").asText()));

    List<JsonNode> below = pathDown(rest);

    assertNull(rest.get("truncated"));
    assertEquals(last.get("ref"), below.get(0).get("ref"));
    assertEquals(300 - Bounds.TREE_MAX_DEPTH + 3, below.size());
    assertEquals("Deep", below.get(below.size() - 1).get("text").asText());
  }

  // The boundary of that depth: exactly as deep is whole.
  @Test
  void aTreeExactlyAsDeepAsIsReportedIsNotCut() throws Exception {
    // The window, the panels and the button: as many nodes deep as a tree is reported, and no
    // deeper.
    nest(Bounds.TREE_MAX_DEPTH - 2);

    JsonNode observed = call("observe", Map.of());

    assertEquals(Bounds.TREE_MAX_DEPTH, pathDown(observed).size());
    assertNull(observed.get("truncated"));
  }

  /**
   * Puts a window on stage with so many named panels in it, one inside the next, and a button in
   * the last.
   */
  private void nest(int panels) {
    stage.window(
        "probe",
        content -> {
          Container innermost = content;

          for (int i = 1; i <= panels; i++) {
            JPanel panel = new JPanel(new BorderLayout());
            panel.setName("nest-" + i);

            innermost.add(panel);
            innermost = panel;
          }

          JButton button = new JButton("Deep");
          button.addActionListener(event -> clicks.incrementAndGet());

          innermost.add(button);
        });
  }

  /**
   * Calls a tool the way a request does, and reads its answer with a reader the agent did not
   * write.
   */
  private JsonNode call(String tool, Map<String, Object> arguments) throws Exception {
    SwingTools.Outcome outcome = tools.call(tools.named(tool), arguments);

    assertFalse(outcome.isError(), outcome.text());

    return JSON.readTree(outcome.text());
  }

  /** The nodes from the one window down, each the only child of the one before. */
  private static List<JsonNode> pathDown(JsonNode observed) {
    List<JsonNode> path = new ArrayList<>();

    assertEquals(1, observed.get("windows").size());

    for (JsonNode node = observed.get("windows").get(0); node != null; node = onlyChild(node)) {
      path.add(node);
    }

    return path;
  }

  private static JsonNode onlyChild(JsonNode node) {
    JsonNode children = node.get("children");

    if (children == null) {
      return null;
    }

    assertEquals(1, children.size(), node.path("name").asText());

    return children.get(0);
  }
}
