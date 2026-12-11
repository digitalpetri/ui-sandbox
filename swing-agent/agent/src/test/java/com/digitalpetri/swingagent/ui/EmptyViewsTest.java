package com.digitalpetri.swingagent.ui;

import static com.digitalpetri.swingagent.ui.Failures.assertFails;
import static com.digitalpetri.swingagent.ui.Stage.arguments;
import static com.digitalpetri.swingagent.ui.Stage.map;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.Container;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.util.List;
import java.util.Map;
import javax.swing.DefaultListModel;
import javax.swing.JList;
import javax.swing.JScrollPane;
import javax.swing.JTable;
import javax.swing.JTree;
import javax.swing.table.DefaultTableModel;
import javax.swing.tree.DefaultTreeModel;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * A tree, a table and a list with nothing in them. Each has no height, and the snapshot keeps only
 * what has a size: without them an empty table vanished, and a caller could not tell an empty table
 * from a missing one.
 */
class EmptyViewsTest {

  private Stage stage;
  private SwingDriver driver;

  private DefaultTableModel rows;
  private DefaultListModel<String> messages;
  private JScrollPane tablePane;

  @BeforeEach
  void openStage() {
    stage = Stage.open();

    stage.window(
        "Sample",
        content -> {
          rows = new DefaultTableModel(new Object[][] {}, new Object[] {"Name", "Value"});

          JTable table = new JTable(rows);
          table.setName("results");

          messages = new DefaultListModel<>();

          JList<String> list = new JList<>(messages);
          list.setName("messages");

          JTree tree = new JTree(new DefaultTreeModel(null));
          tree.setName("plant");

          tablePane = new JScrollPane(table);
          tablePane.setPreferredSize(new Dimension(160, 80));

          JScrollPane listPane = new JScrollPane(list);
          listPane.setPreferredSize(new Dimension(120, 60));

          JScrollPane treePane = new JScrollPane(tree);
          treePane.setPreferredSize(new Dimension(120, 60));

          content.setLayout(new FlowLayout());
          content.add(tablePane);
          content.add(listPane);
          content.add(treePane);
        });

    driver = stage.driver();
  }

  @AfterEach
  void closeStage() {
    stage.close();
  }

  // An empty table has no height, so the snapshot dropped it and a caller could not tell it from a
  // missing one.
  @Test
  void anEmptyTreeTableOrListIsThereWithTheBoundsOfTheViewportItIsIn() throws ToolException {
    for (String name : List.of("results", "messages", "plant")) {
      Map<String, Object> located = driver.locate(arguments("query", map("name", name)));

      // There, and so told apart from one that is missing.
      assertEquals(1, located.get("matchCount"), name + " is gone from the snapshot");

      List<?> bounds =
          (List<?>) ((Map<?, ?>) ((List<?>) located.get("matches")).get(0)).get("bounds");

      // Where its rows would be: as wide and as high as its viewport, which is most of its scroll
      // pane.
      assertTrue((int) bounds.get(2) > 50 && (int) bounds.get(3) > 20, name + " is at " + bounds);
    }

    assertEquals(0, driver.locate(arguments("query", map("name", "nowhere"))).get("matchCount"));

    // Read as empty, which is an answer.
    assertEquals(0, driver.read(arguments("query", map("name", "results"))).get("rowCount"));
    assertEquals(0, driver.read(arguments("query", map("name", "messages"))).get("itemCount"));

    // Nothing of it shows, and a read says so by saying nothing of what shows.
    assertFalse(
        ((Map<?, ?>) driver.read(arguments("query", map("name", "results"))).get("target"))
            .containsKey("showing"));
  }

  // The viewport's bounds stand in only while the view is empty.
  @Test
  void onceItHasARowItHasItsOwnBoundsAgain() throws ToolException {
    Object viewport = bounds("results");

    stage.run(() -> {
      rows.addRow(new Object[] {"Temperature", "21.5"});

      // A window lays its table out again by itself. A stage is told to.
      Container top = tablePane;

      while (top.getParent() != null) {
        top = top.getParent();
      }

      top.validate();
    });

    stage.drain();

    List<?> own = bounds("results");

    // One row high now, and no longer the whole viewport.
    assertTrue(
        (int) own.get(3) < (int) ((List<?>) viewport).get(3), own + " and before " + viewport);
    assertEquals(1, driver.read(arguments("query", map("name", "results"))).get("rowCount"));
  }

  // A count began at one, so a drop on an empty list could not be held to its being empty.
  @Test
  void aDropOnAListWithNoItemsIsHeldToACountOfNoneAndSaysThatItHadNone() throws ToolException {
    // From the empty tree onto the empty list: each fills its viewport, so each has a place to
    // press.
    Arguments drop =
        arguments(
            "action",
            "drag",
            "query",
            map("name", "plant"),
            "to",
            map("query", map("name", "messages"), "itemCount", 0),
            "method",
            "events");

    // None is a count. What was dropped says among how many, with no item named: there was none to
    // name.
    Map<String, Object> dragged = driver.perform(drop);

    assertEquals(0, ((Map<?, ?>) dragged.get("dropped")).get("itemCount"));

    stage.run(() -> messages.addElement("Started"));
    stage.drain();

    // With an item there, the list is not the empty one the caller counted, and nothing is dragged.
    Map<?, ?> refused = assertFails(ToolException.Code.AMBIGUOUS, () -> driver.perform(drop));

    assertEquals(1, refused.get("itemCount"));
    assertEquals(0, refused.get("expected"));
    assertEquals("to.item", refused.get("part"));
  }

  private List<?> bounds(String name) throws ToolException {
    Map<String, Object> located = driver.locate(arguments("query", map("name", name)));

    return (List<?>) ((Map<?, ?>) ((List<?>) located.get("matches")).get(0)).get("bounds");
  }
}
