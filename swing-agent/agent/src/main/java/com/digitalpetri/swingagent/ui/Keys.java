package com.digitalpetri.swingagent.ui;

import com.digitalpetri.swingagent.ui.ToolException.Code;
import java.awt.event.InputEvent;
import java.awt.event.KeyEvent;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** Parses key descriptions such as {@code ENTER}, {@code F2} and {@code ctrl+shift+S}. */
final class Keys {

  private static final Map<String, Integer> MODIFIERS =
      Map.of(
          "CTRL", InputEvent.CTRL_DOWN_MASK,
          "CONTROL", InputEvent.CTRL_DOWN_MASK,
          "SHIFT", InputEvent.SHIFT_DOWN_MASK,
          "ALT", InputEvent.ALT_DOWN_MASK,
          "OPTION", InputEvent.ALT_DOWN_MASK,
          "META", InputEvent.META_DOWN_MASK,
          "CMD", InputEvent.META_DOWN_MASK,
          "COMMAND", InputEvent.META_DOWN_MASK);

  private static final Map<String, String> ALIASES =
      Map.of(
          "ESC", "ESCAPE",
          "RETURN", "ENTER",
          "DEL", "DELETE",
          "BACKSPACE", "BACK_SPACE",
          "PGUP", "PAGE_UP",
          "PGDN", "PAGE_DOWN",
          "PAGEUP", "PAGE_UP",
          "PAGEDOWN", "PAGE_DOWN");

  private static final String PLUS = "+";

  private Keys() {}

  /**
   * One key with its modifiers.
   *
   * @param keyCode a {@code KeyEvent.VK_} constant.
   * @param modifiers a mask of {@code InputEvent.*_DOWN_MASK} bits.
   * @param keyChar the character the key types, or {@code KeyEvent.CHAR_UNDEFINED} if it types
   *     none.
   */
  record Stroke(int keyCode, int modifiers, char keyChar) {

    boolean typesCharacter() {
      int commandModifiers =
          InputEvent.CTRL_DOWN_MASK | InputEvent.ALT_DOWN_MASK | InputEvent.META_DOWN_MASK;

      return keyChar != KeyEvent.CHAR_UNDEFINED && (modifiers & commandModifiers) == 0;
    }

    /** The {@code VK_} codes of the modifier keys, in the order to press them. */
    List<Integer> modifierKeyCodes() {
      List<Integer> codes = new ArrayList<>();

      if ((modifiers & InputEvent.CTRL_DOWN_MASK) != 0) {
        codes.add(KeyEvent.VK_CONTROL);
      }
      if ((modifiers & InputEvent.ALT_DOWN_MASK) != 0) {
        codes.add(KeyEvent.VK_ALT);
      }
      if ((modifiers & InputEvent.META_DOWN_MASK) != 0) {
        codes.add(KeyEvent.VK_META);
      }
      if ((modifiers & InputEvent.SHIFT_DOWN_MASK) != 0) {
        codes.add(KeyEvent.VK_SHIFT);
      }

      return codes;
    }
  }

  /**
   * Parses a key with optional modifiers, joined by {@code +}. The plus key itself is written
   * {@code +}, as in {@code +} and {@code ctrl++}.
   *
   * @throws ToolException {@link Code#INVALID_ARGUMENT} if the description names an unknown key or
   *     modifier, or no key at all.
   */
  static Stroke parse(String description) throws ToolException {
    String text = description.trim().toUpperCase(Locale.ROOT);

    // Everything before the key is modifiers, each followed by a plus sign.
    boolean isPlusKey = text.equals(PLUS) || text.endsWith(PLUS + PLUS);
    int keyStart = isPlusKey ? text.length() - 1 : text.lastIndexOf(PLUS) + 1;

    String key = text.substring(keyStart).trim();

    if (key.isEmpty()) {
      throw new ToolException(Code.INVALID_ARGUMENT, "no key in \"" + description + "\"");
    }

    int modifiers = 0;

    for (String name : text.substring(0, keyStart).split("\\+")) {
      if (name.isBlank() && keyStart == 0) {
        continue;
      }

      Integer modifier = MODIFIERS.get(name.trim());

      if (modifier == null) {
        throw new ToolException(
            Code.INVALID_ARGUMENT,
            "unknown modifier \"" + name.trim() + "\" in key " + description);
      }

      modifiers |= modifier;
    }

    int keyCode = key.equals(PLUS) ? KeyEvent.VK_PLUS : keyCode(ALIASES.getOrDefault(key, key));

    if (keyCode == KeyEvent.VK_UNDEFINED) {
      throw new ToolException(
          Code.INVALID_ARGUMENT,
          "unknown key \""
              + description
              + "\"; use a KeyEvent.VK_ name such as ENTER, F2, DOWN, or A");
    }

    return new Stroke(keyCode, modifiers, keyChar(keyCode, modifiers));
  }

  private static int keyCode(String key) {
    if (key.length() == 1 && Character.isLetterOrDigit(key.charAt(0))) {
      return KeyEvent.getExtendedKeyCodeForChar(key.charAt(0));
    }

    try {
      return KeyEvent.class.getField("VK_" + key).getInt(null);
    } catch (ReflectiveOperationException e) {
      return KeyEvent.VK_UNDEFINED;
    }
  }

  private static char keyChar(int keyCode, int modifiers) {
    boolean shift = (modifiers & InputEvent.SHIFT_DOWN_MASK) != 0;

    if (keyCode >= KeyEvent.VK_A && keyCode <= KeyEvent.VK_Z) {
      return (char) (shift ? keyCode : Character.toLowerCase(keyCode));
    }
    if (keyCode >= KeyEvent.VK_0 && keyCode <= KeyEvent.VK_9 && !shift) {
      return (char) keyCode;
    }

    return switch (keyCode) {
      case KeyEvent.VK_ENTER -> '\n';
      case KeyEvent.VK_TAB -> '\t';
      case KeyEvent.VK_SPACE -> ' ';
      case KeyEvent.VK_PLUS -> '+';
      case KeyEvent.VK_BACK_SPACE -> '\b';
      case KeyEvent.VK_ESCAPE -> (char) 27;
      case KeyEvent.VK_DELETE -> (char) 127;
      default -> KeyEvent.CHAR_UNDEFINED;
    };
  }
}
