package com.digitalpetri.swingagent.server;

import com.digitalpetri.swingagent.protocol.Fields;
import com.digitalpetri.swingagent.ui.Bounds;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.jspecify.annotations.Nullable;

/**
 * The JSON Schemas of the tools' inputs.
 *
 * <p>Every integer and number declares its {@code minimum} and {@code maximum}, and its {@code
 * default} where leaving the argument out means a value. The numbers come from {@link Bounds},
 * which is also what the tools enforce.
 */
final class Schemas {

  private Schemas() {}

  static final Map<String, Object> QUERY =
      object(
          "Describes components. The fields combine with AND; give at least one of name, role,"
              + " label, text, state, class. Wherever one component is required, the query must"
              + " match exactly one, or say which with nth.",
          properties(
              Fields.NAME,
              string(
                  "The name set with Component.setName, matched exactly. Generated names never"
                      + " match."),
              Fields.ROLE,
              string(
                  "A role as observe reports it, such as button, textfield, tree, table,"
                      + " menuitem."),
              Fields.LABEL,
              string(
                  "What names the component: its accessible name, the label beside it, or, if it"
                      + " shows no text, its tooltip."),
              Fields.TEXT,
              string("The text the component shows."),
              Fields.STATE,
              string(
                  "What a plugin says a component shows besides its text, such as a color, as"
                      + " observe reports it under state."),
              Fields.CLASS,
              string(
                  "The component's class, or one it extends: in full, as describe gives it, or its"
                      + " simple name."),
              Fields.WINDOW,
              string(
                  "Search one window only: its ref, name or title. A window that isn't showing"
                      + " matches nothing."),
              Fields.WITHIN,
              string(
                  "Search the descendants of one component only: its ref or name. A component that"
                      + " isn't showing matches nothing."),
              Fields.MATCH,
              choice(
                  "How label, text, state and a window title compare. contains is a"
                      + " case-insensitive substring.",
                  "exact",
                  "exact",
                  "contains"),
              Fields.NTH,
              integer(
                  "Which match is meant, from 0, in the order locate lists them. Without it the"
                      + " query must match exactly one component wherever one is required.",
                  Bounds.POSITION)));

  static final Map<String, Object> OBSERVE =
      object(
          null,
          properties(
              Fields.WINDOW,
              string("Report one window only: its ref, name or title."),
              Fields.ROOT,
              string(
                  "Report only the subtree under one component: its ref or name. A name that"
                      + " several components share reports each of them."),
              Fields.MAX_NODES,
              integer(
                  "Stop after this many nodes and mark the result truncated.", Bounds.MAX_NODES),
              Fields.MAX_ITEMS,
              integer("Rows reported per tree, table, list and tab strip.", Bounds.MAX_ITEMS),
              Fields.TIMEOUT_MS,
              readTimeout()));

  static final Map<String, Object> LOCATE =
      object(
          null,
          properties(
              Fields.QUERY,
              QUERY,
              Fields.LIMIT,
              integer("The most matches to return.", Bounds.LOCATE_LIMIT),
              Fields.UNTIL,
              choice(
                  "Wait, within timeout_ms, until what the query matches is so: present, at least"
                      + " one match; absent, none; enabled, at least one and every one enabled;"
                      + " text, exactly one, showing the text given in text; count, as many as"
                      + " count says. Without it locate answers at once. To wait for a state, give"
                      + " it in the query and wait until present.",
                  null,
                  "present",
                  "absent",
                  "enabled",
                  "text",
                  "count"),
              Fields.TEXT,
              string("With until text: the text the one match is to show."),
              Fields.COUNT,
              integer("With until count: how many components are to match.", Bounds.MATCH_COUNT),
              Fields.TIMEOUT_MS,
              readTimeout()),
          "query");

  static final Map<String, Object> DESCRIBE =
      object(
          null,
          properties(
              Fields.REF,
              string("The target, by ref. Give ref or query, not both."),
              Fields.QUERY,
              QUERY,
              Fields.BESIDE,
              flag(
                  "Also say what stands beside the component: under beside, the components just"
                      + " before it and just after it on its line, on the side read first, and just"
                      + " under it in its column, among those that share its container and within"
                      + " reach of the eye; where what stands there can't be read, unread says what"
                      + " and why. The value a caption stands beside, or over, is found so.",
                  false),
              Fields.TIMEOUT_MS,
              readTimeout()));

  static final Map<String, Object> PERFORM =
      object(
          null,
          properties(
              Fields.ACTION,
              choice(
                  "What to do.",
                  null,
                  "click",
                  "double_click",
                  "type",
                  "press_key",
                  "select",
                  "hover",
                  "scroll",
                  "drag",
                  "close"),
              Fields.REF,
              string(
                  "The target, by ref. Give ref or query, not both, or neither for a key press on"
                      + " the focused component."),
              Fields.QUERY,
              QUERY,
              Fields.MATCHES,
              integer(
                  "With query: how many components the query is to match, whichever of them nth"
                      + " means. Checked in the turn that acts: with another number, nothing is"
                      + " done and the call fails as ambiguous.",
                  Bounds.EXPECTED_MATCHES),
              Fields.ITEM_COUNT,
              integer(
                  "How many rows the target table is to have, or items the list, combo box or"
                      + " tabbed pane, or columns the table header. Checked in the turn that acts:"
                      + " with another number, nothing is done and the call fails as ambiguous.",
                  Bounds.EXPECTED_ITEMS),
              Fields.COLUMN_COUNT,
              integer(
                  "How many columns the target table is to have, for a column given by its"
                      + " position. Checked in the turn that acts: with another number, nothing is"
                      + " done and the call fails as ambiguous.",
                  Bounds.EXPECTED_COLUMNS),
              Fields.TEXT,
              text("For type: the text.", Bounds.TEXT_MAX_LENGTH),
              Fields.KEY,
              string(
                  "For press_key: a key with optional modifiers, such as ENTER, F2, DOWN, ctrl+S,"
                      + " meta+shift+P."),
              Fields.PATH,
              strings(
                  "An item in a tree, or in a menu bar, menu or popup menu: the texts from the top"
                      + " visible level down, such as [\"File\", \"Save All\"]."),
              Fields.ROW,
              row(
                  "An item in a table: the row, by its position or by its content. A position"
                      + " shifts when a row is added above it; content does not."),
              Fields.COLUMN,
              column(
                  "With row: the cell to act on within the row, by view index or by header text."),
              Fields.ITEM,
              string(
                  "An item in a list, combo box or tabbed pane by its text, a table header's column"
                      + " by what its header shows, or the one table cell showing this text."),
              Fields.INDEX,
              integer(
                  "An item in a list, combo box or tabbed pane, or a table header's column, by"
                      + " position, from 0.",
                  Bounds.POSITION),
              Fields.AT,
              point(
                  "For click, double_click, hover and drag: a point within the target, [x, y] from"
                      + " its top-left corner, instead of its middle. For components the agent"
                      + " can't see into; take the point from a screenshot of the target."),
              Fields.BUTTON,
              choice(
                  "For click and double_click: the mouse button.",
                  "left",
                  "left",
                  "middle",
                  "right"),
              Fields.APPEND,
              flag("For type: insert at the caret instead of replacing the content.", false),
              Fields.DIRECTION,
              choice("For scroll: which way.", null, "up", "down", "left", "right"),
              Fields.AMOUNT,
              integer("For scroll: how many notches of the wheel.", Bounds.SCROLL_AMOUNT),
              Fields.TO,
              object(
                  "For drag: where to drop. A target given by ref or query, and in it an item, by"
                      + " path, row, column, item or index, or a point, by at. With neither, its"
                      + " middle.",
                  properties(
                      Fields.REF,
                      string("The component to drop on, by ref."),
                      Fields.QUERY,
                      QUERY,
                      Fields.MATCHES,
                      integer(
                          "With query: how many components that query is to match.",
                          Bounds.EXPECTED_MATCHES),
                      Fields.ITEM_COUNT,
                      integer(
                          "How many rows or items the component to drop on is to have.",
                          Bounds.EXPECTED_ITEMS),
                      Fields.COLUMN_COUNT,
                      integer(
                          "How many columns the table to drop on is to have.",
                          Bounds.EXPECTED_COLUMNS),
                      Fields.PATH,
                      strings("A tree node to drop on: the texts from the top visible level down."),
                      Fields.ROW,
                      row("A table row to drop on, by its position or by its content."),
                      Fields.COLUMN,
                      column("With row: the cell to drop on."),
                      Fields.ITEM,
                      string(
                          "An item to drop on, in a list, combo box or tabbed pane, or a table"
                              + " header's column, by its text."),
                      Fields.INDEX,
                      integer("An item to drop on, by position, from 0.", Bounds.POSITION),
                      Fields.AT,
                      point(
                          "A point within the component to drop on, [x, y] from its top-left"
                              + " corner: for a component the agent can't see into."),
                      Fields.SIZE,
                      integers(
                          "The size the component to drop on is to have, [width, height]. With it"
                              + " the drop is held to that component itself: another size,"
                              + " something inside it under the point, or another window"
                              + " over the point, and nothing is done.",
                          2),
                      Fields.SEEN,
                      object(
                          "What the caller saw of the component to drop on: a region of it and the"
                              + " hash of that region's picture, as screenshot gives both. The"
                              + " region is painted again in the turn that acts, and with"
                              + " another hash nothing is done.",
                          properties(
                              Fields.REGION,
                              integers(
                                  "[x, y, width, height] from the component's top-left"
                                      + " corner: at most 65536 pixels.",
                                  4),
                              Fields.HASH,
                              string("The picture's hash: 64 lower-case hexadecimal digits."),
                              Fields.AT_RELEASE,
                              string(
                                  "The hash of the same region as it shows with the drag"
                                      + " held over it, where the caller kept that too: the"
                                      + " last look, just before the button is let go, is held"
                                      + " to it. Without it the last look is held to hash.")),
                          "region",
                          "hash"))),
              Fields.CARRIED_BY,
              choice(
                  "For drag: what carried this drag when it was made before, where the caller"
                      + " kept that. Only with it is a real drag that drag and drop does not take"
                      + " up sent once more. Leave it out for a drag that is made for the first"
                      + " time.",
                  null,
                  "drag_and_drop"),
              Fields.METHOD,
              choice(
                  "How to act. auto acts through the component where that is faithful, otherwise"
                      + " through java.awt.Robot, which is refused with robot_unavailable unless"
                      + " the display is the application's own. events dispatches synthesized AWT"
                      + " events and is never chosen automatically.",
                  "auto",
                  "auto",
                  "component",
                  "events",
                  "robot"),
              Fields.TIMEOUT_MS,
              integer(
                  "Bounds the whole call: the wait for its turn, for a tree node that is still"
                      + " loading, for the event thread, and for the action to return.",
                  Bounds.TIMEOUT_MS)),
          "action");

  static final Map<String, Object> SETTLE =
      object(
          null,
          properties(
              Fields.TIMEOUT_MS,
              integer(
                  "Give up after this long. It must be at least quiet_ms plus "
                      + Bounds.SETTLE_MARGIN_MS
                      + ".",
                  Bounds.TIMEOUT_MS),
              Fields.QUIET_MS,
              integer("The pause between the two reads that must agree.", Bounds.QUIET_MS)));

  static final Map<String, Object> READ =
      object(
          null,
          properties(
              Fields.REF,
              string("The target, by ref. Give ref or query, not both."),
              Fields.QUERY,
              QUERY,
              Fields.PATH,
              strings(
                  "In a tree: read this node and list its children, instead of the selection. In a"
                      + " menu bar, menu or popup menu: list the items of this submenu."),
              Fields.ROW,
              row(
                  "In a table: read one cell instead of a page of rows. The row, by its position or"
                      + " by its content."),
              Fields.COLUMN,
              column("With row: the cell to read within the row, by view index or by header text."),
              Fields.ITEM,
              string(
                  "In a list, combo box, tabbed pane or table header: read the item with this text."
                      + " In a table: the cell showing it."),
              Fields.INDEX,
              integer(
                  "In a list, combo box, tabbed pane or table header: read the item at this"
                      + " position.",
                  Bounds.POSITION),
              Fields.OFFSET,
              integer(
                  "Skip this many rows or items. For a text component: read from this character"
                      + " on.",
                  Bounds.OFFSET),
              Fields.LIMIT,
              integer(
                  "The most rows, items or tree children to return. Not for a text, whose page is"
                      + " 100,000 characters.",
                  Bounds.READ_LIMIT),
              Fields.TIMEOUT_MS,
              readTimeout()));

  static final Map<String, Object> SCREENSHOT =
      object(
          null,
          properties(
              Fields.REF,
              string(
                  "Capture this component, usually a window. Give neither ref nor query for the"
                      + " whole display."),
              Fields.QUERY,
              QUERY,
              Fields.MATCHES,
              integer(
                  "With query: how many components the query is to match. With another number no"
                      + " picture is taken and the call fails as ambiguous.",
                  Bounds.EXPECTED_MATCHES),
              Fields.SCALE,
              number("Shrink the image by this factor.", Bounds.SCALE),
              Fields.REGION,
              integers(
                  "With a ref or a query: a part of the component, [x, y, width, height] from its"
                      + " top-left corner, painted by the component itself at scale 1. What lies"
                      + " over the component is not in the picture.",
                  4),
              Fields.METHOD,
              choice(
                  "auto lets a component paint itself and captures the whole display with Robot."
                      + " robot captures a component's screen area as a user sees it. Robot is"
                      + " refused with robot_unavailable unless the display is the application's"
                      + " own.",
                  "auto",
                  "auto",
                  "component",
                  "robot"),
              Fields.TIMEOUT_MS,
              readTimeout()));

  private static Map<String, Object> object(
      @Nullable String description, Map<String, Object> properties, String... required) {

    Map<String, Object> schema = new LinkedHashMap<>();
    schema.put("type", "object");

    if (description != null) {
      schema.put("description", description);
    }

    schema.put("properties", properties);

    if (required.length > 0) {
      schema.put("required", List.of(required));
    }

    schema.put("additionalProperties", false);

    return schema;
  }

  /** Alternating property names and schemas, kept in the order given. */
  private static Map<String, Object> properties(Object... namesAndSchemas) {
    Map<String, Object> properties = new LinkedHashMap<>();

    for (int i = 0; i < namesAndSchemas.length; i += 2) {
      properties.put((String) namesAndSchemas[i], namesAndSchemas[i + 1]);
    }

    return properties;
  }

  private static Map<String, Object> string(String description) {
    return typed("string", description);
  }

  /** A string that may be long, with the most characters it may hold. */
  private static Map<String, Object> text(String description, int maxLength) {
    Map<String, Object> schema = typed("string", description);
    schema.put("maxLength", maxLength);

    return schema;
  }

  private static Map<String, Object> flag(String description, boolean defaultValue) {
    Map<String, Object> schema = typed("boolean", description);
    schema.put("default", defaultValue);

    return schema;
  }

  /** {@code timeout_ms} for a tool that only looks. */
  private static Map<String, Object> readTimeout() {
    return integer(
        "Bounds the whole call, the wait for another caller's call to finish included.",
        Bounds.READ_TIMEOUT_MS);
  }

  private static Map<String, Object> integer(String description, Bounds.OfInteger bound) {
    Map<String, Object> schema = typed("integer", description);
    bounded(schema, bound);

    return schema;
  }

  private static Map<String, Object> number(String description, Bounds.OfNumber bound) {
    Map<String, Object> schema = typed("number", description);
    schema.put("minimum", bound.minimum());
    schema.put("maximum", bound.maximum());
    schema.put("default", bound.defaultValue());

    return schema;
  }

  private static void bounded(Map<String, Object> schema, Bounds.OfInteger bound) {
    schema.put("minimum", bound.minimum());
    schema.put("maximum", bound.maximum());

    if (bound.defaultValue() != null) {
      schema.put("default", bound.defaultValue());
    }
  }

  private static Map<String, Object> strings(String description) {
    Map<String, Object> schema = typed("array", description);
    schema.put(Fields.ITEMS, Map.of("type", "string"));
    schema.put("minItems", 1);

    return schema;
  }

  private static Map<String, Object> point(String description) {
    return integers(description, 2);
  }

  /** So many whole numbers from 0 up: a point, a size, a rectangle. */
  private static Map<String, Object> integers(String description, int count) {
    Map<String, Object> coordinate = new LinkedHashMap<>();
    coordinate.put("type", "integer");
    bounded(coordinate, Bounds.COORDINATE);

    Map<String, Object> schema = typed("array", description);
    schema.put(Fields.ITEMS, coordinate);
    schema.put("minItems", count);
    schema.put("maxItems", count);

    return schema;
  }

  /**
   * A table column: an integer is a view index, a string is a header text. The bounds apply to the
   * index.
   */
  private static Map<String, Object> column(String description) {
    Map<String, Object> schema = new LinkedHashMap<>();
    schema.put("type", List.of("integer", "string"));
    schema.put("description", description);
    bounded(schema, Bounds.COLUMN);

    return schema;
  }

  /**
   * A table row: an integer is a position in view order, an object describes the row by its
   * content.
   */
  private static Map<String, Object> row(String description) {
    Map<String, Object> byContent =
        object(
            "The row in which a key column shows a text.",
            properties(
                Fields.COLUMN,
                column("The key column, by view index or by header text."),
                Fields.TEXT,
                string("The text that column's cell shows in the wanted row."),
                Fields.MATCH,
                choice(
                    "How the text compares. contains is a case-insensitive substring.",
                    "exact",
                    "exact",
                    "contains"),
                Fields.NTH,
                integer(
                    "Which matching row is meant, from 0, when several rows show the text. Without"
                        + " it exactly one row must match.",
                    Bounds.POSITION)),
            "text");

    Map<String, Object> schema = new LinkedHashMap<>();
    schema.put("description", description);
    schema.put(
        "anyOf",
        List.of(integer("The row's position in view order, from 0.", Bounds.POSITION), byContent));

    return schema;
  }

  private static Map<String, Object> choice(
      String description, @Nullable String defaultValue, String... values) {
    Map<String, Object> schema = typed("string", description);
    schema.put("enum", List.of(values));

    if (defaultValue != null) {
      schema.put("default", defaultValue);
    }

    return schema;
  }

  private static Map<String, Object> typed(String type, String description) {
    Map<String, Object> schema = new LinkedHashMap<>();
    schema.put("type", type);
    schema.put("description", description);

    return schema;
  }
}
