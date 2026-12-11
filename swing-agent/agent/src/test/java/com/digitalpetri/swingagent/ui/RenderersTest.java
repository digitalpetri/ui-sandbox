package com.digitalpetri.swingagent.ui;

import static com.digitalpetri.swingagent.ui.Failures.assertFails;
import static com.digitalpetri.swingagent.ui.Results.flatten;
import static com.digitalpetri.swingagent.ui.Results.named;
import static com.digitalpetri.swingagent.ui.Results.object;
import static com.digitalpetri.swingagent.ui.Results.objects;
import static com.digitalpetri.swingagent.ui.Stage.arguments;
import static com.digitalpetri.swingagent.ui.Stage.map;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.digitalpetri.swingagent.ui.ToolException.Code;
import java.awt.Component;
import java.awt.FlowLayout;
import java.util.List;
import java.util.Map;
import javax.swing.DefaultListCellRenderer;
import javax.swing.JComboBox;
import javax.swing.JList;
import javax.swing.JScrollPane;
import javax.swing.JTable;
import javax.swing.JTree;
import javax.swing.table.DefaultTableCellRenderer;
import javax.swing.table.DefaultTableModel;
import javax.swing.tree.DefaultMutableTreeNode;
import javax.swing.tree.DefaultTreeCellRenderer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * A renderer that can't be asked what it shows, because it throws, leaves an error and no text. The
 * model's own text is never used in its place: a renderer may be there to hide exactly that.
 */
class RenderersTest {

  /** What each model holds and its renderer refuses to draw. None of them may turn up anywhere. */
  private static final List<String> HIDDEN =
      List.of("hidden-in-list", "hidden-in-tree", "hidden-in-table", "hidden-in-combo");

  private Stage stage;
  private SwingDriver driver;

  /**
   * Whether the renderers refuse yet. They draw everything while the window is laid out, as a
   * renderer does that fails only when it is asked away from painting, which is how the agent asks.
   */
  private volatile boolean refusing;

  /**
   * Whether a renderer that refuses throws an {@link Error}, as one does whose assertion fails or
   * that needs a class which is missing. It is the renderer's fault all the same.
   */
  private volatile boolean withAnError;

  @BeforeEach
  void openStage() {
    stage = Stage.open();
    driver = stage.driver();

    stage.window(
        "Renderers",
        content -> {
          JList<String> list = new JList<>(new String[] {"plain", "hidden-in-list"});
          list.setName("list");
          list.setCellRenderer(
              new DefaultListCellRenderer() {
                @Override
                public Component getListCellRendererComponent(
                    JList<?> owner, Object value, int index, boolean selected, boolean focused) {
                  refuse(value);

                  return super.getListCellRendererComponent(owner, value, index, selected, focused);
                }
              });

          DefaultMutableTreeNode root = new DefaultMutableTreeNode("root");
          root.add(new DefaultMutableTreeNode("plain"));
          root.add(new DefaultMutableTreeNode("hidden-in-tree"));

          JTree tree = new JTree(root);
          tree.setName("tree");
          tree.setCellRenderer(
              new DefaultTreeCellRenderer() {
                @Override
                public Component getTreeCellRendererComponent(
                    JTree owner,
                    Object value,
                    boolean selected,
                    boolean expanded,
                    boolean leaf,
                    int row,
                    boolean focused) {
                  refuse(value);

                  return super.getTreeCellRendererComponent(
                      owner, value, selected, expanded, leaf, row, focused);
                }
              });

          JTable table =
              new JTable(
                  new DefaultTableModel(
                      new Object[][] {{"first", "plain"}, {"second", "hidden-in-table"}},
                      new Object[] {"Key", "Value"}));
          table.setName("table");
          table
              .getColumnModel()
              .getColumn(1)
              .setCellRenderer(
                  new DefaultTableCellRenderer() {
                    @Override
                    public Component getTableCellRendererComponent(
                        JTable owner,
                        Object value,
                        boolean selected,
                        boolean focused,
                        int row,
                        int column) {
                      refuse(value);

                      return super.getTableCellRendererComponent(
                          owner, value, selected, focused, row, column);
                    }
                  });

          JComboBox<String> combo = new JComboBox<>(new String[] {"plain", "hidden-in-combo"});
          combo.setName("combo");
          combo.setSelectedIndex(1);
          combo.setRenderer(
              new DefaultListCellRenderer() {
                @Override
                public Component getListCellRendererComponent(
                    JList<?> owner, Object value, int index, boolean selected, boolean focused) {
                  refuse(value);

                  return super.getListCellRendererComponent(owner, value, index, selected, focused);
                }
              });

          content.setLayout(new FlowLayout());
          content.add(new JScrollPane(list));
          content.add(new JScrollPane(tree));
          content.add(new JScrollPane(table));
          content.add(combo);
        });

    refusing = true;
  }

  @AfterEach
  void closeStage() {
    stage.close();
  }

  // A renderer that threw was answered with its model's text, which the renderer may exist to hide.
  @Test
  void whatARendererRefusedToDrawIsReportedAsAnErrorWhereItsTextWouldBe() throws ToolException {
    Map<String, Object> observed = driver.observe(arguments());
    List<Map<String, Object>> nodes = flatten(observed.get("windows"));

    assertNothingHidden(observed);

    // A list: the item's place holds the error.
    List<?> items = (List<?>) named(nodes, "list").get("items");

    assertEquals("plain", items.get(0));
    assertFailed(object(items.get(1)).get("error"));

    // A tree: the row has an error and no text.
    Map<String, Object> hiddenRow = objects(named(nodes, "tree").get("rows")).get(2);

    assertNull(hiddenRow.get("text"));
    assertFailed(hiddenRow.get("error"));
    assertEquals("plain", objects(named(nodes, "tree").get("rows")).get(1).get("text"));

    // A table: the cell's place holds the error.
    List<?> rows = (List<?>) named(nodes, "table").get("rows");

    assertEquals(List.of("first", "plain"), rows.get(0));
    assertEquals("second", ((List<?>) rows.get(1)).get(0));
    assertFailed(object(((List<?>) rows.get(1)).get(1)).get("error"));

    // A combo box that shows the refused item: the node has an error and no text.
    Map<String, Object> combo = named(nodes, "combo");

    assertNull(combo.get("text"));
    assertTrue(
        String.valueOf(combo.get("error")).contains("it will not be drawn"), combo.toString());
  }

  // read fell back to the model's text where a list's or a tree's renderer threw.
  @Test
  void readingItSaysTheSameAndNeverFallsBackToTheModel() throws ToolException {
    Map<String, Object> list = driver.read(arguments("query", map("name", "list")));
    Map<String, Object> tree =
        driver.read(arguments("query", map("name", "tree"), "path", List.of("root")));
    Map<String, Object> table = driver.read(arguments("query", map("name", "table")));
    Map<String, Object> cell =
        driver.read(arguments("query", map("name", "table"), "row", 1, "column", "Value"));
    Map<String, Object> combo = driver.read(arguments("query", map("name", "combo")));
    Map<String, Object> item = driver.read(arguments("query", map("name", "list"), "index", 1));

    for (Map<String, Object> read : List.of(list, tree, table, cell, combo, item)) {
      assertNothingHidden(read);
    }

    // One cell, and one item: an error beside the place the text would be, and nothing in that
    // place.
    assertNull(cell.get("value"));
    assertFailed(cell.get("error"));

    assertNull(item.get("text"));
    assertFailed(item.get("error"));

    assertFailed(object(((List<?>) combo.get("items")).get(1)).get("error"));
  }

  // A search by the model's text would find, and so give away, what the renderer refused to draw.
  @Test
  void nothingIsFoundByTheTextARendererRefusedToDraw() throws ToolException {
    // Found by the model's text, an item would give that text away by being found.
    assertFails(
        Code.NOT_FOUND,
        () -> driver.read(arguments("query", map("name", "list"), "item", "hidden-in-list")));
    assertFails(
        Code.NOT_FOUND,
        () ->
            driver.read(
                arguments(
                    "query", map("name", "tree"), "path", List.of("root", "hidden-in-tree"))));
    assertFails(
        Code.NOT_FOUND,
        () -> driver.read(arguments("query", map("name", "table"), "item", "hidden-in-table")));
    assertFails(
        Code.NOT_FOUND,
        () ->
            driver.read(
                arguments(
                    "query",
                    map("name", "table"),
                    "row",
                    map("column", "Value", "text", "hidden-in-table"))));
    assertFails(
        Code.NOT_FOUND,
        () ->
            driver.perform(
                arguments(
                    "action", "select", "query", map("name", "combo"), "item", "hidden-in-combo")));

    for (String hidden : HIDDEN) {
      assertEquals(
          0,
          driver
              .locate(arguments("query", map("text", hidden.substring(0, 9), "match", "contains")))
              .get("matchCount"),
          hidden);
    }

    // What is not hidden is found as ever, and the answer about its neighbour gives nothing away.
    Map<String, Object> selected =
        driver.perform(
            arguments(
                "action",
                "select",
                "query",
                map("name", "table"),
                "row",
                map("text", "second"),
                "column",
                1));

    assertNothingHidden(selected);
    assertFailed(object(selected.get("item")).get("error"));
    assertNull(object(selected.get("item")).get("text"));
  }

  // Only an exception was caught: an Error from a renderer, such as a failed assertion, made every
  // tool answer internal.
  @Test
  void aRendererThatThrowsAnErrorIsTreatedAsOneThatThrowsAnException() throws ToolException {
    withAnError = true;

    whatARendererRefusedToDrawIsReportedAsAnErrorWhereItsTextWouldBe();
    readingItSaysTheSameAndNeverFallsBackToTheModel();
    nothingIsFoundByTheTextARendererRefusedToDraw();
  }

  /** What every renderer here does with the values it is there to hide. */
  private void refuse(Object value) {
    if (refusing && String.valueOf(value).startsWith("hidden-")) {
      if (withAnError) {
        throw new AssertionError("it will not be drawn");
      }

      throw new IllegalStateException("it will not be drawn");
    }
  }

  private void assertFailed(Object error) {
    String thrown = withAnError ? "java.lang.AssertionError" : "java.lang.IllegalStateException";

    assertEquals("the renderer failed: " + thrown + ": it will not be drawn", error);
  }

  private static void assertNothingHidden(Map<String, Object> answer) {
    for (String hidden : HIDDEN) {
      assertFalse(
          answer.toString().contains(hidden), "the answer gives away " + hidden + ": " + answer);
    }
  }
}
