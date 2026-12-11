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
import javax.swing.JMenuBar;
import javax.swing.JTable;
import javax.swing.JTree;
import javax.swing.tree.TreePath;
import org.jspecify.annotations.Nullable;

/**
 * Addresses the items inside trees, tables, lists, combo boxes and tabbed panes through one
 * interface.
 */
final class Items {

  private Items() {}

  /**
   * One item, resolved.
   *
   * @param description the item as JSON, for the tool result. For a table cell it holds the view
   *     row and column the selector resolved to.
   * @param enabled false if the item can't be chosen.
   * @param reveal scrolls the item into view and returns the rectangle within the component that a
   *     click on the item goes to; the rectangle is null if the item has no place on screen.
   * @param extent the rectangle within the component that the item takes up, once it has been
   *     revealed. It is the one {@code reveal} returns, except for a table row addressed with no
   *     column: a click goes to the row's first cell, and the row is all of its cells.
   * @param select chooses the item through the component's model.
   * @param selectVia the call {@code select} makes, for reporting.
   */
  record Target(
      Map<String, Object> description,
      boolean enabled,
      Supplier<@Nullable Rectangle> reveal,
      Supplier<@Nullable Rectangle> extent,
      Runnable select,
      String selectVia) {

    /** An item that takes up the rectangle a click on it goes to. */
    Target(
        Map<String, Object> description,
        boolean enabled,
        Supplier<@Nullable Rectangle> reveal,
        Runnable select,
        String selectVia) {
      this(description, enabled, reveal, reveal, select, selectVia);
    }
  }

  /**
   * Adds a component's items to its snapshot entry, if it has any, as far as there is room.
   *
   * @param room what the answer this entry is part of has room for.
   */
  static void describe(UiNode node, Map<String, Object> json, int maxItems, Room room) {
    if (!node.describedItems.isEmpty()) {
      describeDescribed(node.describedItems, json, 0, maxItems, room);
    } else {
      describe(node.component, json, maxItems, room);
    }
  }

  /** Whether a component has items the agent finds by itself, so that a plugin has none to add. */
  static boolean hasItemsOfItsOwn(Component component) {
    return component instanceof JTree
        || component instanceof JTable
        || Indexed.of(component) != null
        || Menus.isContainer(component);
  }

  /**
   * A page of the items a plugin described, as a list's are reported: how many there are, the
   * page's texts, where to go on from, and which are selected.
   */
  static void describeDescribed(
      List<Described.Item> items, Map<String, Object> json, int offset, int limit, Room room) {

    json.put(Fields.ITEM_COUNT, items.size());

    if (offset > 0) {
      json.put(Fields.OFFSET, offset);
    }

    List<@Nullable Object> page = new ArrayList<>();
    List<Integer> selected = new ArrayList<>();

    for (int index = offset; index < items.size() && page.size() < limit; index++) {
      Object text = Texts.cut(items.get(index).text());

      if (!room.take(text)) {
        break;
      }

      page.add(text);
    }

    for (int index = 0; index < items.size(); index++) {
      if (items.get(index).selected()) {
        selected.add(index);
      }
    }

    json.put(Fields.ITEMS, page);

    long next = (long) offset + page.size();

    if (next < items.size()) {
      json.put(Fields.NEXT_OFFSET, (int) next);
    }

    if (!selected.isEmpty()) {
      json.put(Fields.SELECTED_INDICES, selected);
    }
  }

  private static void describe(
      Component component, Map<String, Object> json, int maxItems, Room room) {
    if (component instanceof JTree tree) {
      Trees.describe(tree, json, maxItems, room);
    } else if (component instanceof JTable table) {
      Tables.describe(table, json, 0, maxItems, room);
    } else if (component instanceof JMenuBar bar && bar.getHeight() == 0) {
      // The OS draws this menu bar, as on macOS, so its menus aren't components on screen. They
      // still work
      // by path.
      json.put(Fields.ITEMS, Menus.reportedCaptions(bar, room));
    } else {
      Indexed indexed = Indexed.of(component);

      if (indexed != null) {
        indexed.describe(json, 0, maxItems, room);
      }
    }
  }

  /**
   * How many rows a table has, or items a list, a combo box or a tabbed pane; null for a component
   * whose items have no positions, such as a tree, and for one with no items.
   */
  static @Nullable Integer count(UiNode node) {
    if (node.component instanceof JTable table) {
      return table.getRowCount();
    }

    Indexed indexed = Indexed.of(node.component);

    if (indexed != null) {
      return indexed.count();
    }

    return node.describedItems.isEmpty() ? null : node.describedItems.size();
  }

  /**
   * The position of the item of a plugin's that a selector means: by its position, or by its text
   * where one item shows it.
   *
   * @throws ToolException {@link Code#NOT_FOUND} or {@link Code#AMBIGUOUS}; never a best guess.
   */
  static int locateDescribed(List<Described.Item> items, ItemSelector selector)
      throws ToolException {
    if (selector.path() != null || selector.row() != null) {
      throw new ToolException(
          Code.INVALID_ARGUMENT, "an item a plugin described is addressed by item or index");
    }

    Integer index = selector.index();

    if (index != null) {
      if (index >= items.size()) {
        throw new ToolException(Code.NOT_FOUND, "no item " + index + "; there are " + items.size());
      }

      return index;
    }

    String text = selector.item();
    List<Integer> matches = new ArrayList<>();

    for (int candidate = 0; candidate < items.size(); candidate++) {
      if (items.get(candidate).text().equals(text)) {
        matches.add(candidate);
      }
    }

    if (matches.isEmpty()) {
      List<@Nullable Object> available = new ArrayList<>();
      Room room = Room.forAHint();

      for (Described.Item item : items) {
        Object shown = Texts.cut(item.text());

        if (available.size() == MAX_AVAILABLE || !room.take(shown)) {
          break;
        }

        available.add(shown);
      }

      throw new ToolException(Code.NOT_FOUND, "no item shows \"" + text + "\"")
          .with(Fields.AVAILABLE, available);
    }

    if (matches.size() > 1) {
      throw new ToolException(
              Code.AMBIGUOUS, matches.size() + " items show \"" + text + "\"; say which by index")
          .with(Fields.MATCH_COUNT, matches.size())
          .with("indices", matches);
    }

    return matches.get(0);
  }

  /** One item of a plugin's as a tool reports it: its position and its text. */
  static Map<String, Object> describeDescribed(List<Described.Item> items, int index) {
    Map<String, Object> json = new LinkedHashMap<>();
    json.put(Fields.INDEX, index);
    json.put(Fields.TEXT, items.get(index).text());

    return json;
  }

  private static final int MAX_AVAILABLE = 50;

  /**
   * Resolves the item a selector addresses within a component.
   *
   * <p>A tree node that isn't in the model yet may still be loading. In that case this expands the
   * deepest node that did match, which is what triggers lazy loading, and throws a {@linkplain
   * ToolException#mayAppear() retryable} {@link Code#NOT_FOUND}.
   */
  static Target locate(UiNode node, ItemSelector selector) throws ToolException {
    Component component = node.component;

    if (component instanceof JTree tree) {
      return inTree(tree, selector);
    }

    if (component instanceof JTable table) {
      Tables.Cell cell = Tables.locate(table, selector);

      Map<String, Object> description = Tables.describe(cell);
      Tables.shown(table, cell.row(), cell.column()).putWholeInto(description, "text");

      // A row with no column named is the whole row, though a click on it goes to its first cell.
      boolean wholeRow = selector.row() != null && selector.column() == null;

      return new Target(
          description,
          true,
          () -> Tables.reveal(table, cell),
          () -> wholeRow ? Tables.rowBounds(table, cell.row()) : Tables.reveal(table, cell),
          () -> Tables.select(table, cell),
          "JTable.changeSelection()");
    }

    Indexed indexed = Indexed.of(component);

    if (indexed != null) {
      int index = indexed.locate(selector);

      return new Target(
          indexed.describe(index),
          indexed.isEnabled(index),
          () -> indexed.reveal(index),
          () -> indexed.select(index),
          indexed.selectVia());
    }

    if (!node.describedItems.isEmpty()) {
      List<Described.Item> items = node.describedItems;
      int index = locateDescribed(items, selector);
      Described.Item item = items.get(index);

      // Where the plugin says the item is, as much of it as lies inside the component. There is no
      // model
      // to choose it through: it is acted on at its place, or not at all.
      Supplier<@Nullable Rectangle> place =
          () -> item.bounds().isEmpty() ? null : new Rectangle(item.bounds());

      return new Target(describeDescribed(items, index), item.enabled(), place, () -> {}, "");
    }

    if (Menus.isContainer(component)) {
      // It has items, and they are not found by a row, an index or a text.
      throw new ToolException(
          Code.INVALID_ARGUMENT,
          "an item of a "
              + node.role
              + " is addressed by path: the captions from the top level down");
    }

    throw new ToolException(Code.UNSUPPORTED, "a " + node.role + " has no addressable items");
  }

  private static Target inTree(JTree tree, ItemSelector selector) throws ToolException {
    List<String> segments = selector.path();

    if (segments == null) {
      throw new ToolException(Code.INVALID_ARGUMENT, "a tree node is addressed by path");
    }

    Trees.Resolution resolution = Trees.resolve(tree, segments);
    TreePath path = resolution.path();

    if (path == null) {
      ToolException notFound = Trees.notFound(tree, segments, resolution);

      if (resolution.deepest() != null) {
        tree.expandPath(resolution.deepest());

        // Said in the failure: a call that ends here has changed what the tree shows.
        notFound
            .with(Fields.EXPANDED, Trees.cut(Trees.texts(tree, resolution.deepest())))
            .mayAppear();
      }

      throw notFound;
    }

    Map<String, Object> description = new LinkedHashMap<>();
    description.put(Fields.PATH, Trees.cut(Trees.texts(tree, path)));

    return new Target(
        description,
        true,
        () -> Trees.reveal(tree, path),
        () -> Trees.select(tree, path),
        "JTree.setSelectionPath()");
  }
}
