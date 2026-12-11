package com.digitalpetri.swingagent.ui;

import com.digitalpetri.swingagent.ui.ToolException.Code;
import org.jspecify.annotations.Nullable;

/** Names a table column: by its position in the view, or by the text of its header. */
sealed interface ColumnSelector {

  /** The column at a position in the view, from 0. */
  record ByIndex(int index) implements ColumnSelector {}

  /** The one column whose header shows a text. */
  record ByHeader(String text) implements ColumnSelector {}

  /** What leaving the column out means. */
  ColumnSelector FIRST = new ByIndex(Bounds.COLUMN.minimum());

  /**
   * Reads a column from parsed JSON: an integer, a string, or nothing.
   *
   * @param what names the value in the error message.
   * @return the column; {@link #FIRST} if there is none.
   */
  static ColumnSelector from(String what, @Nullable Object value) throws ToolException {
    if (value == null) {
      return FIRST;
    }

    if (value instanceof String header) {
      return new ByHeader(header);
    }

    if (value instanceof Number) {
      return new ByIndex(Arguments.integer(what, value, Bounds.COLUMN));
    }

    throw new ToolException(Code.INVALID_ARGUMENT, what + " must be a view index or a header text");
  }
}
