package com.digitalpetri.swingagent.ui;

import com.digitalpetri.swingagent.protocol.Fields;
import com.digitalpetri.swingagent.ui.ToolException.Code;
import java.awt.Component;
import java.awt.Rectangle;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import javax.swing.JCheckBoxMenuItem;
import javax.swing.JList;
import javax.swing.JProgressBar;
import javax.swing.JRadioButtonMenuItem;
import javax.swing.JSlider;
import javax.swing.JSpinner;
import javax.swing.JTable;
import javax.swing.JToggleButton;
import javax.swing.JTree;
import javax.swing.MenuElement;
import javax.swing.text.BadLocationException;
import javax.swing.text.JTextComponent;
import javax.swing.tree.TreePath;
import org.jspecify.annotations.Nullable;

/**
 * Carries out the {@code read} tool: a component's value, in full. Call only on the event dispatch
 * thread.
 *
 * <p>An argument that doesn't apply to what is being read is refused, never ignored: a caller that
 * paged through a single cell, or gave a row to a tree, meant something this would not do.
 */
final class Reader {

  private Reader() {}

  /**
   * Which part of a component's contents to return.
   *
   * @param offset how many rows or items to skip.
   * @param limit the most rows, items or tree children to return.
   * @param offsetGiven whether the caller said so, as opposed to the default standing in.
   * @param limitGiven whether the caller said so.
   */
  record Page(int offset, int limit, boolean offsetGiven, boolean limitGiven) {

    static Page from(Arguments arguments) throws ToolException {
      return new Page(
          arguments.integer(Fields.OFFSET, Bounds.OFFSET),
          arguments.integer(Fields.LIMIT, Bounds.READ_LIMIT),
          arguments.has(Fields.OFFSET),
          arguments.has(Fields.LIMIT));
    }

    /** Refuses paging where one thing is read, not a run of them. */
    void refuseFor(String what) throws ToolException {
      refuseOffsetFor(what);

      if (limitGiven) {
        throw new ToolException(Code.INVALID_ARGUMENT, "limit does not apply to " + what);
      }
    }

    void refuseOffsetFor(String what) throws ToolException {
      if (offsetGiven) {
        throw new ToolException(Code.INVALID_ARGUMENT, "offset does not apply to " + what);
      }
    }
  }

  static Map<String, Object> read(UiNode node, ItemSelector selector, Page page)
      throws ToolException {
    Component component = node.component;
    Indexed indexed = Indexed.of(component);

    // What the rows, items or children of this one answer have room for, between them.
    Room room = Room.forOneAnswer();

    Map<String, Object> json = new LinkedHashMap<>();
    json.put(Fields.TARGET, node.describe());

    if (component instanceof JTree tree) {
      readTree(tree, selector, page, json, room);
    } else if (component instanceof JTable table) {
      readTable(table, selector, page, json, room);
    } else if (Menus.isContainer(component)) {
      readMenu((MenuElement) component, selector, page, json, room);
    } else if (indexed != null) {
      readIndexed(node, indexed, selector, page, json, room);
    } else if (!node.describedItems.isEmpty()) {
      readDescribed(node, selector, page, json, room);
    } else if (!selector.isEmpty()) {
      throw new ToolException(Code.UNSUPPORTED, "a " + node.role + " has no addressable items");
    } else if (component instanceof JTextComponent text
        && node.maskedLength < 0
        && !node.maskedByPlugin
        && !node.contentWithheld
        && !node.textDescribed) {
      // A text is read a page at a time: from an offset in characters, as much as an answer holds.
      if (page.limitGiven()) {
        throw new ToolException(
            Code.INVALID_ARGUMENT,
            "limit does not apply to the value of a "
                + node.role
                + ": a page of text is "
                + Bounds.VALUE_MAX_CHARS
                + " characters, from offset");
      }

      readText(text, page.offset(), json);
    } else {
      page.refuseFor("the value of a " + node.role);

      readValue(node, json);
    }

    return json;
  }

  /**
   * Where the one item a read was of lies within its component at this moment; null for a read of
   * no one item, and for an item with no place there: a combo box's item while its popup is closed,
   * a tree node under one that is collapsed, a menu item. Nothing is scrolled or expanded to find
   * out. A read changes nothing.
   *
   * @param read what {@link #read} gave for the same node and selector, in the same turn.
   */
  static @Nullable Rectangle placeOf(UiNode node, ItemSelector selector, Map<String, Object> read)
      throws ToolException {

    Component component = node.component;

    if (selector.isEmpty()) {
      return null;
    }

    if (component instanceof JTable table) {
      if (!(read.get(Fields.ROW) instanceof Integer row)
          || !(read.get(Fields.COLUMN) instanceof Integer column)) {
        return null;
      }

      // A row with no column named is the whole row, as an action on it reports it.
      boolean wholeRow = selector.row() != null && selector.column() == null;

      return wholeRow ? Tables.rowBounds(table, row) : table.getCellRect(row, column, false);
    }

    if (component instanceof JTree tree) {
      List<String> segments = selector.path();
      TreePath path = segments != null ? Trees.resolve(tree, segments).path() : null;

      return path != null ? tree.getPathBounds(path) : null;
    }

    Indexed indexed = Indexed.of(component);

    if (indexed != null && read.get(Fields.INDEX) instanceof Integer index) {
      return indexed.place(index);
    }

    if (!node.describedItems.isEmpty()
        && read.get(Fields.INDEX) instanceof Integer index
        && index < node.describedItems.size()) {

      Rectangle place = node.describedItems.get(index).bounds();

      return place.isEmpty() ? null : new Rectangle(place);
    }

    return null;
  }

  /** Reads the items a plugin described in a component: a page of them, or one. */
  private static void readDescribed(
      UiNode node, ItemSelector selector, Page page, Map<String, Object> json, Room room)
      throws ToolException {

    List<Described.Item> items = node.describedItems;

    if (selector.isEmpty()) {
      if (node.text != null) {
        json.put(Fields.VALUE, Texts.cut(node.text));
      }

      Items.describeDescribed(items, json, page.offset(), page.limit(), room);

      return;
    }

    page.refuseFor("one item");

    int index = Items.locateDescribed(items, selector);

    json.putAll(Items.describeDescribed(items, index));
    json.put(Fields.SELECTED, items.get(index).selected());
    json.put(Fields.ENABLED, items.get(index).enabled());
  }

  private static void readTree(
      JTree tree, ItemSelector selector, Page page, Map<String, Object> json, Room room)
      throws ToolException {

    if (selector.row() != null || selector.item() != null || selector.index() != null) {
      throw new ToolException(Code.INVALID_ARGUMENT, "a tree is read whole, or one node by path");
    }

    page.refuseOffsetFor("a tree");

    json.putAll(Trees.read(tree, selector.path(), page.limit(), room));
  }

  private static void readTable(
      JTable table, ItemSelector selector, Page page, Map<String, Object> json, Room room)
      throws ToolException {

    if (selector.path() != null || selector.index() != null) {
      throw new ToolException(
          Code.INVALID_ARGUMENT, "a table is read a page at a time, or one cell by row or item");
    }

    if (selector.row() != null || selector.item() != null) {
      page.refuseFor("one table cell");
    }

    json.putAll(Tables.read(table, selector, page.offset(), page.limit(), room));
  }

  private static void readMenu(
      MenuElement menu, ItemSelector selector, Page page, Map<String, Object> json, Room room)
      throws ToolException {

    if (selector.row() != null || selector.item() != null || selector.index() != null) {
      throw new ToolException(
          Code.INVALID_ARGUMENT, "a menu is read whole, or one submenu or item by path");
    }

    page.refuseOffsetFor("a menu");

    json.putAll(Menus.read(menu, selector.path(), page.limit(), room));
  }

  private static void readIndexed(
      UiNode node,
      Indexed indexed,
      ItemSelector selector,
      Page page,
      Map<String, Object> json,
      Room room)
      throws ToolException {

    if (selector.path() != null || selector.row() != null) {
      throw new ToolException(
          Code.INVALID_ARGUMENT, "a " + indexed.noun() + " is addressed by item or index");
    }

    if (selector.isEmpty()) {
      // The page takes its room first. What is selected is told beside it, if there is room left.
      Map<String, Object> items = new LinkedHashMap<>();

      indexed.describe(items, page.offset(), page.limit(), room);

      if (node.component instanceof JList) {
        putSelectedValues(indexed, json, room);
      } else {
        // A combo box and a tabbed pane show their one chosen item as their text.
        json.put(Fields.VALUE, Texts.cut(node.text));
      }

      json.putAll(items);
      return;
    }

    page.refuseFor("one " + indexed.noun());

    int index = indexed.locate(selector);

    json.putAll(indexed.describe(index));
    json.put(Fields.SELECTED, indexed.selected().contains(index));
    json.put(Fields.ENABLED, indexed.isEnabled(index));
  }

  /**
   * Reports what the selected items of a list show: all of them if there is room, and otherwise
   * only how many are selected.
   */
  private static void putSelectedValues(Indexed indexed, Map<String, Object> json, Room room) {
    int count = indexed.selectedCount();

    List<@Nullable Object> values = new ArrayList<>();
    long size = 2;

    // Counted before it is listed: every item of a long list can be selected at once.
    boolean fits = room.has(count * 8L);

    if (fits) {
      for (int index : indexed.selected()) {
        Object value = indexed.shown(index).json();

        size += Room.sizeOf(value) + 1;

        if (!room.has(size)) {
          fits = false;

          break;
        }

        values.add(value);
      }
    }

    if (fits && room.takeIfThereIs(size)) {
      json.put("selectedValues", values);
    } else {
      json.put("selectedValuesCount", count);
    }
  }

  /**
   * Reads a text from an offset: up to {@link Bounds#VALUE_MAX_CHARS} characters, with how long all
   * of it is and whether more follows, so that a caller reads on from where this ended.
   */
  private static void readText(JTextComponent text, int offset, Map<String, Object> json)
      throws ToolException {
    // Asked for its length first, so that no more of a long document is copied than is reported.
    int length = text.getDocument().getLength();

    if (offset > length) {
      throw new ToolException(
              Code.INVALID_ARGUMENT,
              "offset is " + offset + ", and the text is " + length + " long")
          .with(Fields.LENGTH, length);
    }

    int page = Math.min(length - offset, Bounds.VALUE_MAX_CHARS);

    try {
      json.put(Fields.VALUE, text.getText(offset, page));
    } catch (BadLocationException e) {
      // The document changed under the read, which it can't on the event thread.
      throw new ToolException(Code.INTERNAL, "the text changed while it was read");
    }

    if (offset > 0 || offset + page < length) {
      json.put(Fields.OFFSET, offset);
      json.put(Fields.LENGTH, length);
    }

    if (offset + page < length) {
      json.put(Fields.TRUNCATED, true);
    }
  }

  private static void readValue(UiNode node, Map<String, Object> json) {
    Component component = node.component;

    if (node.maskedLength >= 0) {
      // Where the value would be: that the screen masks it and how long it is. Never the value.
      json.put(Fields.VALUE, Shown.masked(node.maskedLength).json());
    } else if (node.maskedByPlugin) {
      json.put(Fields.VALUE, Shown.maskedByPlugin().json());
    } else if (node.contentWithheld) {
      // Its describer can't be asked, and might have said that this is masked. The node says why.
      json.put(
          Fields.ERROR,
          "the value is kept back: a plugin's describer speaks for this component and could"
              + " not be asked");
    } else if (node.textDescribed) {
      // What the plugin says the component shows, in full.
      Shown.text(node.text).putWholeInto(json, "value");
    } else if (component instanceof JTextComponent text) {
      // Asked for its length first, so that no more of a long document is copied than is reported.
      int length = text.getDocument().getLength();

      json.put(Fields.VALUE, head(text, Math.min(length, Bounds.VALUE_MAX_CHARS)));

      if (length > Bounds.VALUE_MAX_CHARS) {
        json.put(Fields.TRUNCATED, true);
        json.put(Fields.LENGTH, length);
      }
    } else if (component instanceof JToggleButton toggle) {
      json.put(Fields.VALUE, toggle.isSelected());
    } else if (component instanceof JCheckBoxMenuItem item) {
      json.put(Fields.VALUE, item.isSelected());
    } else if (component instanceof JRadioButtonMenuItem item) {
      json.put(Fields.VALUE, item.isSelected());
    } else if (component instanceof JSlider slider) {
      json.put(Fields.VALUE, slider.getValue());
      json.put("minimum", slider.getMinimum());
      json.put("maximum", slider.getMaximum());
    } else if (component instanceof JProgressBar bar) {
      json.put(Fields.VALUE, bar.getValue());
      json.put("minimum", bar.getMinimum());
      json.put("maximum", bar.getMaximum());
    } else if (component instanceof JSpinner spinner) {
      Object value = spinner.getValue();

      json.put(Fields.VALUE, value instanceof Number ? value : Texts.cut(String.valueOf(value)));
    } else {
      json.put(Fields.VALUE, Texts.cut(node.text));
    }
  }

  /** The first characters of a text component's text. */
  private static String head(JTextComponent text, int length) {
    try {
      return text.getText(0, length);
    } catch (BadLocationException e) {
      // The document changed under the read, which it can't on the event thread. What it holds now,
      // then.
      return Texts.head(text.getText(), Bounds.VALUE_MAX_CHARS);
    }
  }
}
