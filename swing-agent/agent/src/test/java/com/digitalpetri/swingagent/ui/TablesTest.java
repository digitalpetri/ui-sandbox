package com.digitalpetri.swingagent.ui;

import static com.digitalpetri.swingagent.ui.Failures.assertFails;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.digitalpetri.swingagent.ui.ToolException.Code;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import javax.swing.JTable;
import javax.swing.table.DefaultTableModel;
import org.junit.jupiter.api.Test;

class TablesTest {

  /**
   * A property table as an application shows one: the key "Enabled" appears for the item and for
   * its alarm.
   */
  private final DefaultTableModel properties =
      new DefaultTableModel(
          new Object[][] {
            {"Name", "Temperature"},
            {"Value", "21.5"},
            {"Enabled", "true"},
            {"Alarm", ""},
            {"Enabled", "false"},
            {"Limit", "80"},
          },
          new Object[] {"Property", "Value"});

  private final JTable table = new JTable(properties);

  // A row addressed by index silently means another once a row is added above; by its content it
  // does not.
  @Test
  void aRowAddedAboveMovesTheIndexButNotTheContent() throws ToolException {
    Map<String, Object> byContent = Map.of("row", Map.of("text", "Name"), "column", "Value");
    Map<String, Object> byIndex = Map.of("row", 0, "column", "Value");

    assertEquals("Temperature", read(byContent).get("value"));
    assertEquals("Temperature", read(byIndex).get("value"));

    properties.insertRow(0, new Object[] {"Id", "item-1"});

    // The index now means another row, and nothing says so. The content still means the name.
    assertEquals("item-1", read(byIndex).get("value"));
    assertEquals("Temperature", read(byContent).get("value"));
    assertEquals(1, read(byContent).get("row"));
  }

  // A key that appears twice, as Enabled does in a property table, must not resolve to the first
  // row.
  @Test
  void severalMatchingRowsAreAmbiguousUntilNthSaysWhich() throws ToolException {
    Map<?, ?> error =
        assertFails(Code.AMBIGUOUS, () -> cell(Map.of("row", Map.of("text", "Enabled"))));

    assertEquals(2, error.get("matchCount"));
    assertEquals(List.of(2, 4), error.get("rows"));

    assertEquals(new Tables.Cell(2, 0), cell(Map.of("row", Map.of("text", "Enabled", "nth", 0))));
    assertEquals(new Tables.Cell(4, 0), cell(Map.of("row", Map.of("text", "Enabled", "nth", 1))));
  }

  // A page said where to go on from only when it ended for its size: going on from what each page
  // says must read every row once.
  @Test
  void aPageThatLeavesRowsUnreadSaysWhereToGoOnFromWhateverEndedIt() throws ToolException {
    // Ended by its limit: three rows of six from the second on, so two are left.
    Map<String, Object> page =
        Tables.read(table, ItemSelector.from(new Arguments(Map.of())), 1, 3, Room.forOneAnswer());

    assertEquals(3, ((List<?>) page.get("rows")).size());
    assertEquals(4, page.get("nextOffset"));

    // Ended for want of room, before its limit: the same field, and the same way on.
    Map<String, Object> cramped =
        Tables.read(table, ItemSelector.from(new Arguments(Map.of())), 1, 3, new Room(70));

    int held = ((List<?>) cramped.get("rows")).size();

    assertTrue(held >= 1 && held < 3, "a room of 70 characters held " + held + " rows");
    assertEquals(1 + held, cramped.get("nextOffset"));

    // Going on from where each page says reads every row once.
    List<Object> rows = new ArrayList<>();
    Integer next = 0;

    while (next != null) {
      Map<String, Object> one =
          Tables.read(
              table, ItemSelector.from(new Arguments(Map.of())), next, 4, Room.forOneAnswer());

      rows.addAll((List<?>) one.get("rows"));

      next = (Integer) one.get("nextOffset");
    }

    assertEquals(6, rows.size());
  }

  // The largest offset plus the largest limit is past what an int holds.
  @Test
  void aPageMayStartAtTheLargestOffsetTheSchemaAllows() throws ToolException {
    int offset = Bounds.OFFSET.maximum();
    int limit = Bounds.READ_LIMIT.maximum();

    assertEquals(
        List.of(),
        Tables.read(
                table,
                ItemSelector.from(new Arguments(Map.of())),
                offset,
                limit,
                Room.forOneAnswer())
            .get("rows"));
  }

  private Tables.Cell cell(Map<String, Object> arguments) throws ToolException {
    return Tables.locate(table, ItemSelector.from(new Arguments(arguments)));
  }

  private Map<String, Object> read(Map<String, Object> arguments) throws ToolException {
    return Tables.read(
        table, ItemSelector.from(new Arguments(arguments)), 0, 50, Room.forOneAnswer());
  }
}
