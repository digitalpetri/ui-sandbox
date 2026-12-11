package com.digitalpetri.swingagent.ui;

import com.digitalpetri.swingagent.protocol.Fields;
import com.digitalpetri.swingagent.ui.ToolException.Code;
import java.awt.Component;
import java.awt.Rectangle;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import javax.swing.JComboBox;
import javax.swing.JList;
import javax.swing.JTabbedPane;
import javax.swing.JTable;
import javax.swing.table.JTableHeader;
import javax.swing.table.TableCellRenderer;
import javax.swing.table.TableColumn;
import org.jspecify.annotations.Nullable;

/**
 * A component whose items sit in a row of positions: a list, a combo box, a tabbed pane, a table's
 * header.
 */
abstract class Indexed {

  private static final int MAX_AVAILABLE = 50;

  /** The view of {@code component} as indexed items, or null if it isn't one of these. */
  static @Nullable Indexed of(Component component) {
    if (component instanceof JList<?> list) {
      return new OfList(list);
    }
    if (component instanceof JComboBox<?> combo) {
      return new OfCombo(combo);
    }
    if (component instanceof JTabbedPane tabs) {
      return new OfTabs(tabs);
    }
    if (component instanceof JTableHeader header) {
      return new OfHeader(header);
    }

    return null;
  }

  abstract String noun();

  abstract int count();

  /** What an item shows: its text, or that it is masked. */
  abstract Shown shown(int index);

  /** The text an item shows; null if it shows none or masks it. */
  final @Nullable String text(int index) {
    return shown(index).text();
  }

  abstract List<Integer> selected();

  /**
   * How many items are selected, found without listing them: every item of a long list can be
   * selected.
   */
  int selectedCount() {
    return selected().size();
  }

  abstract boolean isEnabled(int index);

  /**
   * Selects through the component's model, which fires the same listeners a user's choice would.
   */
  abstract void select(int index);

  /**
   * The call {@link #select} makes, for reporting; empty where there is no model to select through.
   */
  abstract String selectVia();

  /**
   * The item's rectangle within the component, after scrolling it into view; null if it has none on
   * screen.
   */
  abstract @Nullable Rectangle reveal(int index);

  /**
   * The item's rectangle within the component where it lies now, with nothing scrolled; null if it
   * has none.
   */
  abstract @Nullable Rectangle place(int index);

  /**
   * The position of the item a selector means.
   *
   * @throws ToolException {@link Code#NOT_FOUND} or {@link Code#AMBIGUOUS}; never a best guess.
   */
  int locate(ItemSelector selector) throws ToolException {
    Integer index = selector.index();

    if (index != null) {
      if (index >= count()) {
        throw new ToolException(
            Code.NOT_FOUND, "no " + noun() + " " + index + "; there are " + count());
      }

      return index;
    }

    String item = selector.item();

    if (item == null) {
      throw new ToolException(
          Code.INVALID_ARGUMENT, "a " + noun() + " is addressed by item or index");
    }

    List<Integer> matches = new ArrayList<>();

    for (int candidate = 0; candidate < count(); candidate++) {
      if (item.equals(text(candidate))) {
        matches.add(candidate);
      }
    }

    if (matches.isEmpty()) {
      throw new ToolException(Code.NOT_FOUND, "no " + noun() + " shows \"" + item + "\"")
          .with(Fields.AVAILABLE, reported(0, MAX_AVAILABLE, Room.forAHint()));
    }

    if (matches.size() > 1) {
      throw new ToolException(
              Code.AMBIGUOUS, matches.size() + " " + noun() + "s show \"" + item + "\"")
          .with(Fields.MATCH_COUNT, matches.size())
          .with("indices", matches);
    }

    return matches.get(0);
  }

  /**
   * A page of items as a tool reports them: each one's text, or that it is masked, as far as there
   * is room. A text longer than a page carries is cut.
   */
  List<@Nullable Object> reported(int offset, int limit, Room room) {
    List<@Nullable Object> items = new ArrayList<>();

    // Counted down from the limit, because offset plus limit can be more than an int holds.
    for (int index = offset; index < count() && items.size() < limit; index++) {
      Object item = shown(index).json();

      if (!room.take(item)) {
        break;
      }

      items.add(item);
    }

    return items;
  }

  /**
   * Adds the item count, a page of items and the selection. If there are items beyond the page,
   * whether it ended at its limit or for want of room, {@code nextOffset} says which item to go on
   * from.
   */
  void describe(Map<String, Object> json, int offset, int limit, Room room) {
    json.put(Fields.ITEM_COUNT, count());

    if (offset > 0) {
      json.put(Fields.OFFSET, offset);
    }

    List<@Nullable Object> items = reported(offset, limit, room);

    json.put(Fields.ITEMS, items);

    // As a long, since the two together can be more than an int holds.
    long next = (long) offset + items.size();

    if (next < count()) {
      json.put(Fields.NEXT_OFFSET, (int) next);
    }

    if (selectedCount() > 0) {
      Tables.putSelection(json, "selectedIndices", selectedCount(), this::selected, room);
    }
  }

  /** One item by itself, with its text in full. */
  Map<String, Object> describe(int index) {
    Map<String, Object> json = new LinkedHashMap<>();
    json.put(Fields.INDEX, index);
    shown(index).putWholeInto(json, "text");

    return json;
  }

  private static final class OfList extends Indexed {

    private final JList<?> list;

    OfList(JList<?> list) {
      this.list = list;
    }

    @Override
    String noun() {
      return "list item";
    }

    @Override
    int count() {
      return list.getModel().getSize();
    }

    @Override
    @SuppressWarnings({"unchecked", "rawtypes"})
    Shown shown(int index) {
      Object value = list.getModel().getElementAt(index);

      try {
        Component renderer =
            ((JList) list)
                .getCellRenderer()
                .getListCellRendererComponent(
                    list, value, index, list.isSelectedIndex(index), false);

        Rectangle bounds = list.getCellBounds(index, index);

        return Texts.shown(renderer, value, bounds != null ? bounds.getSize() : null);
      } catch (RuntimeException | Error e) {
        Faults.unlessTheJvms(e);

        // Not the model's own text in its place: that may be what the renderer was hiding.
        return Shown.failed(e);
      }
    }

    @Override
    List<Integer> selected() {
      List<Integer> indices = new ArrayList<>();

      for (int index : list.getSelectedIndices()) {
        indices.add(index);
      }

      return indices;
    }

    @Override
    int selectedCount() {
      return list.getSelectionModel().getSelectedItemsCount();
    }

    @Override
    boolean isEnabled(int index) {
      return true;
    }

    @Override
    void select(int index) {
      list.setSelectedIndex(index);
      list.ensureIndexIsVisible(index);
    }

    @Override
    String selectVia() {
      return "JList.setSelectedIndex()";
    }

    @Override
    @Nullable Rectangle reveal(int index) {
      list.ensureIndexIsVisible(index);

      return list.getCellBounds(index, index);
    }

    @Override
    @Nullable Rectangle place(int index) {
      return list.getCellBounds(index, index);
    }
  }

  private static final class OfCombo extends Indexed {

    private final JComboBox<?> combo;

    OfCombo(JComboBox<?> combo) {
      this.combo = combo;
    }

    @Override
    String noun() {
      return "combo item";
    }

    @Override
    int count() {
      return combo.getItemCount();
    }

    @Override
    Shown shown(int index) {
      return Texts.shownValue(combo, combo.getItemAt(index), index);
    }

    @Override
    List<Integer> selected() {
      return combo.getSelectedIndex() >= 0 ? List.of(combo.getSelectedIndex()) : List.of();
    }

    @Override
    boolean isEnabled(int index) {
      return true;
    }

    @Override
    void select(int index) {
      combo.setSelectedIndex(index);
    }

    @Override
    String selectVia() {
      return "JComboBox.setSelectedIndex()";
    }

    @Override
    @Nullable Rectangle reveal(int index) {
      // The items only exist on screen while the popup is open.
      return null;
    }

    @Override
    @Nullable Rectangle place(int index) {
      return null;
    }
  }

  private static final class OfTabs extends Indexed {

    private final JTabbedPane tabs;

    OfTabs(JTabbedPane tabs) {
      this.tabs = tabs;
    }

    @Override
    String noun() {
      return "tab";
    }

    @Override
    int count() {
      return tabs.getTabCount();
    }

    @Override
    Shown shown(int index) {
      String title = Texts.clean(tabs.getTitleAt(index));

      // Tabs with a custom tab component often leave the title empty.
      if (title == null && tabs.getTabComponentAt(index) != null) {
        return Texts.shown(tabs.getTabComponentAt(index), null, null);
      }

      return Shown.text(title);
    }

    @Override
    List<Integer> selected() {
      return tabs.getSelectedIndex() >= 0 ? List.of(tabs.getSelectedIndex()) : List.of();
    }

    @Override
    boolean isEnabled(int index) {
      return tabs.isEnabledAt(index);
    }

    @Override
    void select(int index) {
      tabs.setSelectedIndex(index);
    }

    @Override
    String selectVia() {
      return "JTabbedPane.setSelectedIndex()";
    }

    @Override
    @Nullable Rectangle reveal(int index) {
      return tabs.getBoundsAt(index);
    }

    @Override
    @Nullable Rectangle place(int index) {
      return tabs.getBoundsAt(index);
    }
  }

  /**
   * A table's header: its columns, in the order the table shows them, each by what its header cell
   * shows. A column is clicked, as a person clicks it to sort the table, and is never selected: a
   * header has no model to choose one through.
   */
  private static final class OfHeader extends Indexed {

    private final JTableHeader header;

    OfHeader(JTableHeader header) {
      this.header = header;
    }

    @Override
    String noun() {
      return "column";
    }

    @Override
    int count() {
      return header.getColumnModel().getColumnCount();
    }

    /** What the column's header cell shows, through the renderer that draws it. */
    @Override
    Shown shown(int index) {
      TableColumn column = header.getColumnModel().getColumn(index);
      Object value = column.getHeaderValue();

      try {
        TableCellRenderer renderer =
            column.getHeaderRenderer() != null
                ? column.getHeaderRenderer()
                : header.getDefaultRenderer();

        Component drawn =
            renderer.getTableCellRendererComponent(
                header.getTable(), value, false, false, -1, index);

        return Texts.shown(drawn, value, header.getHeaderRect(index).getSize());
      } catch (RuntimeException | Error e) {
        Faults.unlessTheJvms(e);

        return Shown.failed(e);
      }
    }

    @Override
    List<Integer> selected() {
      return List.of();
    }

    @Override
    boolean isEnabled(int index) {
      return header.isEnabled();
    }

    @Override
    void select(int index) {
      throw new IllegalStateException("a table's header has no model to select a column through");
    }

    @Override
    String selectVia() {
      return "";
    }

    /** Scrolls the table so that the column shows, and its header with it. */
    @Override
    @Nullable Rectangle reveal(int index) {
      Rectangle cell = header.getHeaderRect(index);
      JTable table = header.getTable();

      if (table != null) {
        table.scrollRectToVisible(new Rectangle(cell.x, table.getVisibleRect().y, cell.width, 0));
      }

      return header.getHeaderRect(index);
    }

    @Override
    @Nullable Rectangle place(int index) {
      return header.getHeaderRect(index);
    }
  }
}
