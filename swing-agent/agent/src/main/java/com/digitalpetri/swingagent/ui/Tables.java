package com.digitalpetri.swingagent.ui;

import com.digitalpetri.swingagent.protocol.Fields;
import com.digitalpetri.swingagent.ui.ToolException.Code;
import java.awt.Component;
import java.awt.Rectangle;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;
import javax.swing.JTable;
import javax.swing.table.TableCellRenderer;
import org.jspecify.annotations.Nullable;

/** Reads and drives a JTable by view row and column. */
final class Tables {

  private static final int MAX_CANDIDATES = 10;

  private Tables() {}

  /** A cell in view coordinates. */
  record Cell(int row, int column) {}

  /** The text a cell shows, through its renderer; null if it shows none or masks it. */
  static @Nullable String text(JTable table, int row, int column) {
    return shown(table, row, column).text();
  }

  /**
   * What a cell shows, through its renderer: its text, or that it is masked; or, where the model or
   * the renderer raises when asked, that it failed.
   *
   * <p>A table's view keeps its columns until it hears that its model's have changed, and a table
   * that makes its view apart from its model can show a column for a model that has none, as one
   * that has no data yet may. A model may raise when it is asked for such a column's cells.
   */
  static Shown shown(JTable table, int row, int column) {
    Object value;

    try {
      value = table.getValueAt(row, column);
    } catch (RuntimeException | Error e) {
      Faults.unlessTheJvms(e);

      return Shown.failed("the table's model failed: ", e);
    }

    try {
      TableCellRenderer cellRenderer = table.getCellRenderer(row, column);
      Component renderer = table.prepareRenderer(cellRenderer, row, column);

      return Texts.shown(renderer, value, table.getCellRect(row, column, false).getSize());
    } catch (RuntimeException | Error e) {
      Faults.unlessTheJvms(e);

      // Not the model's own text in its place: that may be what the renderer was hiding.
      return Shown.failed(e);
    }
  }

  /**
   * A column's header, as the table names it; or null where its model raises when asked, as one may
   * for a column of the view that it does not have: see {@link #shown}.
   */
  static @Nullable String header(JTable table, int column) {
    try {
      return table.getColumnName(column);
    } catch (RuntimeException | Error e) {
      Faults.unlessTheJvms(e);

      return null;
    }
  }

  static List<@Nullable String> columns(JTable table) {
    List<@Nullable String> columns = new ArrayList<>();

    for (int column = 0; column < table.getColumnCount(); column++) {
      columns.add(header(table, column));
    }

    return columns;
  }

  /**
   * The headers of a table's columns as an answer lists them, as far as there is room: a header
   * longer than a text may be is cut, and one the model could not give is null.
   */
  private static List<@Nullable Object> reportedColumns(JTable table, Room room) {
    List<@Nullable Object> columns = new ArrayList<>();

    for (int column = 0; column < table.getColumnCount(); column++) {
      Object header = Texts.cut(header(table, column));

      if (!room.take(header)) {
        break;
      }

      columns.add(header);
    }

    return columns;
  }

  /**
   * Adds the columns, the row count, the selection, and the text of up to {@code limit} rows from
   * {@code offset}.
   *
   * <p>The page is bounded in size as well as in count. A cell's text is cut at the most a text may
   * be, and the rows end where the room does, or at the limit. Whichever ended the page, if the
   * table has rows beyond it, {@code nextOffset} says which row to go on from: a caller need not
   * work out which of the two it was.
   *
   * @param room what the answer this page is part of has room for.
   */
  static void describe(JTable table, Map<String, Object> json, int offset, int limit, Room room) {
    List<List<@Nullable Object>> rows = new ArrayList<>();

    json.put(Fields.COLUMNS, reportedColumns(table, room));
    json.put(Fields.ROW_COUNT, table.getRowCount());

    if (offset > 0) {
      json.put(Fields.OFFSET, offset);
    }

    json.put(Fields.ROWS, rows);

    // Counted down from the limit, because offset plus limit can be more than an int holds.
    for (int row = offset; row < table.getRowCount() && rows.size() < limit; row++) {
      List<@Nullable Object> cells = row(table, row, room);

      if (cells == null) {
        break;
      }

      rows.add(cells);
    }

    // As a long, since the two together can be more than an int holds.
    long next = (long) offset + rows.size();

    if (next < table.getRowCount()) {
      json.put(Fields.NEXT_OFFSET, (int) next);
    }

    if (table.getSelectedRowCount() > 0) {
      putSelection(
          json,
          "selectedRows",
          table.getSelectedRowCount(),
          () -> ints(table.getSelectedRows()),
          room);
    }
  }

  /**
   * One row of a page, if there is room for it; null if there is not. A row that can't fit is given
   * up at the cell that says so, before the rest of it has been read.
   */
  private static @Nullable List<@Nullable Object> row(JTable table, int row, Room room) {
    List<@Nullable Object> cells = new ArrayList<>();
    long size = 2;

    for (int column = 0; column < table.getColumnCount(); column++) {
      Object cell = shown(table, row, column).json();

      size += Room.sizeOf(cell) + 1;

      if (!room.has(size)) {
        // Said to the room, so that nothing after this row is added either.
        room.take(size);

        return null;
      }

      cells.add(cell);
    }

    room.take(size);

    return cells;
  }

  /**
   * Reports which rows or items are selected: all of them if there is room, and otherwise only how
   * many, under the field's name with {@code Count} after it. Every row of a long table can be
   * selected at once, so the selection is counted before it is listed.
   *
   * @param count how many are selected.
   * @param selected lists them. Asked only if there is room for the list.
   */
  static void putSelection(
      Map<String, Object> json,
      String field,
      int count,
      Supplier<List<Integer>> selected,
      Room room) {

    if (room.takeIfThereIs(count * 8L)) {
      json.put(field, selected.get());
    } else {
      json.put(field + "Count", count);
    }
  }

  /**
   * Finds the cell a selector means: a row with an optional column, or the one cell showing the
   * item text.
   *
   * @throws ToolException {@link Code#NOT_FOUND} or {@link Code#AMBIGUOUS}; never a best guess.
   */
  static Cell locate(JTable table, ItemSelector selector) throws ToolException {
    if (selector.row() != null) {
      ColumnSelector column = selector.column() != null ? selector.column() : ColumnSelector.FIRST;

      return new Cell(row(table, selector.row()), column(table, column));
    }

    if (selector.item() != null) {
      return cellShowing(table, selector.item());
    }

    throw new ToolException(
        Code.INVALID_ARGUMENT, "a table needs row (and optionally column), or item");
  }

  private static int row(JTable table, RowSelector selector) throws ToolException {
    if (selector instanceof RowSelector.ByContent content) {
      return rowShowing(table, content);
    }

    int row = ((RowSelector.ByIndex) selector).index();

    if (row >= table.getRowCount()) {
      throw new ToolException(
          Code.NOT_FOUND, "no row " + row + "; the table has " + table.getRowCount());
    }

    return row;
  }

  /** The row in which the key column shows the wanted text. */
  private static int rowShowing(JTable table, RowSelector.ByContent content) throws ToolException {
    int keyColumn = column(table, content.column());
    String described = "\"" + content.text() + "\" in " + named(table, keyColumn);

    List<Integer> matches = new ArrayList<>();

    for (int row = 0; row < table.getRowCount(); row++) {
      if (Texts.matches(content.text(), text(table, row, keyColumn), content.contains())) {
        matches.add(row);
      }
    }

    Integer nth = content.nth();

    if (nth != null) {
      if (nth < matches.size()) {
        return matches.get(nth);
      }

      throw new ToolException(
              Code.NOT_FOUND,
              "no match "
                  + nth
                  + ": "
                  + matches.size()
                  + " rows show "
                  + described
                  + ", counted from 0")
          .with(Fields.MATCH_COUNT, matches.size());
    }

    if (matches.isEmpty()) {
      throw new ToolException(Code.NOT_FOUND, "no row shows " + described)
          .with(Fields.MATCH_COUNT, 0);
    }

    if (matches.size() > 1) {
      throw new ToolException(
              Code.AMBIGUOUS, matches.size() + " rows show " + described + "; say which with nth")
          .with(Fields.MATCH_COUNT, matches.size())
          .with(Fields.ROWS, matches.stream().limit(MAX_CANDIDATES).toList());
    }

    return matches.get(0);
  }

  private static int column(JTable table, ColumnSelector column) throws ToolException {
    if (column instanceof ColumnSelector.ByIndex byIndex) {
      if (byIndex.index() >= table.getColumnCount()) {
        throw new ToolException(
            Code.NOT_FOUND,
            "no column " + byIndex.index() + "; the table has " + table.getColumnCount());
      }

      return byIndex.index();
    }

    String header = ((ColumnSelector.ByHeader) column).text();

    List<@Nullable String> columns = columns(table);
    int first = columns.indexOf(header);

    if (first < 0) {
      throw new ToolException(Code.NOT_FOUND, "no column \"" + header + "\"")
          .with(Fields.AVAILABLE, reportedColumns(table, Room.forAHint()));
    }

    if (first != columns.lastIndexOf(header)) {
      throw new ToolException(Code.AMBIGUOUS, "more than one column is headed \"" + header + "\"");
    }

    return first;
  }

  private static Cell cellShowing(JTable table, String text) throws ToolException {
    List<Cell> matches = new ArrayList<>();

    for (int row = 0; row < table.getRowCount(); row++) {
      for (int column = 0; column < table.getColumnCount(); column++) {
        if (text.equals(text(table, row, column))) {
          matches.add(new Cell(row, column));
        }
      }
    }

    if (matches.isEmpty()) {
      throw new ToolException(Code.NOT_FOUND, "no table cell shows \"" + text + "\"");
    }

    if (matches.size() > 1) {
      throw new ToolException(Code.AMBIGUOUS, matches.size() + " table cells show \"" + text + "\"")
          .with(Fields.MATCH_COUNT, matches.size())
          .with(
              Fields.CANDIDATES,
              matches.stream().limit(MAX_CANDIDATES).map(Tables::describe).toList());
    }

    return matches.get(0);
  }

  /** Selects a cell through the selection models and scrolls it into view. */
  static void select(JTable table, Cell cell) {
    table.changeSelection(cell.row(), cell.column(), false, false);
  }

  /** The cell's rectangle within the table, after scrolling it into view. */
  static Rectangle reveal(JTable table, Cell cell) {
    Rectangle bounds = table.getCellRect(cell.row(), cell.column(), false);
    table.scrollRectToVisible(bounds);

    return bounds;
  }

  /** The rectangle of a whole row within the table, from its first cell to its last. */
  static Rectangle rowBounds(JTable table, int row) {
    Rectangle first = table.getCellRect(row, 0, true);
    Rectangle last = table.getCellRect(row, Math.max(0, table.getColumnCount() - 1), true);

    return first.union(last);
  }

  /** A cell as JSON: the view row and column it resolved to. */
  static Map<String, Object> describe(Cell cell) {
    Map<String, Object> json = new LinkedHashMap<>();
    json.put(Fields.ROW, cell.row());
    json.put(Fields.COLUMN, cell.column());

    return json;
  }

  /**
   * One cell's text if the selector names a cell; otherwise a page of rows.
   *
   * @throws ToolException {@link Code#INVALID_ARGUMENT} if the page's first row is by itself larger
   *     than an answer may be. Such a table is read a cell at a time.
   */
  static Map<String, Object> read(
      JTable table, ItemSelector selector, int offset, int limit, Room room) throws ToolException {

    Map<String, Object> json = new LinkedHashMap<>();

    if (selector.row() == null && selector.item() == null) {
      describe(table, json, offset, limit, room);

      if (((List<?>) json.get(Fields.ROWS)).isEmpty() && offset < table.getRowCount()) {
        // Not one row fitted, so a caller that went on from where it was told would be told the
        // same.
        throw new ToolException(
                Code.INVALID_ARGUMENT,
                "row "
                    + offset
                    + " of this table is by itself larger than an answer may be, which"
                    + " is about "
                    + Bounds.ANSWER_MAX_CHARS
                    + " characters: it has "
                    + table.getColumnCount()
                    + " columns. Read it a cell at a time, with row"
                    + " and column.")
            .with(Fields.COLUMN_COUNT, table.getColumnCount());
      }

      return json;
    }

    Cell cell = locate(table, selector);

    json.putAll(describe(cell));
    json.put("columnName", header(table, cell.column()));
    shown(table, cell.row(), cell.column()).putWholeInto(json, "value");
    json.put(Fields.SELECTED, table.isCellSelected(cell.row(), cell.column()));

    Boolean editable = editable(table, cell);

    // A model that raises when asked whether a cell may be edited has said nothing of it.
    if (editable != null) {
      json.put(Fields.EDITABLE, editable);
    }

    return json;
  }

  /** Whether a cell may be edited; null where the model raises when asked: see {@link #shown}. */
  private static @Nullable Boolean editable(JTable table, Cell cell) {
    try {
      return table.isCellEditable(cell.row(), cell.column());
    } catch (RuntimeException | Error e) {
      Faults.unlessTheJvms(e);

      return null;
    }
  }

  /** A column in words, by its header, or by its position where it has none. */
  private static String named(JTable table, int column) {
    String header = header(table, column);

    return header != null
        ? "column \"" + header + "\""
        : "column " + column + ", whose header the table's model could not give";
  }

  private static List<Integer> ints(int[] values) {
    List<Integer> list = new ArrayList<>();

    for (int value : values) {
      list.add(value);
    }

    return list;
  }
}
