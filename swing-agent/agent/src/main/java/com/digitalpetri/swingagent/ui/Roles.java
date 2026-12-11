package com.digitalpetri.swingagent.ui;

import java.awt.Component;
import java.awt.Container;
import java.awt.Dialog;
import java.awt.Frame;
import java.awt.Window;
import java.util.Set;
import javax.swing.AbstractButton;
import javax.swing.Box;
import javax.swing.CellRendererPane;
import javax.swing.JCheckBox;
import javax.swing.JCheckBoxMenuItem;
import javax.swing.JColorChooser;
import javax.swing.JComboBox;
import javax.swing.JEditorPane;
import javax.swing.JFileChooser;
import javax.swing.JInternalFrame;
import javax.swing.JLabel;
import javax.swing.JList;
import javax.swing.JMenu;
import javax.swing.JMenuBar;
import javax.swing.JMenuItem;
import javax.swing.JOptionPane;
import javax.swing.JPasswordField;
import javax.swing.JPopupMenu;
import javax.swing.JProgressBar;
import javax.swing.JRadioButton;
import javax.swing.JRadioButtonMenuItem;
import javax.swing.JScrollBar;
import javax.swing.JSeparator;
import javax.swing.JSlider;
import javax.swing.JSpinner;
import javax.swing.JTabbedPane;
import javax.swing.JTable;
import javax.swing.JTextArea;
import javax.swing.JToggleButton;
import javax.swing.JToolBar;
import javax.swing.JToolTip;
import javax.swing.JTree;
import javax.swing.plaf.basic.BasicSplitPaneDivider;
import javax.swing.table.JTableHeader;
import javax.swing.text.JTextComponent;

/** Maps a component to the role it plays for a user. */
final class Roles {

  /**
   * A container that only arranges other components. The snapshot drops it unless it has a name or
   * a title.
   */
  static final String PANEL = "panel";

  /**
   * A leaf the agent can't see into: a custom-painted component, a canvas, an embedded native view.
   */
  static final String CUSTOM = "custom";

  /** A caption. The snapshot drops one that shows nothing. */
  static final String LABEL = "label";

  private Roles() {}

  /**
   * Every role there is: the contract's list. A plugin's describer may give one of these and no
   * other.
   */
  static final Set<String> ALL =
      Set.of(
          "frame",
          "dialog",
          "window",
          "button",
          "checkbox",
          "radio",
          "togglebutton",
          "menubar",
          "menu",
          "menuitem",
          "checkmenuitem",
          "radiomenuitem",
          "popupmenu",
          "textfield",
          "passwordfield",
          "textarea",
          "editor",
          "combobox",
          "list",
          "tree",
          "table",
          "tableheader",
          "tabs",
          "label",
          "spinner",
          "slider",
          "progressbar",
          "toolbar",
          "internalframe",
          "optionpane",
          "filechooser",
          "colorchooser",
          "panel",
          "custom");

  static String of(Component c) {
    if (c instanceof Window) {
      return c instanceof Frame ? "frame" : c instanceof Dialog ? "dialog" : "window";
    }
    if (c instanceof JInternalFrame) {
      return "internalframe";
    }

    if (c instanceof JMenuBar bar) {
      // Docking frameworks build their tool bars on JMenuBar. Only the one a root pane installs is
      // a menu bar.
      return Menus.isMenuBarOfItsWindow(bar) ? "menubar" : "toolbar";
    }
    if (c instanceof JPopupMenu) {
      return "popupmenu";
    }
    if (c instanceof JMenu) {
      return "menu";
    }
    if (c instanceof JCheckBoxMenuItem) {
      return "checkmenuitem";
    }
    if (c instanceof JRadioButtonMenuItem) {
      return "radiomenuitem";
    }
    if (c instanceof JMenuItem) {
      return "menuitem";
    }

    if (c instanceof JCheckBox || c instanceof java.awt.Checkbox) {
      return "checkbox";
    }
    if (c instanceof JRadioButton) {
      return "radio";
    }
    if (c instanceof JToggleButton) {
      return "togglebutton";
    }
    if (c instanceof AbstractButton || c instanceof java.awt.Button) {
      return "button";
    }

    if (c instanceof JComboBox || c instanceof java.awt.Choice) {
      return "combobox";
    }
    if (c instanceof JList || c instanceof java.awt.List) {
      return "list";
    }
    if (c instanceof JTree) {
      return "tree";
    }
    if (c instanceof JTable) {
      return "table";
    }
    if (c instanceof JTableHeader) {
      return "tableheader";
    }
    if (c instanceof JTabbedPane) {
      return "tabs";
    }

    if (c instanceof JPasswordField) {
      return "passwordfield";
    }
    if (c instanceof JTextArea || c instanceof java.awt.TextArea) {
      return "textarea";
    }
    if (c instanceof JEditorPane) {
      return "editor";
    }
    if (c instanceof JTextComponent || c instanceof java.awt.TextComponent) {
      return "textfield";
    }

    if (c instanceof JLabel || c instanceof java.awt.Label) {
      return LABEL;
    }
    if (c instanceof JSpinner) {
      return "spinner";
    }
    if (c instanceof JSlider) {
      return "slider";
    }
    if (c instanceof JProgressBar) {
      return "progressbar";
    }

    if (c instanceof JToolBar) {
      return "toolbar";
    }
    if (c instanceof JOptionPane) {
      return "optionpane";
    }
    if (c instanceof JFileChooser) {
      return "filechooser";
    }
    if (c instanceof JColorChooser) {
      return "colorchooser";
    }

    return isArrangement(c) ? PANEL : CUSTOM;
  }

  /**
   * Components that carry nothing a caller would act on; the snapshot skips them and everything
   * beneath them.
   */
  static boolean isNoise(Component c) {
    return c instanceof JScrollBar
        || c instanceof JSeparator
        || c instanceof Box.Filler
        || c instanceof CellRendererPane
        || c instanceof JToolTip
        || c instanceof BasicSplitPaneDivider;
  }

  /**
   * True for containers that lay out children, and for empty JDK containers. An application's own
   * leaf class is not an arrangement: with no children to show for itself, it paints its own
   * content.
   */
  private static boolean isArrangement(Component c) {
    if (!(c instanceof Container container)) {
      return false;
    }

    for (Component child : container.getComponents()) {
      if (child.isVisible()) {
        return true;
      }
    }

    String className = c.getClass().getName();

    return className.startsWith("javax.swing.") || className.startsWith("java.awt.");
  }
}
