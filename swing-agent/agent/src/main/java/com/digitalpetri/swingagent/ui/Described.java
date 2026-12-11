package com.digitalpetri.swingagent.ui;

import java.awt.Rectangle;
import java.util.List;
import org.jspecify.annotations.Nullable;

/**
 * What a plugin said of one component, as the agent's own code holds it. The plugin API is not
 * named here: the agent works without it, and only what loads plugins knows its types.
 *
 * <p>Exactly one of three things is so: the describer was asked and answered, and the fields say
 * what; it threw, and {@code error} says what; or it is switched off, and {@code off} says why.
 *
 * @param plugin the id of the plugin whose describer speaks for the component's class.
 * @param text the text the component shows, or null.
 * @param state what it shows besides its text, such as a color, or null.
 * @param label the label it goes by, or null.
 * @param role its role, or null.
 * @param masked whether it masks what it shows.
 * @param items the items inside it, in the component's own coordinates.
 * @param error what the describer threw, or null.
 * @param off why the describer is switched off, or null.
 */
public record Described(
    String plugin,
    @Nullable String text,
    @Nullable String state,
    @Nullable String label,
    @Nullable String role,
    boolean masked,
    List<Item> items,
    @Nullable String error,
    @Nullable String off) {

  /**
   * One item a plugin described.
   *
   * @param text what it shows.
   * @param bounds where it is within its component. Empty if none of it lies inside the component.
   * @param enabled whether it can be chosen.
   * @param selected whether it is the selected one.
   */
  public record Item(String text, Rectangle bounds, boolean enabled, boolean selected) {}

  public Described {
    items = List.copyOf(items);
  }

  /** A describer that threw. */
  public static Described failed(String plugin, Throwable thrown) {
    return new Described(
        plugin, null, null, null, null, false, List.of(), String.valueOf(thrown), null);
  }

  /** A describer that is switched off. */
  public static Described off(String plugin, String why) {
    return new Described(plugin, null, null, null, null, false, List.of(), null, why);
  }

  /** Whether the describer answered, so that what it said can be taken. */
  boolean answered() {
    return error == null && off == null;
  }
}
