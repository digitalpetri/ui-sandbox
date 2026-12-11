package com.digitalpetri.swingagent.ui;

import com.digitalpetri.swingagent.protocol.Fields;
import com.digitalpetri.swingagent.ui.ToolException.Code;
import java.util.List;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;

/**
 * Addresses one item inside a component: a tree node, a table cell, a list or combo item, a tab, a
 * menu item.
 *
 * @param path node texts from the top visible level down, for trees and menus.
 * @param row a table row.
 * @param column a table column, the cell to act on within the row. Null if the caller named none.
 * @param item the text of a list item, combo item, tab, or table cell.
 * @param index the position of a list item, combo item, or tab.
 */
record ItemSelector(
    @Nullable List<String> path,
    @Nullable RowSelector row,
    @Nullable ColumnSelector column,
    @Nullable String item,
    @Nullable Integer index) {

  /** The arguments that address an item. A tool that takes none of them refuses them all. */
  static final List<String> ARGUMENTS =
      List.of(Fields.PATH, Fields.ROW, Fields.COLUMN, Fields.ITEM, Fields.INDEX);

  /** True if the caller addressed the component as a whole. */
  boolean isEmpty() {
    return path == null && row == null && column == null && item == null && index == null;
  }

  /**
   * Reads the item a call addresses.
   *
   * @throws ToolException {@link Code#INVALID_ARGUMENT} if the arguments address an item in two
   *     ways at once, or name a column without a row: an argument that can't apply is refused,
   *     never ignored.
   */
  static ItemSelector from(Arguments arguments) throws ToolException {
    Object column = arguments.raw(Fields.COLUMN);

    ItemSelector selector =
        new ItemSelector(
            arguments.strings(Fields.PATH),
            RowSelector.from(arguments.raw(Fields.ROW)),
            column != null ? ColumnSelector.from("column", column) : null,
            arguments.string(Fields.ITEM),
            arguments.optionalInteger(Fields.INDEX, Bounds.POSITION));

    long ways =
        Stream.of(selector.path, selector.row, selector.item, selector.index)
            .filter(way -> way != null)
            .count();

    if (ways > 1) {
      throw new ToolException(
          Code.INVALID_ARGUMENT,
          "an item is addressed in one way: give one of path, row, item, index");
    }

    if (selector.column != null && selector.row == null) {
      throw new ToolException(
          Code.INVALID_ARGUMENT, "column names a cell within a row and applies only with row");
    }

    return selector;
  }
}
