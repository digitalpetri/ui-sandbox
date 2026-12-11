package com.digitalpetri.swingagent.integration;

import static com.digitalpetri.swingagent.testing.Nodes.captioned;
import static com.digitalpetri.swingagent.testing.Nodes.flatten;
import static com.digitalpetri.swingagent.testing.Nodes.ints;
import static com.digitalpetri.swingagent.testing.Nodes.named;
import static com.digitalpetri.swingagent.testing.Nodes.strings;
import static com.digitalpetri.swingagent.testing.Nodes.texts;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.abort;

import com.digitalpetri.swingagent.testing.AgentClient;
import com.fasterxml.jackson.databind.JsonNode;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;

/**
 * Drives the sample application end to end, the way a caller would in one sitting.
 *
 * <p>The tests run in order, like the steps of a session: the first finds the application as it
 * starts, and each builds on the state the one before it left behind. Where a step changes the
 * application's items, the data file is read too, so that the result is not taken on the UI's word
 * alone.
 */
@DrivesSampleApp
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
@Tag("display")
class SessionIT {

  private static final Map<String, Object> PLANT_TREE = Map.of("name", "plantTree");
  private static final Map<String, Object> ITEMS = Map.of("name", "itemsTable");
  private static final Map<String, Object> STATUS = Map.of("name", "status");
  private static final Map<String, Object> MENU_BAR = Map.of("role", "menubar");
  private static final Map<String, Object> QUICK_SETTLE = Map.of("quiet_ms", 20);

  // A step of the end-to-end session that drives the sample application through the agent as it
  // ships.
  @Test
  @Order(1)
  void observesAPrunedTreeWithoutGeneratedNames(AgentClient agent) {
    agent.ok("settle", QUICK_SETTLE);

    JsonNode tree = agent.ok("observe");
    List<JsonNode> nodes = flatten(tree.get("windows"));

    // The frame has the name its developer gave it. Its content pane is "null.contentPane" to AWT,
    // which is no name, and neither is anything else AWT or the look and feel made up.
    JsonNode frame = tree.get("windows").get(0);
    assertEquals("frame", frame.get("role").asText());
    assertEquals("Sample", frame.get("text").asText());
    assertEquals("mainWindow", frame.get("name").asText());

    for (JsonNode node : nodes) {
      String name = node.path("name").asText("");

      assertFalse(
          name.matches("frame\\d+") || name.startsWith("null."), "generated name leaked: " + name);
      assertTrue(
          node.has("ref") && node.has("role") && node.has("bounds"), "incomplete node: " + node);
    }

    // Layout-only containers are pruned; a panel survives only if something names it.
    for (JsonNode node : nodes) {
      if (node.get("role").asText().equals("panel")) {
        assertTrue(node.has("name") || node.has("accessibleName"), "anonymous panel kept: " + node);
      }
    }

    assertEquals(nodes.size(), tree.get("nodeCount").asInt());

    JsonNode plantTree = named(nodes, "plantTree");
    assertEquals("tree", plantTree.get("role").asText());
    assertEquals("Plant", plantTree.get("rows").get(0).get("text").asText());

    JsonNode table = named(nodes, "itemsTable");
    assertEquals("table", table.get("role").asText());
    assertEquals(List.of("Name", "Type", "Value"), strings(table.get("columns")));
    assertEquals(List.of("Temperature", "Analog", "21.5"), strings(table.get("rows").get(0)));

    // A titled border is an accessible name.
    assertEquals("Items", named(nodes, "Inventory").get("accessibleName").asText());

    // A self-painting component is reported as opaque rather than dropped.
    JsonNode swatch = named(nodes, "swatch");
    assertEquals("custom", swatch.get("role").asText());
    assertTrue(swatch.get("class").asText().endsWith("Swatch"));

    // A disabled button says so; an enabled one says nothing.
    assertFalse(captioned(nodes, "button", "Delete").get("enabled").asBoolean());
    assertNull(captioned(nodes, "button", "Refresh").get("enabled"));
  }

  // A step of the end-to-end session that drives the sample application through the agent as it
  // ships.
  @Test
  @Order(2)
  void waitsForATreeNodeThatLoadsLate(AgentClient agent) {
    // "Remote" has no children until a moment after it is first expanded.
    agent.ok(
        "perform",
        Map.of(
            "action",
            "select",
            "query",
            PLANT_TREE,
            "path",
            List.of("Plant", "Remote", "Sensor 1")));

    agent.ok("settle", QUICK_SETTLE);

    assertEquals("Selected: Plant / Remote / Sensor 1", agent.read(STATUS).get("value").asText());

    JsonNode remote =
        agent.ok("read", Map.of("query", PLANT_TREE, "path", List.of("Plant", "Remote")));
    assertEquals(List.of("Sensor 1"), strings(remote.get("children")));
  }

  // A step of the end-to-end session that drives the sample application through the agent as it
  // ships.
  @Test
  @Order(3)
  void createsAnItemThroughTheMenuAndTheForm(SampleApp application, AgentClient agent)
      throws IOException {
    // Open the menu, then click the item it reveals.
    agent.ok("perform", Map.of("action", "click", "query", Map.of("role", "menu", "text", "File")));
    agent.ok("settle", QUICK_SETTLE);

    JsonNode opened =
        agent.ok(
            "perform",
            Map.of("action", "click", "query", Map.of("role", "menuitem", "text", "New Item…")));

    // The click is still inside the modal dialog it opened, and says so instead of hanging.
    assertEquals("component", opened.get("method").asText());
    assertEquals("New Item", opened.get("blockedBy").get(0).get("text").asText());
    assertTrue(opened.get("blockedBy").get(0).get("modal").asBoolean());

    agent.ok("settle", QUICK_SETTLE);

    // One field is named by setLabelFor, the other only by the label beside it.
    List<JsonNode> fields =
        flatten(agent.ok("observe", Map.of("window", "New Item")).get("windows"));

    assertEquals("Name:", named(fields, "itemName").get("accessibleName").asText());
    assertTrue(fields.stream().anyMatch(node -> node.path("label").asText().equals("Value:")));

    JsonNode typed =
        agent.ok(
            "perform",
            Map.of(
                "action", "type",
                "query", Map.of("role", "textfield", "label", "Name:", "window", "New Item"),
                "text", "Speed"));

    assertEquals("JTextComponent.setText()", typed.get("via").asText());

    agent.ok(
        "perform",
        Map.of(
            "action",
            "type",
            "query",
            Map.of("role", "textfield", "label", "Value:"),
            "text",
            "42"));
    agent.ok(
        "perform",
        Map.of("action", "select", "query", Map.of("name", "itemType"), "item", "Digital"));
    agent.ok(
        "perform",
        Map.of("action", "click", "query", Map.of("role", "checkbox", "text", "Enabled")));

    assertEquals("Speed", agent.read(Map.of("name", "itemName")).get("value").asText());
    assertEquals("Digital", agent.read(Map.of("name", "itemType")).get("value").asText());
    assertFalse(agent.read(Map.of("role", "checkbox", "text", "Enabled")).get("value").asBoolean());

    JsonNode accepted =
        agent.ok(
            "perform",
            Map.of(
                "action",
                "click",
                "query",
                Map.of("role", "button", "text", "OK", "window", "New Item")));

    assertNull(accepted.get("blockedBy"));

    agent.ok("settle", QUICK_SETTLE);

    assertEquals(1, agent.ok("observe").get("windows").size(), "the form should be gone");
    assertEquals("Added Speed (disabled)", agent.read(STATUS).get("value").asText());

    JsonNode table = agent.read(ITEMS);
    assertEquals(3, table.get("rowCount").asInt());
    assertEquals(List.of("Speed", "Digital", "42"), strings(table.get("rows").get(2)));

    // What the application now holds, read from its data file and not from the table.
    JsonNode speed = application.item("Speed");

    assertEquals("Digital", speed.get("type").asText());
    assertEquals("42", speed.get("value").asText());
    assertFalse(speed.get("enabled").asBoolean());
    assertEquals(3, application.items().size());
  }

  // A step of the end-to-end session that drives the sample application through the agent as it
  // ships.
  @Test
  @Order(4)
  void aNestedModalDialogBlocksItsOwner(SampleApp application, AgentClient agent)
      throws IOException {
    // The menu item can also be fired by path, without opening the menu.
    JsonNode opened =
        agent.ok(
            "perform",
            Map.of("action", "select", "query", MENU_BAR, "path", List.of("File", "New Item…")));

    assertEquals("New Item", opened.get("blockedBy").get(0).get("text").asText());

    agent.ok("settle", QUICK_SETTLE);

    // OK with no name raises an error dialog on top of the form.
    Map<String, Object> formButton = Map.of("role", "button", "window", "New Item");

    JsonNode rejected =
        agent.ok("perform", Map.of("action", "click", "query", with(formButton, "text", "OK")));
    assertEquals(Set.of("New Item", "Error"), Set.copyOf(texts(rejected.get("blockedBy"), "text")));

    agent.ok("settle", QUICK_SETTLE);

    JsonNode blocked =
        agent.error(
            "perform", Map.of("action", "click", "query", with(formButton, "text", "Cancel")));
    assertEquals("blocked_by_modal", blocked.get("code").asText());

    JsonNode message =
        agent.ok("locate", Map.of("query", Map.of("role", "label", "window", "Error")));
    assertEquals("Name is required", message.get("matches").get(0).get("text").asText());

    agent.ok(
        "perform",
        Map.of(
            "action", "click", "query", Map.of("role", "button", "text", "OK", "window", "Error")));
    agent.ok("settle", QUICK_SETTLE);

    // Escape reaches the form's key binding as a synthesized event, with no real keyboard involved.
    JsonNode escaped =
        agent.ok(
            "perform",
            Map.of(
                "action",
                "press_key",
                "key",
                "ESCAPE",
                "query",
                Map.of("name", "itemName"),
                "method",
                "events"));

    assertEquals("events", escaped.get("method").asText());

    agent.ok("settle", QUICK_SETTLE);

    assertEquals(1, agent.ok("observe").get("windows").size(), "both dialogs should be gone");
    assertEquals(3, agent.read(ITEMS).get("rowCount").asInt(), "nothing should have been added");
    assertEquals(3, application.items().size(), "nor to what the application holds");
  }

  // A step of the end-to-end session that drives the sample application through the agent as it
  // ships.
  @Test
  @Order(5)
  void selectsATableCellAndActsOnTheSelection(SampleApp application, AgentClient agent)
      throws IOException {
    JsonNode selected =
        agent.ok("perform", Map.of("action", "select", "query", ITEMS, "item", "Temperature"));

    assertEquals("JTable.changeSelection()", selected.get("via").asText());
    assertEquals(0, selected.get("item").get("row").asInt());

    agent.ok("settle", QUICK_SETTLE);

    JsonNode cell = agent.ok("read", Map.of("query", ITEMS, "row", 0, "column", "Value"));
    assertEquals("21.5", cell.get("value").asText());
    assertEquals(List.of(0), ints(agent.read(ITEMS).get("selectedRows")));

    // Selecting a row enabled Delete, which refused a click earlier.
    agent.ok(
        "perform", Map.of("action", "click", "query", Map.of("role", "button", "text", "Delete")));
    agent.ok("settle", QUICK_SETTLE);

    assertEquals("Deleted Temperature", agent.read(STATUS).get("value").asText());
    assertEquals(2, agent.read(ITEMS).get("rowCount").asInt());
    assertEquals(List.of("Running", "Speed"), application.items().findValuesAsText("name"));
  }

  // A step of the end-to-end session that drives the sample application through the agent as it
  // ships.
  @Test
  @Order(6)
  void selectsATabAndAListItem(AgentClient agent) {
    Map<String, Object> tabs = Map.of("name", "tabs");
    Map<String, Object> log = Map.of("name", "log");

    agent.ok("perform", Map.of("action", "select", "query", tabs, "item", "Log"));
    agent.ok("settle", QUICK_SETTLE);

    List<String> entries = strings(agent.read(log).get("items"));

    assertTrue(entries.contains("Added Speed (disabled)"), entries.toString());

    agent.ok("perform", Map.of("action", "select", "query", log, "item", "Added Speed (disabled)"));

    assertEquals(
        List.of(entries.indexOf("Added Speed (disabled)")),
        ints(agent.read(log).get("selectedIndices")));

    // A caption-less button answers to its tooltip.
    agent.ok(
        "perform",
        Map.of("action", "click", "query", Map.of("role", "button", "label", "Clear Log")));
    agent.ok("settle", QUICK_SETTLE);

    assertEquals(0, agent.read(log).get("itemCount").asInt());

    agent.ok("perform", Map.of("action", "select", "query", tabs, "index", 0));
    agent.ok("settle", QUICK_SETTLE);

    assertEquals("Items", agent.read(tabs).get("value").asText());
  }

  // A step of the end-to-end session that drives the sample application through the agent as it
  // ships.
  @Test
  @Order(7)
  void clicksACustomComponentWithSynthesizedEvents(AgentClient agent) {
    Map<String, Object> swatch = Map.of("name", "swatch");

    agent.ok("perform", Map.of("action", "click", "query", swatch, "method", "events"));
    agent.ok("settle", QUICK_SETTLE);

    assertEquals("Swatch clicked 1", agent.read(STATUS).get("value").asText());

    // A component the agent can't see into can be clicked at a chosen point, taken from a
    // screenshot.
    agent.ok(
        "perform",
        Map.of("action", "click", "query", swatch, "at", List.of(5, 5), "method", "events"));
    agent.ok("settle", QUICK_SETTLE);

    assertEquals("Swatch clicked 2", agent.read(STATUS).get("value").asText());

    assertEquals(
        "invalid_argument",
        agent.errorCode(
            "perform",
            Map.of("action", "click", "query", swatch, "at", List.of(500, 5), "method", "events")));
  }

  // A step of the end-to-end session that drives the sample application through the agent as it
  // ships.
  @Test
  @Order(8)
  void clicksACustomComponentWithRealInputOnADisplayOfItsOwnAndIsRefusedOnOneThatMayBeAPersons(
      AgentClient agent) {
    // Real input moves the pointer of whatever display the application is on, and a capture shows
    // all of it. On a developer's desktop both are the developer's. So the agent does neither
    // unless the application's launcher said that the display is the application's own, which this
    // run says only with -Pswingagent.ownDisplay=true.
    if (!Boolean.getBoolean("swingagent.ownDisplay")) {
      // First asked in a way that reads no screen and moves no pointer even if the answer were
      // wrong: a picture through Robot of something that is not there, which on a display of the
      // application's own is not_found. Nothing below is asked unless this is refused for whose
      // display it is.
      JsonNode asked =
          agent.error(
              "screenshot", Map.of("query", Map.of("name", "no-such-thing"), "method", "robot"));

      assertEquals("robot_unavailable", asked.get("code").asText(), asked.toString());
      assertEquals("SWING_AGENT_OWN_DISPLAY", asked.get("setting").asText());

      JsonNode refused =
          agent.error("perform", Map.of("action", "click", "query", Map.of("name", "swatch")));

      assertEquals("robot_unavailable", refused.get("code").asText(), refused.toString());
      assertEquals("SWING_AGENT_OWN_DISPLAY", refused.get("setting").asText());
      assertTrue(
          refused.get("message").asText().startsWith("this display may be a person's own"),
          refused.toString());

      // Asked for by name it is refused the same way, and so is a picture of the display.
      assertEquals(
          "robot_unavailable",
          agent.errorCode(
              "perform",
              Map.of("action", "click", "query", Map.of("name", "swatch"), "method", "robot")));
      assertEquals("robot_unavailable", agent.errorCode("screenshot", Map.of()));
      assertEquals(
          "robot_unavailable",
          agent.errorCode(
              "screenshot", Map.of("query", Map.of("name", "swatch"), "method", "robot")));

      // Nothing was clicked: the swatch still says what the test before this one left it saying.
      agent.ok("settle", QUICK_SETTLE);

      assertEquals("Swatch clicked 2", agent.read(STATUS).get("value").asText());

      return;
    }

    // No component call can click a self-painting component, so auto falls back to real input.
    AgentClient.Result result =
        agent.call("perform", Map.of("action", "click", "query", Map.of("name", "swatch")));
    JsonNode body = result.body();

    assertNotNull(body, result.text());

    if (result.isError()) {
      String code = body.get("error").get("code").asText();

      // Where real input can't reach the application, the agent must say so rather than pretend.
      // That is the case on a desktop where another application is in front.
      assertTrue(Set.of("input_not_delivered", "robot_unavailable").contains(code), result.text());

      abort(
          "java.awt.Robot input does not reach the application here: "
              + body.get("error").get("message").asText());
    }

    assertEquals("robot", body.get("method").asText());

    agent.ok("settle", QUICK_SETTLE);

    assertEquals("Swatch clicked 3", agent.read(STATUS).get("value").asText());
  }

  // A step of the end-to-end session that drives the sample application through the agent as it
  // ships.
  @Test
  @Order(9)
  void takesScreenshots(AgentClient agent) throws IOException {
    AgentClient.Result window = agent.call("screenshot", Map.of("query", Map.of("role", "frame")));

    assertFalse(window.isError(), window.text());
    assertNotNull(window.body());
    assertEquals("component", window.body().get("method").asText());

    BufferedImage image = ImageIO.read(new ByteArrayInputStream(window.image()));

    assertEquals(960, image.getWidth());
    assertEquals(640, image.getHeight());

    AgentClient.Result half = agent.call("screenshot", Map.of("query", ITEMS, "scale", 0.5));

    assertFalse(half.isError(), half.text());
    assertNotNull(half.body());

    BufferedImage halved = ImageIO.read(new ByteArrayInputStream(half.image()));

    assertEquals(half.body().get("width").asInt(), halved.getWidth());
    assertEquals(Math.round(half.body().get("bounds").get(2).asInt() * 0.5), halved.getWidth());
  }

  private static Map<String, Object> with(Map<String, Object> map, String key, Object value) {
    Map<String, Object> copy = new LinkedHashMap<>(map);
    copy.put(key, value);

    return copy;
  }
}
