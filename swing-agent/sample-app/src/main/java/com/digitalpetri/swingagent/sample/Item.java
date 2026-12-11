package com.digitalpetri.swingagent.sample;

import java.util.List;

/**
 * One entry in the inventory.
 *
 * @param id assigned by the application. The UI shows it only when identifiers are switched on.
 * @param name what the user calls the item.
 * @param type one of {@link #TYPES}.
 * @param value the item's value, as the user typed it.
 * @param enabled whether the item is in use.
 * @param alarm when the item raises an alarm.
 */
record Item(String id, String name, String type, String value, boolean enabled, Alarm alarm) {

  /** The types an item can have, in the order the form offers them. */
  static final List<String> TYPES = List.of("Analog", "Digital", "Text");

  /**
   * When an item raises an alarm.
   *
   * @param enabled whether the alarm is armed.
   * @param limit the value beyond which it is raised.
   */
  record Alarm(boolean enabled, String limit) {

    /** What a new item starts with. */
    static final Alarm OFF = new Alarm(false, "");
  }

  Item withName(String name) {
    return new Item(id, name, type, value, enabled, alarm);
  }

  Item withType(String type) {
    return new Item(id, name, type, value, enabled, alarm);
  }

  Item withValue(String value) {
    return new Item(id, name, type, value, enabled, alarm);
  }

  Item withEnabled(boolean enabled) {
    return new Item(id, name, type, value, enabled, alarm);
  }

  Item withAlarm(Alarm alarm) {
    return new Item(id, name, type, value, enabled, alarm);
  }
}
