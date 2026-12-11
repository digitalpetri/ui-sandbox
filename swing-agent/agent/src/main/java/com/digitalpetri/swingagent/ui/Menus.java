package com.digitalpetri.swingagent.ui;

import com.digitalpetri.swingagent.protocol.Fields;
import com.digitalpetri.swingagent.ui.ToolException.Code;
import java.awt.Component;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import javax.swing.JCheckBoxMenuItem;
import javax.swing.JMenu;
import javax.swing.JMenuBar;
import javax.swing.JMenuItem;
import javax.swing.JPopupMenu;
import javax.swing.JRadioButtonMenuItem;
import javax.swing.JRootPane;
import javax.swing.MenuElement;
import javax.swing.SwingUtilities;
import org.jspecify.annotations.Nullable;

/** Finds menu items by their captions, whether or not their menus are open. */
final class Menus {

  private Menus() {}

  /** True for the components a menu path can start from: a menu bar, a menu, a popup menu. */
  static boolean isContainer(Component component) {
    return component instanceof JMenuBar
        || component instanceof JPopupMenu
        || component instanceof JMenu;
  }

  static boolean isMenuBarOfItsWindow(JMenuBar bar) {
    JRootPane rootPane = SwingUtilities.getRootPane(bar);

    return rootPane != null && rootPane.getJMenuBar() == bar;
  }

  /** The captions directly under a menu bar, a menu or a popup menu. */
  static List<@Nullable String> captions(MenuElement container) {
    return items(container).stream().map(Menus::caption).toList();
  }

  /**
   * What a menu holds, without opening it: the items under {@code container}, or under the submenu
   * a path leads to, as far as there is room. A path that ends at a plain item describes that item
   * alone. Items that end before {@code limit} of them for want of room say so with {@code
   * truncated}.
   */
  static Map<String, Object> read(
      MenuElement container, @Nullable List<String> path, int limit, Room room)
      throws ToolException {

    MenuElement element = path != null ? resolve(container, path) : container;

    Map<String, Object> json = new LinkedHashMap<>();

    if (path != null) {
      json.put(Fields.PATH, path);
    }

    if (element instanceof JMenuItem item && !(element instanceof JMenu)) {
      json.putAll(describe(item));

      return json;
    }

    List<JMenuItem> items = items(element);
    List<Map<String, Object>> described = new ArrayList<>();

    json.put(Fields.ITEM_COUNT, items.size());
    json.put(Fields.ITEMS, described);

    for (JMenuItem item : items.subList(0, Math.min(items.size(), limit))) {
      Map<String, Object> one = describe(item);

      if (!room.take(one)) {
        json.put(Fields.TRUNCATED, true);

        break;
      }

      described.add(one);
    }

    return json;
  }

  /** The captions directly under a menu bar, a menu or a popup menu, as an answer lists them. */
  static List<@Nullable Object> reportedCaptions(MenuElement container, Room room) {
    List<@Nullable Object> captions = new ArrayList<>();

    for (JMenuItem item : items(container)) {
      Object caption = Texts.cut(caption(item));

      if (!room.take(caption)) {
        break;
      }

      captions.add(caption);
    }

    return captions;
  }

  private static Map<String, Object> describe(JMenuItem item) {
    Map<String, Object> json = new LinkedHashMap<>();
    json.put(Fields.TEXT, Texts.cut(caption(item)));

    if (item instanceof JMenu) {
      json.put("submenu", true);
    }

    if (item instanceof JCheckBoxMenuItem || item instanceof JRadioButtonMenuItem) {
      json.put(Fields.SELECTED, item.isSelected());
    }

    if (!item.isEnabled()) {
      json.put(Fields.ENABLED, false);
    }

    return json;
  }

  /**
   * Follows captions down from a menu bar, a menu or a popup menu, such as {@code ["File", "Save
   * All"]}.
   *
   * @throws ToolException {@link Code#NOT_FOUND} or {@link Code#AMBIGUOUS}; never a best guess.
   */
  static JMenuItem resolve(MenuElement root, List<String> path) throws ToolException {
    MenuElement current = root;

    for (int depth = 0; depth < path.size(); depth++) {
      String caption = path.get(depth);

      List<JMenuItem> items = items(current);
      List<JMenuItem> matches =
          items.stream().filter(item -> caption.equals(caption(item))).toList();

      if (matches.isEmpty()) {
        throw new ToolException(Code.NOT_FOUND, "no menu item \"" + caption + "\" along " + path)
            .with(Fields.MATCHED, path.subList(0, depth))
            .with(Fields.MISSING, caption)
            .with(Fields.AVAILABLE, reportedCaptions(current, Room.forAHint()));
      }

      if (matches.size() > 1) {
        throw new ToolException(
                Code.AMBIGUOUS, matches.size() + " menu items are captioned \"" + caption + "\"")
            .with(Fields.MATCH_COUNT, matches.size());
      }

      current = matches.get(0);
    }

    return (JMenuItem) current;
  }

  static @Nullable String caption(JMenuItem item) {
    return Texts.clean(item.getText());
  }

  private static List<JMenuItem> items(MenuElement element) {
    // A menu's only sub-element is its popup, and the popup holds the items.
    MenuElement holder = element instanceof JMenu menu ? menu.getPopupMenu() : element;

    List<JMenuItem> items = new ArrayList<>();

    for (MenuElement child : holder.getSubElements()) {
      if (child instanceof JMenuItem item && item.isVisible()) {
        items.add(item);
      }
    }

    return items;
  }
}
