package com.digitalpetri.swingagent.ui;

import com.digitalpetri.swingagent.protocol.Fields;
import com.digitalpetri.swingagent.ui.ToolException.Code;
import java.util.Map;
import org.jspecify.annotations.Nullable;

/**
 * Names a table row: by its position in the view, or by what a key column shows in it.
 *
 * <p>A position breaks when a row is added above it, and nothing reports the break. Content does
 * not.
 */
sealed interface RowSelector {

  /** The row at a position in the view, from 0. */
  record ByIndex(int index) implements RowSelector {}

  /**
   * A row by the text a key column shows in it.
   *
   * @param column the key column.
   * @param text the text that column's cell shows in the wanted row.
   * @param contains if true, the cell may merely contain the text, whatever its case.
   * @param nth which matching row is meant, from 0; null if exactly one row must match.
   */
  record ByContent(ColumnSelector column, String text, boolean contains, @Nullable Integer nth)
      implements RowSelector {}

  /**
   * Reads a row from parsed JSON: an integer, an object such as {@code {"column": "Property",
   * "text": "Value"}}, or nothing.
   *
   * @return the row, or null if there is none.
   */
  static @Nullable RowSelector from(@Nullable Object value) throws ToolException {
    if (value == null) {
      return null;
    }

    if (value instanceof Number) {
      return new ByIndex(Arguments.integer(Fields.ROW, value, Bounds.POSITION));
    }

    if (value instanceof Map<?, ?> object) {
      Arguments content = new Arguments(Arguments.strictlyKeyed(object));
      String text = content.string(Fields.TEXT);

      if (text == null) {
        throw new ToolException(Code.INVALID_ARGUMENT, "a row by content needs text");
      }

      return new ByContent(
          ColumnSelector.from("row.column", content.raw(Fields.COLUMN)),
          text,
          content.choice(Fields.MATCH, Query.Match.class, Query.Match.EXACT)
              == Query.Match.CONTAINS,
          content.optionalInteger(Fields.NTH, Bounds.POSITION));
    }

    throw new ToolException(
        Code.INVALID_ARGUMENT, "row must be a view index or an object with text");
  }
}
