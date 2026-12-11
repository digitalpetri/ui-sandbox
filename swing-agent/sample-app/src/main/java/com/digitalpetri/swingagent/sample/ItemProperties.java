package com.digitalpetri.swingagent.sample;

import java.util.ArrayList;
import java.util.List;
import java.util.function.BiFunction;
import java.util.function.Consumer;
import java.util.function.Function;
import javax.swing.table.AbstractTableModel;
import org.jspecify.annotations.Nullable;

/**
 * One item as a two-column property table: the key on the left, its value on the right.
 *
 * <p>The key {@code Enabled} appears twice, once for the item and once for its alarm, as keys do in
 * a grouped property table. Switching identifiers on adds a row above all the others, which moves
 * every property down by one. Both are here so that a caller that addresses a row by its position
 * has something to get wrong.
 */
final class ItemProperties extends AbstractTableModel {

  private static final List<String> COLUMNS = List.of("Property", "Value");

  private static final int KEY_COLUMN = 0;
  private static final int VALUE_COLUMN = 1;

  /** The rows, in the order the table shows them. A row without an edit is read-only. */
  private enum Property {
    ID("Id", Item::id, null),
    NAME("Name", Item::name, Property::rename),
    TYPE("Type", Item::type, Property::retype),
    VALUE("Value", Item::value, Item::withValue),
    ENABLED(
        "Enabled",
        item -> String.valueOf(item.enabled()),
        (item, text) -> item.withEnabled(flag(text))),
    ALARM("Alarm", item -> "", null),
    ALARM_ENABLED(
        "Enabled",
        item -> String.valueOf(item.alarm().enabled()),
        (item, text) -> item.withAlarm(new Item.Alarm(flag(text), item.alarm().limit()))),
    ALARM_LIMIT(
        "Limit",
        item -> item.alarm().limit(),
        (item, text) -> item.withAlarm(new Item.Alarm(item.alarm().enabled(), text)));

    private final String key;
    private final Function<Item, String> value;
    private final @Nullable BiFunction<Item, String, Item> edit;

    Property(
        String key, Function<Item, String> value, @Nullable BiFunction<Item, String, Item> edit) {
      this.key = key;
      this.value = value;
      this.edit = edit;
    }

    private static Item rename(Item item, String name) {
      if (name.isBlank()) {
        throw new IllegalArgumentException("Name is required");
      }

      return item.withName(name);
    }

    private static Item retype(Item item, String type) {
      if (!Item.TYPES.contains(type)) {
        throw new IllegalArgumentException("Type must be one of " + String.join(", ", Item.TYPES));
      }

      return item.withType(type);
    }

    private static boolean flag(String text) {
      if (!text.equals("true") && !text.equals("false")) {
        throw new IllegalArgumentException("Enabled must be true or false");
      }

      return Boolean.parseBoolean(text);
    }
  }

  private final Inventory inventory;
  private final Consumer<String> report;

  private int shown = -1;
  private boolean identifiersShown;

  /**
   * @param inventory where the item lives.
   * @param report told what an edit did, or why it was turned down.
   */
  ItemProperties(Inventory inventory, Consumer<String> report) {
    this.inventory = inventory;
    this.report = report;

    inventory.addTableModelListener(event -> {
      if (shown >= inventory.getRowCount()) {
        shown = -1;
      }

      fireTableDataChanged();
    });
  }

  /** Shows the item in a row of the inventory; a negative row shows nothing. */
  void show(int inventoryRow) {
    shown = inventoryRow < inventory.getRowCount() ? inventoryRow : -1;

    fireTableDataChanged();
  }

  void setIdentifiersShown(boolean identifiersShown) {
    this.identifiersShown = identifiersShown;

    fireTableDataChanged();
  }

  private List<Property> rows() {
    if (shown < 0) {
      return List.of();
    }

    List<Property> rows = new ArrayList<>(List.of(Property.values()));

    if (!identifiersShown) {
      rows.remove(Property.ID);
    }

    return rows;
  }

  @Override
  public int getRowCount() {
    return rows().size();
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
    Property property = rows().get(row);

    return column == KEY_COLUMN ? property.key : property.value.apply(inventory.item(shown));
  }

  @Override
  public boolean isCellEditable(int row, int column) {
    return column == VALUE_COLUMN && rows().get(row).edit != null;
  }

  @Override
  public void setValueAt(Object value, int row, int column) {
    Property property = rows().get(row);
    Item item = inventory.item(shown);

    if (column != VALUE_COLUMN || property.edit == null) {
      return;
    }

    try {
      Item edited = property.edit.apply(item, String.valueOf(value).trim());

      if (!edited.equals(item)) {
        inventory.replace(shown, edited);
        report.accept("Changed " + property.key + " of " + edited.name());
      }
    } catch (IllegalArgumentException e) {
      report.accept(e.getMessage());
    }
  }
}
