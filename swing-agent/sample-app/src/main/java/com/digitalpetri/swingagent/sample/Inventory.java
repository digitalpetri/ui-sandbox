package com.digitalpetri.swingagent.sample;

import java.util.ArrayList;
import java.util.List;
import javax.swing.table.AbstractTableModel;

/**
 * The application's data: its items, in order, as the model of the items table.
 *
 * <p>Every change fires the narrowest table event that describes it, so that the table keeps its
 * selection when a row is edited in place. Confined to the event dispatch thread.
 */
final class Inventory extends AbstractTableModel {

  private static final List<String> COLUMNS = List.of("Name", "Type", "Value");

  private final List<Item> items = new ArrayList<>();

  private int nextId = 1;

  /** The items as they are now. The list does not follow later changes. */
  List<Item> items() {
    return List.copyOf(items);
  }

  Item item(int row) {
    return items.get(row);
  }

  /** Appends a new item and returns it. */
  Item add(String name, String type, String value, boolean enabled) {
    Item item = new Item("item-" + nextId++, name, type, value, enabled, Item.Alarm.OFF);

    items.add(item);
    fireTableRowsInserted(items.size() - 1, items.size() - 1);

    return item;
  }

  void remove(int row) {
    items.remove(row);
    fireTableRowsDeleted(row, row);
  }

  void replace(int row, Item item) {
    items.set(row, item);
    fireTableRowsUpdated(row, row);
  }

  @Override
  public int getRowCount() {
    return items.size();
  }

  @Override
  public int getColumnCount() {
    return COLUMNS.size();
  }

  @Override
  public String getColumnName(int column) {
    return COLUMNS.get(column);
  }

  @Override
  public Object getValueAt(int row, int column) {
    Item item = items.get(row);

    return switch (column) {
      case 0 -> item.name();
      case 1 -> item.type();
      default -> item.value();
    };
  }
}
