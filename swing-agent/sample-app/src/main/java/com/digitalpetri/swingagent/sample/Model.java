package com.digitalpetri.swingagent.sample;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

/**
 * The application without its window: the items, the plant and the journal, and what a person can
 * do to them whichever face they do it on.
 *
 * <p>Every change to the items or the plant is passed on at once, whole: to {@link #published()},
 * where threads other than the event dispatch thread read it, and to whoever asked with {@link
 * #onChange}. So the window, the page, the data file and a viewer never disagree for longer than it
 * takes to tell them.
 *
 * <p>Confined to the event dispatch thread, but for what {@link #published()} returns.
 */
final class Model {

  /** How many gestures the application remembers. */
  static final int MAX_GESTURES = 50;

  private final Inventory inventory = new Inventory();
  private final Plant plant = new Plant();
  private final Journal journal = new Journal();

  /**
   * What was done with the pointer, oldest first. Before the published state, which is made of it.
   */
  private final List<Gesture> gestures = new ArrayList<>();

  private final Published published = new Published(state());

  private final List<Consumer<Published.State>> listeners = new ArrayList<>();

  Model() {
    inventory.addTableModelListener(event -> changed());

    plant.onChange(this::changed);
    plant.onTick(() -> published.tick(plant.clock()));
  }

  Inventory inventory() {
    return inventory;
  }

  Plant plant() {
    return plant;
  }

  Journal journal() {
    return journal;
  }

  /** The latest state and the clock, for any thread. */
  Published published() {
    return published;
  }

  /** What the application holds now. */
  Published.State state() {
    return new Published.State(inventory.items(), plant.setpoint(), plant.isValveOpen(), gestures);
  }

  /**
   * Calls {@code listener} with each new state, on the event dispatch thread, before anything else
   * happens.
   */
  void onChange(Consumer<Published.State> listener) {
    listeners.add(listener);
  }

  /** Writes the state to a file now, and again after every change. */
  void keepUpToDate(InventoryFile file) {
    Consumer<Published.State> write =
        state -> {
          try {
            file.write(state);
          } catch (IOException e) {
            System.err.println("[sample-app] could not write " + file.path() + ": " + e);
          }
        };

    onChange(write);

    write.accept(state());
  }

  /**
   * Adds an item, as the form in the window does.
   *
   * @throws IllegalArgumentException if the item has no name, or a type there is not. Nothing is
   *     added.
   */
  Item addItem(String name, String type, String value, boolean enabled) {
    if (name.isBlank()) {
      throw new IllegalArgumentException("Name is required");
    }

    if (!Item.TYPES.contains(type)) {
      throw new IllegalArgumentException("Type must be one of " + String.join(", ", Item.TYPES));
    }

    Item item = inventory.add(name.trim(), type, value.trim(), enabled);

    journal.record("Added " + item.name() + (enabled ? "" : " (disabled)"));

    return item;
  }

  /**
   * Deletes the item with an identifier.
   *
   * @return whether there was such an item.
   */
  boolean deleteItem(String id) {
    for (int row = 0; row < inventory.getRowCount(); row++) {
      if (inventory.item(row).id().equals(id)) {
        journal.record("Deleted " + inventory.item(row).name());
        inventory.remove(row);

        return true;
      }
    }

    return false;
  }

  /**
   * Writes the setpoint as a person typed it.
   *
   * @throws IllegalArgumentException if it is no number. The setpoint stays as it was.
   */
  void writeSetpoint(String typed) {
    plant.setSetpoint(typed);

    journal.record("Setpoint " + plant.setpoint());
  }

  /** Opens the valve if it is closed, and closes it if it is open. */
  void turnValve() {
    plant.turnValve();

    journal.record(plant.isValveOpen() ? "Valve opened" : "Valve closed");
  }

  /**
   * Takes note of something done with the pointer, so that the data file says it. Only so many are
   * kept, the latest ones: a page that is scrolled all day would otherwise fill the file.
   *
   * @throws IllegalArgumentException if the kind is none the application knows.
   */
  void gesture(String kind, String what, String where) {
    if (!Gesture.KINDS.contains(kind)) {
      throw new IllegalArgumentException("Kind must be one of " + String.join(", ", Gesture.KINDS));
    }

    gestures.add(new Gesture(kind, what, where));

    while (gestures.size() > MAX_GESTURES) {
      gestures.remove(0);
    }

    journal.record("Gesture " + kind + " " + what + " on " + where);

    changed();
  }

  private void changed() {
    Published.State state = state();

    published.publish(state);

    listeners.forEach(listener -> listener.accept(state));
  }
}
