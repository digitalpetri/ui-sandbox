package com.digitalpetri.swingagent.ui;

import com.digitalpetri.swingagent.protocol.Fields;
import java.awt.Component;
import java.awt.Dialog;
import java.awt.KeyboardFocusManager;
import java.awt.Point;
import java.awt.Rectangle;
import java.awt.Window;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Supplier;
import javax.accessibility.AccessibleContext;
import javax.accessibility.AccessibleRole;
import javax.swing.AbstractButton;
import javax.swing.JCheckBoxMenuItem;
import javax.swing.JList;
import javax.swing.JMenu;
import javax.swing.JRadioButtonMenuItem;
import javax.swing.JTable;
import javax.swing.JToggleButton;
import javax.swing.JTree;
import javax.swing.JViewport;
import javax.swing.SwingUtilities;
import javax.swing.text.JTextComponent;
import org.jspecify.annotations.Nullable;

/**
 * One component in a snapshot, with what a caller needs to recognize and address it.
 *
 * <p>Everything is read from the application's own component, which may be of the application's own
 * class and may fail when asked. Whatever fails is left out and noted under {@link #error}: one
 * component must never stop the agent from describing the rest.
 */
final class UiNode {

  /**
   * Roles that take input but show no caption of their own, so a nearby label is what identifies
   * them.
   */
  private static final Set<String> LABELLED_BY_NEIGHBOR =
      Set.of("textfield", "passwordfield", "textarea", "editor", "combobox", "spinner", "slider");

  final Component component;

  /** The top-level component this one belongs to: its window. A top-level component is its own. */
  final Component top;

  final String role;

  /** Assigned once the snapshot decides to keep the node; pruned components never get one. */
  @Nullable String ref;

  /** The name a developer gave the component, or null. Never a generated one. */
  final @Nullable String name;

  final @Nullable String accessibleName;

  /**
   * The text the component shows; null if it shows none, and always null if the screen masks it.
   */
  final @Nullable String text;

  /** Whether a plugin's describer supplied {@link #text} (non-blank, and not masked). */
  final boolean textDescribed;

  /**
   * What a plugin says the component shows besides its text, such as a color; null if none says,
   * and always null where the text is masked.
   */
  final @Nullable String state;

  /** The text of an adjacent label, for inputs without an accessible name. */
  final @Nullable String label;

  /** The component's tooltip; null if it has none, and always null where the text is masked. */
  final @Nullable String tooltip;

  /**
   * How many characters the component holds that the screen masks; negative if it masks nothing.
   */
  final int maskedLength;

  /**
   * What a plugin said of the component and the agent took; null if none said anything that could
   * be taken.
   */
  final @Nullable Described described;

  /**
   * The plugin whose describer speaks for the component's class, whether or not it could be asked.
   */
  final @Nullable String describer;

  /** Why that describer is switched off; null if it is on, or there is none. */
  final @Nullable String describerOff;

  /** Whether a plugin says the component masks what it shows. How long that is, nobody knows. */
  final boolean maskedByPlugin;

  /**
   * Whether what the component holds is kept back: its describer could not be asked, and might have
   * said that it is masked.
   */
  final boolean contentWithheld;

  /**
   * The items a plugin described in a component that has none of its own, each cut to the
   * component.
   */
  final List<Described.Item> describedItems;

  /** At most this many items are taken from one description. */
  static final int MAX_DESCRIBED_ITEMS = 1000;

  /** How much of a name or a caption a node prints of itself, where it is printed for a reader. */
  private static final int PRINTED_CHARS = 120;

  /** What could not be read from the component, and why; null if all of it could. */
  @Nullable String error;

  /** The kept nodes directly beneath this one. */
  final List<UiNode> children = new ArrayList<>();

  UiNode(Component component, Component top) {
    this.component = component;
    this.top = top;

    String ownRole = read("role", () -> Roles.of(component), Roles.CUSTOM);

    this.name = read("name", () -> Names.explicit(component), null);
    this.accessibleName = read("accessibleName", () -> Texts.accessibleName(component), null);
    this.maskedLength = read("text", () -> Texts.maskedLength(component), -1);

    // What a plugin says of it. A component the agent itself finds masked is not asked: a describer
    // can add
    // a mask and never lift one.
    Described said =
        maskedLength >= 0 ? null : read("describer", () -> Describers.of(component), null);
    String refused = said != null && said.answered() ? whyRefused(said, component) : null;

    if (said != null && said.error() != null) {
      noteOfPlugin(said.plugin(), "its describer failed: " + said.error());
    }

    if (said != null && refused != null) {
      noteOfPlugin(said.plugin(), refused);
    }

    boolean answered = said != null && said.answered() && refused == null;

    // A blank text, state or label is treated as absent, just as null is.
    String describedText =
        answered && !said.masked()
            ? Texts.clean(Texts.truncate(said.text(), Bounds.VALUE_MAX_CHARS))
            : null;
    String describedState =
        answered && !said.masked()
            ? Texts.clean(Texts.truncate(said.state(), Bounds.VALUE_MAX_CHARS))
            : null;
    String describedLabel = answered && !said.masked() ? Texts.clean(said.label()) : null;

    // Taken only where it says something: a description that leaves everything out, or gives only
    // blank text, state or label, changes nothing, and the node does not then say that a plugin
    // described it.
    boolean taken =
        answered
            && (said.masked()
                || describedText != null
                || describedState != null
                || describedLabel != null
                || said.role() != null
                || !said.items().isEmpty());

    this.describer = said != null ? said.plugin() : null;
    this.describerOff = said != null ? said.off() : null;
    this.described = taken ? said : null;
    this.maskedByPlugin = taken && said.masked();

    // A describer that can't be asked might have said that the content is masked, so the content is
    // kept
    // back. A caption is what the component is known by and is no content.
    this.contentWithheld = said != null && !answered && holdsContent(component);

    // A description that says "masked" gives a mask and nothing else.
    Described used = taken && !said.masked() ? said : null;

    this.role = used != null && used.role() != null ? used.role() : ownRole;

    String ownText =
        maskedLength >= 0 || maskedByPlugin || contentWithheld
            ? null
            : read("text", () -> Texts.visible(component), null);

    this.text = describedText != null ? describedText : ownText;
    this.textDescribed = describedText != null;
    this.state = describedState;

    // A tooltip may repeat what the component holds, as a field that shows its value on hover
    // does. So it is kept back wherever the text is: from the node, and from a query by label.
    this.tooltip =
        maskedLength >= 0 || maskedByPlugin || contentWithheld
            ? null
            : read("tooltip", () -> Texts.tooltip(component), null);

    String ownLabel =
        accessibleName == null && LABELLED_BY_NEIGHBOR.contains(ownRole)
            ? read("label", () -> Labels.adjacent(component), null)
            : null;

    this.label = describedLabel != null ? describedLabel : ownLabel;
    this.describedItems = used != null ? cutToTheComponent(used.items(), component) : List.of();
  }

  /** Why what a describer said of a component is not taken, or null if it is. */
  private static @Nullable String whyRefused(Described said, Component component) {
    if (said.role() != null && !Roles.ALL.contains(said.role())) {
      return "its describer gave the role \""
          + Texts.truncate(said.role(), 40)
          + "\", which is no role";
    }

    if (said.items().size() > MAX_DESCRIBED_ITEMS) {
      return "its describer gave "
          + said.items().size()
          + " items; at most "
          + MAX_DESCRIBED_ITEMS
          + " are taken";
    }

    if (!said.items().isEmpty() && Items.hasItemsOfItsOwn(component)) {
      return "its describer gave items for a component that has its own";
    }

    for (Described.Item item : said.items()) {
      if (item.text() == null || item.text().isBlank() || item.bounds() == null) {
        return "its describer gave an item with no text or no place";
      }
    }

    return null;
  }

  /**
   * Whether a component holds content, such as a text field's, where another has only a caption.
   */
  private static boolean holdsContent(Component component) {
    return component instanceof JTextComponent || component instanceof java.awt.TextComponent;
  }

  /**
   * The items as the agent takes them: each cut to the part of it that lies inside the component.
   * An item that lies wholly outside keeps its place in the list, with no bounds: it can be read
   * and can't be acted on.
   */
  private static List<Described.Item> cutToTheComponent(
      List<Described.Item> items, Component component) {
    Rectangle whole = new Rectangle(component.getSize());
    List<Described.Item> cut = new ArrayList<>(items.size());

    for (Described.Item item : items) {
      cut.add(
          new Described.Item(
              Texts.truncate(item.text(), Bounds.VALUE_MAX_CHARS),
              whole.intersection(item.bounds()),
              item.enabled(),
              item.selected()));
    }

    return cut;
  }

  /** Records that what a plugin said of the component was not taken, and why. */
  private void noteOfPlugin(String plugin, String what) {
    String entry = "plugin " + plugin + ": " + what;

    error = error == null ? entry : error + "; " + entry;
  }

  /**
   * Reads one thing from the component. A component that fails is noted and the fallback stands in.
   */
  private <T extends @Nullable Object> T read(String what, Supplier<T> reader, T fallback) {
    try {
      return reader.get();
    } catch (RuntimeException | Error e) {
      Faults.unlessTheJvms(e);

      note(what, e);

      return fallback;
    }
  }

  /** Records that part of the component could not be read. */
  void note(String what, Throwable failure) {
    String entry = what + ": " + failure;

    error = error == null ? entry : error + "; " + entry;
  }

  /** True if the node says nothing about itself, so no query but a bare role could find it. */
  boolean isAnonymous() {
    return name == null
        && accessibleName == null
        && text == null
        && state == null
        && label == null
        && tooltip == null;
  }

  /** The window that holds the component; the component itself if it is one. */
  @Nullable Window window() {
    return component instanceof Window window
        ? window
        : SwingUtilities.getWindowAncestor(component);
  }

  /** Where the component is on screen. */
  Rectangle boundsOnScreen() {
    if (isEmptyInItsScrollPane(component)) {
      // With nothing in it, it has no height of its own. It is where its rows would be: in its
      // viewport.
      Component viewport = component.getParent();

      Point origin = new Point(0, 0);
      SwingUtilities.convertPointToScreen(origin, viewport);

      return new Rectangle(origin, viewport.getSize());
    }

    return onScreen(new Rectangle(component.getSize()));
  }

  /**
   * Whether a component is a tree, a table or a list with nothing in it, in a scroll pane that
   * shows. Such a component has no area, and is kept all the same: a caller has to tell an empty
   * table from a missing one.
   */
  static boolean isEmptyInItsScrollPane(Component component) {
    boolean holdsRows =
        component instanceof JTree || component instanceof JTable || component instanceof JList;
    boolean hasNoArea = component.getWidth() <= 0 || component.getHeight() <= 0;

    return holdsRows
        && hasNoArea
        && component.getParent() instanceof JViewport viewport
        && viewport.getWidth() > 0
        && viewport.getHeight() > 0;
  }

  /** Where a rectangle given in the component's own coordinates is on screen. */
  Rectangle onScreen(Rectangle within) {
    Point origin = new Point(within.x, within.y);
    SwingUtilities.convertPointToScreen(origin, component);

    return new Rectangle(origin, within.getSize());
  }

  /** The node as JSON, without its children and without the contents of a tree, table or list. */
  Map<String, Object> describe() {
    Map<String, Object> json = new LinkedHashMap<>();

    json.put(Fields.REF, ref);
    json.put(Fields.ROLE, role);

    // Each text as an answer carries it: one longer than a text may be is cut, and says so.
    putIfPresent(json, "name", Texts.cut(name));

    if (maskedLength >= 0) {
      // Where the text would be: that the screen masks it and how long it is. Never the text.
      json.put(Fields.TEXT, Shown.masked(maskedLength).json());
    } else if (maskedByPlugin) {
      json.put(Fields.TEXT, Shown.maskedByPlugin().json());
    } else {
      putIfPresent(json, "text", Texts.cut(text));
    }

    putIfPresent(json, Fields.STATE, Texts.cut(state));

    if (accessibleName != null && !accessibleName.equals(text)) {
      json.put(Fields.ACCESSIBLE_NAME, Texts.cut(accessibleName));
    }

    putIfPresent(json, "label", Texts.cut(label));

    // A tooltip often says what the text does not, such as a fault's detail. One that only repeats
    // the text or the accessible name is left out, as an accessible name that repeats the text is.
    if (tooltip != null && !tooltip.equals(text) && !tooltip.equals(accessibleName)) {
      json.put(Fields.TOOLTIP, Texts.cut(tooltip));
    }

    if (role.equals(Roles.CUSTOM)) {
      json.put(Fields.CLASS, component.getClass().getName());
    }

    // Which plugin said what the fields above hold, so that a caller knows where it is from.
    if (described != null) {
      json.put("describedBy", described.plugin());
    }

    // A describer that was switched off: the fields above are the agent's own, and this says why
    // the text a caller found the component by is gone.
    if (describer != null && describerOff != null) {
      json.put(
          Fields.DESCRIBER,
          Map.of(Fields.PLUGIN, describer, Fields.OFF, Texts.truncate(describerOff, 200)));
    }

    try {
      Rectangle bounds = boundsOnScreen();
      json.put(Fields.BOUNDS, List.of(bounds.x, bounds.y, bounds.width, bounds.height));

      describeState(json);
    } catch (RuntimeException | Error e) {
      Faults.unlessTheJvms(e);

      note("state", e);
    }

    // What a component threw may say anything at any length. An answer carries the start of it.
    putIfPresent(json, "error", Texts.truncate(error, Bounds.TEXT_MAX_CHARS));

    return json;
  }

  /**
   * State that is reported only when it departs from the default: enabled, unselected, editable,
   * unfocused.
   */
  private void describeState(Map<String, Object> json) {
    if (!component.isEnabled()) {
      json.put(Fields.ENABLED, false);
    }

    Boolean selected = selected();

    if (selected != null) {
      json.put(Fields.SELECTED, selected);
    }

    if (component instanceof JTextComponent textComponent && !textComponent.isEditable()) {
      json.put(Fields.EDITABLE, false);
    }

    if (KeyboardFocusManager.getCurrentKeyboardFocusManager().getFocusOwner() == component) {
      json.put("focused", true);
    }

    if (component instanceof Window window && window.isActive()) {
      json.put("active", true);
    }

    if (component instanceof Dialog dialog && dialog.isModal()) {
      json.put("modal", true);
    }
  }

  /** Whether a toggle is on; null for components that don't toggle. */
  private @Nullable Boolean selected() {
    if (component instanceof JToggleButton toggle) {
      return toggle.isSelected();
    }
    if (component instanceof JCheckBoxMenuItem item) {
      return item.isSelected();
    }
    if (component instanceof JRadioButtonMenuItem item) {
      return item.isSelected();
    }
    if (component instanceof AbstractButton button
        && !(component instanceof JMenu)
        && saysItToggles(button)) {
      return button.isSelected();
    }
    if (component instanceof java.awt.Checkbox checkbox) {
      return checkbox.getState();
    }

    return null;
  }

  /**
   * Whether a button that is no {@link JToggleButton} says it is one, by its accessible role. Some
   * toolkits' toggle button is a button of the toolkit's own with a model of its own, and says so.
   * Its role stays {@code button}, which callers find it by. A button whose accessible context
   * fails says nothing, and is no toggle: the rest of its state reads.
   *
   * <p>A menu that says it toggles is asked nothing: a toolkit's toggle split button is one, whose
   * {@code isSelected} is whether its menu is open, and whose toggle's state is a method of the
   * toolkit's own, which the agent does not call.
   */
  private static boolean saysItToggles(AbstractButton button) {
    try {
      AccessibleContext context = button.getAccessibleContext();

      return context != null && AccessibleRole.TOGGLE_BUTTON.equals(context.getAccessibleRole());
    } catch (RuntimeException | Error e) {
      Faults.unlessTheJvms(e);

      return false;
    }
  }

  /** A short form for a reader, such as {@code button#save "Save" (c12)}. */
  @Override
  public String toString() {
    String caption = text != null ? text : accessibleName != null ? accessibleName : label;

    StringBuilder description = new StringBuilder(role);

    // Printed for a reader, who needs enough of a name or a caption to know the component by.
    if (name != null) {
      description.append('#').append(Texts.truncate(name, PRINTED_CHARS));
    }

    if (caption != null) {
      description.append(" \"").append(Texts.truncate(caption, PRINTED_CHARS)).append('"');
    }

    return description.append(" (").append(ref).append(')').toString();
  }

  private static void putIfPresent(Map<String, Object> json, String key, @Nullable Object value) {
    if (value != null) {
      json.put(key, value);
    }
  }
}
