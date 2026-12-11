package com.digitalpetri.swingagent.ui;

import static com.digitalpetri.swingagent.ui.Failures.assertFails;
import static com.digitalpetri.swingagent.ui.Stage.arguments;
import static com.digitalpetri.swingagent.ui.Stage.map;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import com.digitalpetri.swingagent.ui.ToolException.Code;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.event.MouseAdapter;
import java.util.Map;
import javax.swing.DefaultListModel;
import javax.swing.JList;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTable;
import javax.swing.table.DefaultTableModel;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * A column that no header names is one by its position, and a position means a column only among as
 * many. So an action says how many columns its table had, and a caller that read that number holds
 * a later action to it.
 */
class ColumnCountTest {

  private Stage stage;
  private SwingDriver driver;

  private JTable readings;

  @BeforeEach
  void openStage() {
    stage = Stage.open();

    stage.window(
        "Readings",
        content -> {
          readings =
              new JTable(
                  new DefaultTableModel(
                      new Object[][] {{"Inlet", "21.5", "ok"}, {"Outlet", "48.0", "high"}},
                      new Object[] {"Point", "Value", "State"}));
          readings.setName("readings");

          JScrollPane pane = new JScrollPane(readings);
          pane.setPreferredSize(new Dimension(240, 80));

          DefaultListModel<String> names = new DefaultListModel<>();
          names.addElement("one");
          names.addElement("two");

          JList<String> list = new JList<>(names);
          list.setName("names");

          // Something to pick up, which follows a drag with a listener of its own.
          JPanel handle = new JPanel();
          handle.setName("handle");
          handle.setPreferredSize(new Dimension(40, 40));
          handle.addMouseListener(new MouseAdapter() {});

          content.setLayout(new FlowLayout());
          content.add(pane);
          content.add(list);
          content.add(handle);
        });

    driver = stage.driver();
  }

  @AfterEach
  void closeStage() {
    stage.close();
  }

  // A column with no header is one by position, which means a column only among as many: the action
  // is held to the count.
  @Test
  void anActionOnACellSaysHowManyColumnsTheTableHadAndIsHeldToTheNumberItsCallerRead()
      throws ToolException {
    Map<String, Object> table = map("name", "readings");

    // Among as many columns as the caller read: carried out, and the result says among how many.
    Map<String, Object> selected =
        driver.perform(
            arguments(
                "action",
                "select",
                "query",
                table,
                "row",
                1,
                "column",
                2,
                "itemCount",
                2,
                "columnCount",
                3));

    assertEquals(3, selected.get("columnCount"));
    assertEquals(2, selected.get("itemCount"));
    assertEquals(1, stage.get(() -> readings.getSelectedRow()));

    // Among another number the third column may be another column, and nothing is selected.
    Map<?, ?> another =
        assertFails(
            Code.AMBIGUOUS,
            () ->
                driver.perform(
                    arguments(
                        "action",
                        "select",
                        "query",
                        table,
                        "row",
                        0,
                        "column",
                        2,
                        "columnCount",
                        4)));

    assertEquals(3, another.get("columnCount"));
    assertEquals(4, another.get("expected"));
    assertEquals("item", another.get("part"));
    assertEquals("readings", ((Map<?, ?>) another.get("target")).get("name"));
    assertEquals(1, stage.get(() -> readings.getSelectedRow()), "a row was selected");

    // A count of none is a count: it is taken as an argument, and this table has three.
    Map<?, ?> none =
        assertFails(
            Code.AMBIGUOUS,
            () ->
                driver.perform(
                    arguments(
                        "action",
                        "select",
                        "query",
                        table,
                        "row",
                        0,
                        "column",
                        0,
                        "columnCount",
                        0)));

    assertEquals(3, none.get("columnCount"));
    assertEquals(0, none.get("expected"));
  }

  // The far end of a drag is a table of its own, held to its own column count.
  @Test
  void whereADragIsDroppedHasACountOfColumnsOfItsOwn() throws ToolException {
    Map<String, Object> handle = map("name", "handle");

    Map<String, Object> dragged =
        driver.perform(
            arguments(
                "action",
                "drag",
                "query",
                handle,
                "to",
                map("query", map("name", "readings"), "row", 0, "column", 1, "columnCount", 3),
                "method",
                "events"));

    Map<?, ?> dropped = (Map<?, ?>) dragged.get("dropped");

    assertEquals(3, dropped.get("columnCount"));
    assertEquals(2, dropped.get("itemCount"));

    Map<?, ?> farEnd =
        assertFails(
            Code.AMBIGUOUS,
            () ->
                driver.perform(
                    arguments(
                        "action",
                        "drag",
                        "query",
                        handle,
                        "to",
                        map(
                            "query",
                            map("name", "readings"),
                            "row",
                            0,
                            "column",
                            1,
                            "columnCount",
                            2),
                        "method",
                        "events")));

    assertEquals(3, farEnd.get("columnCount"));
    assertEquals(2, farEnd.get("expected"));
    assertEquals("to.item", farEnd.get("part"));

    // Dropped on a list, the result says its items and no columns: a list has none.
    Map<String, Object> onAList =
        driver.perform(
            arguments(
                "action",
                "drag",
                "query",
                handle,
                "to",
                map("query", map("name", "names"), "index", 0),
                "method",
                "events"));

    assertFalse(((Map<?, ?>) onAList.get("dropped")).containsKey("columnCount"));
  }
}
