package com.digitalpetri.swingagent.ui;

import static com.digitalpetri.swingagent.ui.Failures.assertFails;
import static com.digitalpetri.swingagent.ui.Stage.arguments;
import static com.digitalpetri.swingagent.ui.Stage.map;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.digitalpetri.swingagent.ui.ToolException.Code;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import javax.swing.JScrollPane;
import javax.swing.JTable;
import javax.swing.table.AbstractTableModel;
import javax.swing.table.TableColumn;
import javax.swing.table.TableModel;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * A table whose view shows a column its model does not have, as an application's table can that
 * makes its view apart from its model: one with no data yet shows a column for a model that has
 * none. A table keeps the columns its view shows, each at its position. Where the model raises when
 * asked for a column's header, the header is null; where it raises for a cell, the cell is in
 * error. Neither {@code read} nor {@code observe} answers {@code internal} for it, and a model that
 * answers for a column it does not count is read as it answers.
 */
class AColumnItsModelHasNotTest {

  private Stage stage;
  private SwingDriver driver;

  @BeforeEach
  void openStage() {
    stage = Stage.open();
    driver = stage.driver();
  }

  @AfterEach
  void closeStage() {
    stage.close();
  }

  // ---- A model that raises for a column it does not have

  // Counting by the model hid columns the view shows and moved every column after them.
  @Test
  void aColumnItsModelHasNotKeepsItsPlaceWithANullHeaderAndCellsInErrorAndNothingAfterItIsLost()
      throws ToolException {

    // The model's first column, one it does not have, then its second.
    show(new Raises("Point", "Value"), 0, 5, 1);

    Map<String, Object> read = read();

    assertEquals(Arrays.asList("Point", null, "Value"), read.get("columns"));

    List<?> row = (List<?>) ((List<?>) read.get("rows")).get(0);

    assertEquals("Point 0", row.get(0));
    assertTrue(
        String.valueOf(((Map<?, ?>) row.get(1)).get("error"))
            .startsWith("the table's model failed"),
        row.toString());
    assertEquals("Value 0", row.get(2));

    // observe reports the same view columns without failing.
    Map<?, ?> node = named("results", driver.observe(arguments()));
    assertNotNull(node, "the table is not in the tree");
    assertEquals(Arrays.asList("Point", null, "Value"), node.get("columns"));

    // The column after it is where it was, by its position and by its header.
    assertEquals("Value 0", cell(0, 2).get("value"));
    assertEquals("Value 0", cell(0, "Value").get("value"));

    // And the cell the model raises for is read as one in error, with no header.
    Map<String, Object> failed = cell(0, 1);

    assertNull(failed.get("columnName"));
    assertTrue(String.valueOf(failed.get("error")).startsWith("the table's model failed"));
  }

  // ---- A model that answers for a column it does not count

  // A model that answers for a column it does not count is read as it answers, as the view shows
  // it.
  @Test
  void aModelThatAnswersForAColumnItDoesNotCountIsReadAsItAnswers() throws ToolException {
    show(new AnswersAnyColumn(), 0, 5, 1);

    Map<String, Object> read = read();

    assertEquals(List.of("A", "F", "B"), read.get("columns"));
    assertEquals(
        List.of(List.of("r0c0", "r0c0", "r0c1"), List.of("r1c0", "r1c0", "r1c1")),
        read.get("rows"));

    Map<String, Object> byPosition = cell(0, 2);

    assertEquals("B", byPosition.get("columnName"));
    assertEquals("r0c1", byPosition.get("value"));
    assertEquals("r0c1", cell(0, "B").get("value"));
  }

  // Counting by the model let an item resolve where two cells show it.
  @Test
  void anItemThatTwoCellsShowIsAmbiguousThoughOneIsInAColumnTheModelDoesNotCount() {
    show(new AnswersAnyColumn(), 0, 5, 1);

    Map<?, ?> error =
        assertFails(
            Code.AMBIGUOUS,
            () -> driver.read(arguments("query", map("name", "results"), "item", "r1c0")));

    assertEquals(2, error.get("matchCount"));
  }

  // ---- How

  /**
   * Shows a table named {@code results} whose view is made apart from its model, as an application
   * may make one: a column for each model column given, in that order, each with a header of its
   * own, so that the view does not ask the model for one when the column is made.
   */
  private void show(TableModel model, int... modelColumns) {
    stage.window(
        "Results",
        content -> {
          JTable table = new JTable(model);
          table.setAutoCreateColumnsFromModel(false);

          while (table.getColumnCount() > 0) {
            table.removeColumn(table.getColumnModel().getColumn(0));
          }

          for (int inTheModel : modelColumns) {
            TableColumn column = new TableColumn(inTheModel);
            column.setHeaderValue("column " + inTheModel);
            table.addColumn(column);
          }

          table.setName("results");

          JScrollPane pane = new JScrollPane(table);
          pane.setPreferredSize(new Dimension(300, 80));

          content.setLayout(new FlowLayout());
          content.add(pane);
        });
  }

  private Map<String, Object> read() throws ToolException {
    return driver.read(arguments("query", map("name", "results")));
  }

  private Map<String, Object> cell(int row, Object column) throws ToolException {
    return driver.read(arguments("query", map("name", "results"), "row", row, "column", column));
  }

  /** The first node of a name in an observed tree, or null. */
  private static Map<?, ?> named(String name, Map<String, Object> observed) {
    Deque<Object> nodes = new ArrayDeque<>((List<?>) observed.get("windows"));

    while (!nodes.isEmpty()) {
      if (nodes.pop() instanceof Map<?, ?> node) {
        if (name.equals(node.get("name"))) {
          return node;
        }

        if (node.get("children") instanceof List<?> children) {
          children.forEach(nodes::push);
        }
      }
    }

    return null;
  }

  /**
   * A model that, like many, raises for a column it does not have: it holds its headers in a list,
   * and one row that names each; none at all while it has no headers.
   */
  private static final class Raises extends AbstractTableModel {

    private static final long serialVersionUID = 1L;

    private final List<String> headers;

    Raises(String... headers) {
      this.headers = List.of(headers);
    }

    @Override
    public int getRowCount() {
      return headers.isEmpty() ? 0 : 1;
    }

    @Override
    public int getColumnCount() {
      return headers.size();
    }

    @Override
    public String getColumnName(int column) {
      return headers.get(column);
    }

    @Override
    public Object getValueAt(int row, int column) {
      return headers.get(column) + " " + row;
    }
  }

  /**
   * A model that counts two columns and answers for any: a column it does not count shows what its
   * first does. Its headers are the spreadsheet's letters, A for the first.
   */
  private static final class AnswersAnyColumn extends AbstractTableModel {

    private static final long serialVersionUID = 1L;

    @Override
    public int getRowCount() {
      return 2;
    }

    @Override
    public int getColumnCount() {
      return 2;
    }

    @Override
    public Object getValueAt(int row, int column) {
      return "r" + row + "c" + (column < getColumnCount() ? column : 0);
    }
  }
}
