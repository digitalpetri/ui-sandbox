package com.digitalpetri.swingagent.plugin;

import java.awt.Rectangle;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import org.jspecify.annotations.Nullable;

/**
 * What a {@link ComponentDescriber} says of one component. Whatever it leaves out — {@code null},
 * or a blank text, state or label — the agent reads from the component as it does without a plugin.
 *
 * <pre>{@code
 * return Description.builder()
 *         .text(gauge.reading())
 *         .state(gauge.inAlarm() ? "red, flashing" : "green")
 *         .item("Trends", tabs.boundsOf(0))
 *         .item(Description.Item.of("Alarms", tabs.boundsOf(1)).selected(true))
 *         .build();
 * }</pre>
 */
public final class Description {

  private final @Nullable String text;
  private final @Nullable String state;
  private final @Nullable String label;
  private final @Nullable String role;
  private final boolean masked;
  private final List<Item> items;

  private Description(Builder builder) {
    this.text = builder.text;
    this.state = builder.state;
    this.label = builder.label;
    this.role = builder.role;
    this.masked = builder.masked;
    this.items = Collections.unmodifiableList(new ArrayList<>(builder.items));
  }

  /** Starts a description that says nothing yet. */
  public static Builder builder() {
    return new Builder();
  }

  /** The text the component shows, or null. */
  public @Nullable String text() {
    return text;
  }

  /** What the component shows besides its text, such as a color, or null. */
  public @Nullable String state() {
    return state;
  }

  /** The label the component goes by, as a person reading the screen would name it, or null. */
  public @Nullable String label() {
    return label;
  }

  /** The component's role, or null. */
  public @Nullable String role() {
    return role;
  }

  /** Whether the component masks what it shows, as a password field does. */
  public boolean masked() {
    return masked;
  }

  /** The items inside the component, in the order in which a person would count them. */
  public List<Item> items() {
    return items;
  }

  /**
   * One thing inside a component that a person would point at and name: a painted tab, a segment of
   * a bar, a region of a picture.
   */
  public static final class Item {

    private final String text;
    private final Rectangle bounds;
    private final boolean enabled;
    private final boolean selected;

    private Item(String text, Rectangle bounds, boolean enabled, boolean selected) {
      this.text = text;
      this.bounds = new Rectangle(bounds);
      this.enabled = enabled;
      this.selected = selected;
    }

    /**
     * An item that can be chosen and is not the selected one.
     *
     * @param text what the item shows, which is what it is addressed by. Not blank.
     * @param bounds where the item is, in the component's own coordinates: from its top left
     *     corner.
     */
    public static Item of(String text, Rectangle bounds) {
      if (text == null || bounds == null) {
        throw new NullPointerException(text == null ? "text" : "bounds");
      }

      return new Item(text, bounds, true, false);
    }

    /** The same item, enabled or not. An action on an item that is not enabled is refused. */
    public Item enabled(boolean isEnabled) {
      return new Item(text, bounds, isEnabled, selected);
    }

    /** The same item, selected or not. */
    public Item selected(boolean isSelected) {
      return new Item(text, bounds, enabled, isSelected);
    }

    /** What the item shows. */
    public String text() {
      return text;
    }

    /** Where the item is, in the component's own coordinates. */
    public Rectangle bounds() {
      return new Rectangle(bounds);
    }

    /** Whether the item can be chosen. */
    public boolean isEnabled() {
      return enabled;
    }

    /** Whether the item is the selected one, or one of them. */
    public boolean isSelected() {
      return selected;
    }
  }

  /** Builds a {@link Description}. */
  public static final class Builder {

    private @Nullable String text;
    private @Nullable String state;
    private @Nullable String label;
    private @Nullable String role;
    private boolean masked;
    private final List<Item> items = new ArrayList<>();

    private Builder() {}

    /**
     * The text the component shows: the letters it paints, as a person reads them off the screen,
     * and nothing more. What it shows some other way, such as by a color, is its {@link #state
     * state}. The text stands in the node in place of what the agent reads, and a caller finds the
     * component by it and waits until it shows a text. A text longer than the agent reports of any
     * component is cut as the agent cuts its own.
     */
    public Builder text(@Nullable String shown) {
      this.text = shown;

      return this;
    }

    /**
     * What the component shows besides its text, in the few words a person would use: a color, a
     * pulse, a mark, such as {@code "red"} or {@code "amber, pulsing"}. It goes into the node as
     * {@code state}, beside the text and apart from it, so that the text stays the letters the
     * component paints. Leave out what the agent reports for itself, such as whether the component
     * is enabled or selected, and what it carries elsewhere, such as its tooltip. A state is cut as
     * a text is.
     */
    public Builder state(@Nullable String shows) {
      this.state = shows;

      return this;
    }

    /**
     * The label the component goes by. It stands in the node in place of the one the agent finds.
     */
    public Builder label(@Nullable String goesBy) {
      this.label = goesBy;

      return this;
    }

    /**
     * The component's role: one of the roles the agent's contract lists, such as {@code button},
     * {@code tabs} or {@code list}. A role says what the component is to a person. It does not
     * change how the agent acts on it. A description with a role the agent does not have is
     * refused.
     */
    public Builder role(@Nullable String is) {
      this.role = is;

      return this;
    }

    /**
     * Says that the component masks what it shows. The agent then reports that it is masked and
     * nothing of its content, whatever else this description holds. A description can add a mask
     * and never lift one: a component the agent itself finds masked is not asked at all.
     */
    public Builder masked(boolean masks) {
      this.masked = masks;

      return this;
    }

    /**
     * Adds an item at a place in the component. Items are for a component that has none the agent
     * can find: on a table, a list, a tree, a combo box, a tabbed pane or a menu, a description
     * with items is refused. At most 1,000.
     */
    public Builder item(String shown, Rectangle bounds) {
      return item(Item.of(shown, bounds));
    }

    /** Adds an item. */
    public Builder item(Item item) {
      if (item == null) {
        throw new NullPointerException("item");
      }

      items.add(item);

      return this;
    }

    /** The description. */
    public Description build() {
      return new Description(this);
    }
  }
}
