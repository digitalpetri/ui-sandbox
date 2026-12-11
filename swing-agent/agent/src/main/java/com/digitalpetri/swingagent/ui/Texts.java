package com.digitalpetri.swingagent.ui;

import com.digitalpetri.swingagent.protocol.Fields;
import java.awt.Component;
import java.awt.Container;
import java.awt.Dialog;
import java.awt.Dimension;
import java.awt.Frame;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.StringJoiner;
import java.util.regex.MatchResult;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import javax.accessibility.AccessibleContext;
import javax.swing.AbstractButton;
import javax.swing.JComboBox;
import javax.swing.JComponent;
import javax.swing.JInternalFrame;
import javax.swing.JLabel;
import javax.swing.JList;
import javax.swing.JPasswordField;
import javax.swing.JProgressBar;
import javax.swing.JSlider;
import javax.swing.JSpinner;
import javax.swing.JTabbedPane;
import javax.swing.JToggleButton;
import javax.swing.text.BadLocationException;
import javax.swing.text.JTextComponent;
import org.jspecify.annotations.Nullable;

/** Extracts the text a user would read off a component, and compares texts the way queries do. */
final class Texts {

  /** How much of a text component's content a snapshot carries; {@code read} returns all of it. */
  static final int SNAPSHOT_LIMIT = 120;

  private static final Pattern TAG = Pattern.compile("<[^>]*>");
  private static final Pattern NUMERIC_ENTITY = Pattern.compile("&#(?:(\\d+)|[xX]([0-9a-fA-F]+));");

  /** The highest code point has seven decimal digits and six hexadecimal ones. */
  private static final int MAX_REFERENCE_DIGITS = 9;

  /** What HTML shows for a character reference that names no character. */
  private static final String REPLACEMENT_CHARACTER = "\uFFFD";

  private static final Pattern WHITESPACE = Pattern.compile("\\s+");

  private Texts() {}

  /**
   * Whether a text is the one a caller asked for.
   *
   * @param wanted what the caller asked for.
   * @param actual what the UI shows; null, which never matches, if it shows nothing.
   * @param contains true to accept {@code wanted} anywhere in {@code actual}, whatever its case;
   *     false to demand the same text.
   */
  static boolean matches(String wanted, @Nullable String actual, boolean contains) {
    if (actual == null) {
      return false;
    }

    if (contains) {
      return actual.toLowerCase(Locale.ROOT).contains(wanted.toLowerCase(Locale.ROOT));
    }

    return actual.equals(wanted);
  }

  /** The text the component shows, shortened for a snapshot; null if it shows none. */
  static @Nullable String visible(Component c) {
    if (c instanceof Frame frame) {
      return clean(frame.getTitle());
    }
    if (c instanceof Dialog dialog) {
      return clean(dialog.getTitle());
    }
    if (c instanceof JInternalFrame frame) {
      return clean(frame.getTitle());
    }
    if (c instanceof AbstractButton button) {
      return clean(button.getText());
    }
    if (c instanceof JLabel label) {
      return clean(label.getText());
    }
    if (maskedLength(c) >= 0) {
      return null;
    }
    if (c instanceof JTextComponent text) {
      return truncate(clean(head(text, SNAPSHOT_LIMIT + 1)), SNAPSHOT_LIMIT);
    }
    if (c instanceof JComboBox<?> combo) {
      return ofValue(combo, combo.getSelectedItem(), combo.getSelectedIndex());
    }
    if (c instanceof JTabbedPane tabs) {
      return tabs.getSelectedIndex() >= 0 ? clean(tabs.getTitleAt(tabs.getSelectedIndex())) : null;
    }
    if (c instanceof JProgressBar bar) {
      return bar.isStringPainted() ? clean(bar.getString()) : String.valueOf(bar.getValue());
    }
    if (c instanceof JSpinner spinner) {
      return String.valueOf(spinner.getValue());
    }
    if (c instanceof JSlider slider) {
      return String.valueOf(slider.getValue());
    }
    if (c instanceof java.awt.Button button) {
      return clean(button.getLabel());
    }
    if (c instanceof java.awt.Label label) {
      return clean(label.getText());
    }
    if (c instanceof java.awt.Checkbox checkbox) {
      return clean(checkbox.getLabel());
    }
    if (c instanceof java.awt.TextComponent text) {
      return truncate(clean(text.getText()), SNAPSHOT_LIMIT);
    }

    return null;
  }

  /**
   * How many characters a component holds that the screen masks; negative if it masks nothing.
   * Swing's password field masks, and so does an AWT text field with an echo character.
   */
  static int maskedLength(Component c) {
    if (c instanceof JPasswordField password) {
      return password.getDocument().getLength();
    }
    if (c instanceof java.awt.TextField field && field.echoCharIsSet()) {
      return field.getText().length();
    }

    return -1;
  }

  /**
   * The accessible name: an explicit one, the text of a label that names the component, or a titled
   * border.
   */
  static @Nullable String accessibleName(Component c) {
    try {
      AccessibleContext context = c.getAccessibleContext();

      return context != null ? clean(context.getAccessibleName()) : null;
    } catch (RuntimeException | Error e) {
      Faults.unlessTheJvms(e);

      // An application's own accessible context can fail; the component is then simply unnamed.
      return null;
    }
  }

  static @Nullable String tooltip(Component c) {
    return c instanceof JComponent component ? clean(component.getToolTipText()) : null;
  }

  /**
   * The text a cell renderer shows for {@code value}; null if it shows none or masks it. Renderers
   * are what the user sees, so they win over {@code toString}, which is the fallback for renderers
   * that paint without text.
   */
  static @Nullable String ofRenderer(@Nullable Component renderer, @Nullable Object value) {
    return shown(renderer, value, null).text();
  }

  /**
   * What a renderer shows for a value in a cell of the given size: its text, or that it masks it.
   *
   * <p>Composite renderers, common in property tables, keep child components from earlier cells and
   * rely on layout to push them out of sight. Sizing and validating the renderer first, exactly as
   * painting does, is what tells the parts on show from the leftovers.
   *
   * <p>A renderer that masks, such as a password field, hides its value from every tool. The
   * value's own text is no fallback then.
   */
  static Shown shown(
      @Nullable Component renderer, @Nullable Object value, @Nullable Dimension cell) {
    if (renderer != null && cell != null && cell.width > 0 && cell.height > 0) {
      renderer.setBounds(0, 0, cell.width, cell.height);
      renderer.validate();
    }

    if (renderer != null) {
      int masked = maskedBy(renderer);

      if (masked >= 0) {
        return Shown.masked(masked);
      }

      // What a plugin says of the component, as the renderer set it up for this cell: that it
      // paints a
      // mask of its own, or the text it paints.
      Described said = Describers.of(renderer);

      if (said != null && !said.answered()) {
        // It might have said that this cell is masked. So nothing is reported in its place.
        return Shown.withheld(
            "plugin "
                + said.plugin()
                + ": "
                + (said.off() != null ? "its describer is off: " + said.off() : said.error()));
      }

      if (said != null && said.masked()) {
        return Shown.maskedByPlugin();
      }

      String described = said != null ? clean(said.text()) : null;

      if (described != null) {
        return Shown.text(described);
      }

      String text = rendered(renderer);

      if (text != null) {
        return Shown.text(text);
      }
    }

    return Shown.text(value != null ? clean(String.valueOf(value)) : null);
  }

  /** What a combo box shows for one of its items, through the combo's own renderer. */
  static Shown shownValue(JComboBox<?> combo, @Nullable Object value, int index) {
    try {
      return shown(comboRenderer(combo, value, index), value, null);
    } catch (RuntimeException | Error e) {
      Faults.unlessTheJvms(e);

      // Not the value's own text in its place: that may be what the renderer was hiding.
      return Shown.failed(e);
    }
  }

  /**
   * The text of a combo box item; null if it shows none or masks it.
   *
   * <p>Whatever the combo's renderer throws comes through. The caller says so; it does not fall
   * back to the value's own text.
   */
  static @Nullable String ofValue(JComboBox<?> combo, @Nullable Object value, int index) {
    return shown(comboRenderer(combo, value, index), value, null).text();
  }

  @SuppressWarnings({"unchecked", "rawtypes"})
  private static Component comboRenderer(JComboBox combo, @Nullable Object value, int index) {
    return combo
        .getRenderer()
        .getListCellRendererComponent(new JList<>(), value, index, false, false);
  }

  /**
   * How many characters a renderer masks, itself or through a part of it that is on show; negative
   * if none.
   */
  private static int maskedBy(Component renderer) {
    int masked = maskedLength(renderer);

    if (masked >= 0 || !(renderer instanceof Container container)) {
      return masked;
    }

    for (Component child : container.getComponents()) {
      int byChild = isOnShow(child, container) ? maskedBy(child) : -1;

      if (byChild >= 0) {
        return byChild;
      }
    }

    return -1;
  }

  private static @Nullable String rendered(Component renderer) {
    if (renderer instanceof JLabel label) {
      return clean(label.getText());
    }
    if (renderer instanceof JToggleButton toggle) {
      String text = clean(toggle.getText());

      // A check box renderer with no caption stands for a boolean.
      return text != null ? text : String.valueOf(toggle.isSelected());
    }
    if (renderer instanceof AbstractButton button) {
      return clean(button.getText());
    }
    if (renderer instanceof JTextComponent text) {
      return clean(text.getText());
    }
    if (renderer instanceof JComboBox<?> combo) {
      return ofValue(combo, combo.getSelectedItem(), combo.getSelectedIndex());
    }
    if (renderer instanceof Container container) {
      StringJoiner parts = new StringJoiner(" ");

      for (Component child : container.getComponents()) {
        String part = isOnShow(child, container) ? rendered(child) : null;

        if (part != null) {
          parts.add(part);
        }
      }

      return clean(parts.toString());
    }

    return null;
  }

  /** False for a child that is hidden, has no size, or was laid out beyond its parent's edges. */
  private static boolean isOnShow(Component child, Container parent) {
    if (!child.isVisible()) {
      return false;
    }

    // A parent that was never sized can't clip anything, so every visible child counts.
    if (parent.getWidth() <= 0 || parent.getHeight() <= 0) {
      return true;
    }

    return child.getWidth() > 0
        && child.getHeight() > 0
        && child.getBounds().intersects(0, 0, parent.getWidth(), parent.getHeight());
  }

  /** Strips HTML markup and collapses whitespace; null if nothing is left. */
  static @Nullable String clean(@Nullable String raw) {
    if (raw == null) {
      return null;
    }

    String text = raw;

    if (text.regionMatches(true, 0, "<html", 0, 5)) {
      text = unescape(TAG.matcher(text).replaceAll(" "));
    }

    text = WHITESPACE.matcher(text).replaceAll(" ").trim();

    return text.isEmpty() ? null : text;
  }

  /**
   * A text as a page, a tree or a list of matches carries it: itself, or if it is longer than a
   * text there may be, its start, the fact that it was cut and its full length, as {@code {"text":
   * "...", "truncated": true, "length": n}}. That object stands wherever the text would.
   */
  static @Nullable Object cut(@Nullable String text) {
    if (text == null || text.length() <= Bounds.TEXT_MAX_CHARS) {
      return text;
    }

    Map<String, Object> cut = new LinkedHashMap<>();
    cut.put(Fields.TEXT, head(text, Bounds.TEXT_MAX_CHARS));
    cut.put(Fields.TRUNCATED, true);
    cut.put(Fields.LENGTH, text.length());

    return cut;
  }

  /**
   * The first characters of a text, ending before a pair of surrogates rather than between its two
   * halves.
   */
  static String head(String text, int limit) {
    if (text.length() <= limit) {
      return text;
    }

    return text.substring(0, Character.isHighSurrogate(text.charAt(limit - 1)) ? limit - 1 : limit);
  }

  /** At most {@code limit} characters of {@code text}, with an ellipsis where it was cut. */
  static @Nullable String truncate(@Nullable String text, int limit) {
    if (text == null || text.length() <= limit) {
      return text;
    }

    return text.substring(0, limit) + "…";
  }

  private static @Nullable String head(JTextComponent text, int limit) {
    try {
      return text.getText(0, Math.min(limit, text.getDocument().getLength()));
    } catch (BadLocationException e) {
      return null;
    }
  }

  private static String unescape(String text) {
    String result =
        text.replace("&nbsp;", " ")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&quot;", "\"")
            .replace("&amp;", "&");

    return NUMERIC_ENTITY
        .matcher(result)
        .replaceAll(match -> Matcher.quoteReplacement(character(match)));
  }

  /**
   * The character a numeric reference names. One that names none shows as the replacement
   * character.
   */
  private static String character(MatchResult reference) {
    boolean decimal = reference.group(1) != null;
    String digits = reference.group(decimal ? 1 : 2);

    // More digits than any character has is no character, and too many to parse.
    long codePoint =
        digits.length() <= MAX_REFERENCE_DIGITS ? Long.parseLong(digits, decimal ? 10 : 16) : -1;

    boolean isCharacter =
        codePoint > 0
            && codePoint <= Character.MAX_CODE_POINT
            && !(codePoint >= Character.MIN_SURROGATE && codePoint <= Character.MAX_SURROGATE);

    return isCharacter ? Character.toString((int) codePoint) : REPLACEMENT_CHARACTER;
  }
}
