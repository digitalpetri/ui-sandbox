package com.digitalpetri.swingagent.ui;

import java.awt.Component;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;

/** Tells names a developer chose apart from names AWT and Swing make up. */
final class Names {

  /**
   * The names AWT's heavyweight components generate for themselves, such as {@code frame0} and
   * {@code dialog3}. The prefixes are the {@code base} constants of the java.awt component classes.
   */
  private static final Pattern GENERATED =
      Pattern.compile(
          "(frame|dialog|win|panel|canvas|button|checkbox|choice|label|list|scrollbar|scrollpane|text|textfield"
              + "|filedlg)\\d+");

  /**
   * The names Swing's look and feel gives the parts it builds, such as {@code OptionPane.button},
   * {@code ComboBox.arrowButton} and {@code Table.editor}. They say what kind of part it is, not
   * which one.
   */
  private static final Pattern LOOK_AND_FEEL =
      Pattern.compile(
          "(OptionPane|ComboBox|ComboPopup|Spinner|Table|TableHeader|Tree|List|ToolTip|ToolBar|TabbedPane|ScrollBar"
              + "|ScrollPane|SplitPane|InternalFrame|InternalFrameTitlePane|ColorChooser|FileChooser|Slider"
              + "|ProgressBar)\\.[A-Za-z]+");

  /**
   * What string concatenation makes of a missing name. JRootPane names its parts after itself, and
   * its own name is null: {@code null.contentPane}, {@code null.glassPane}.
   */
  private static final String UNNAMED = "null";

  private Names() {}

  /** The component's name if someone set one on purpose; otherwise null. */
  static @Nullable String explicit(Component component) {
    String name = component.getName();

    if (name == null || name.isBlank()) {
      return null;
    }

    if (name.equals(UNNAMED) || name.startsWith(UNNAMED + ".")) {
      return null;
    }

    if (GENERATED.matcher(name).matches() || LOOK_AND_FEEL.matcher(name).matches()) {
      return null;
    }

    return name;
  }
}
