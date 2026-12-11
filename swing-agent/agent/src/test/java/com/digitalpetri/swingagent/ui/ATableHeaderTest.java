package com.digitalpetri.swingagent.ui;

import static com.digitalpetri.swingagent.ui.Failures.assertFails;
import static com.digitalpetri.swingagent.ui.Results.object;
import static com.digitalpetri.swingagent.ui.Stage.arguments;
import static com.digitalpetri.swingagent.ui.Stage.map;
import static org.junit.jupiter.api.Assertions.assertEquals;

import com.digitalpetri.swingagent.ui.ToolException.Code;
import java.awt.BorderLayout;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import javax.swing.JScrollPane;
import javax.swing.JTable;
import javax.swing.table.DefaultTableModel;
import javax.swing.table.TableRowSorter;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * A table's header in the snapshot: a component of its own, held under its table, whose columns are
 * its items, so that a caller can click one, as a person clicks Path to sort a report's results.
 */
class ATableHeaderTest {

  private Stage stage;
  private JTable results;

  @BeforeEach
  void openStage() {
    stage = Stage.open();

    stage.window(
        "Report",
        content -> {
          // Path is the second column, so that a click that missed it would sort by another.
          DefaultTableModel model = new DefaultTableModel(new Object[] {"Type", "Path"}, 0);

          model.addRow(new Object[] {"Summary", "Reports/Translation/Esperanto"});
          model.addRow(new Object[] {"Summary", "Reports/History/Daily"});
          model.addRow(new Object[] {"Summary", "Reports/queries/Status"});

          results = new JTable(model);
          results.setName("report-results-table");
          results.setRowSorter(new TableRowSorter<>(model));

          content.setLayout(new BorderLayout());
          content.add(new JScrollPane(results), BorderLayout.CENTER);
        });
  }

  @AfterEach
  void closeStage() {
    stage.close();
  }

  // The header is found within its table's name, though Swing holds it in the scroll pane and not
  // in the table: a caller finds it by the name the application gives the table.
  @Test
  void theHeaderIsFoundWithinItsTableAndListsItsColumns() throws ToolException {
    Map<String, Object> described =
        stage
            .driver()
            .describe(
                arguments("query", map("role", "tableheader", "within", "report-results-table")));

    List<?> ancestors = (List<?>) described.get("ancestors");
    Map<String, Object> table = object(ancestors.get(ancestors.size() - 1));

    assertEquals("report-results-table", table.get("name"));

    Map<String, Object> read =
        stage.driver().read(arguments("query", map("role", "tableheader"), "limit", 10));

    assertEquals(List.of("Type", "Path"), read.get("items"));
  }

  // A click on a column of the header sorts the table, as a person's does, and a second click
  // turns the order round. Select has no model to choose a column through, and is refused.
  @Test
  void aClickOnAColumnSortsTheTableAndSelectIsRefused() throws ToolException {
    clickPath();

    // The table's collator ignores case, as a report's order may.
    assertEquals(
        List.of("Reports/History/Daily", "Reports/queries/Status", "Reports/Translation/Esperanto"),
        paths());

    clickPath();

    assertEquals(
        List.of("Reports/Translation/Esperanto", "Reports/queries/Status", "Reports/History/Daily"),
        paths());

    assertFails(
        Code.UNSUPPORTED,
        () ->
            stage
                .driver()
                .perform(
                    arguments(
                        "action", "select", "query", map("role", "tableheader"), "item", "Path")));
  }

  private void clickPath() throws ToolException {
    stage
        .driver()
        .perform(
            arguments(
                "action",
                "click",
                "query",
                map("role", "tableheader", "within", "report-results-table"),
                "item",
                "Path",
                "method",
                "events"));
  }

  private List<Object> paths() {
    return stage.get(() -> {
      List<Object> paths = new ArrayList<>();

      for (int row = 0; row < results.getRowCount(); row++) {
        paths.add(results.getValueAt(row, 1));
      }

      return paths;
    });
  }
}
