package com.digitalpetri.swingagent.ui;

import com.digitalpetri.swingagent.protocol.Fields;
import java.util.Map;
import org.jspecify.annotations.Nullable;

/**
 * What a field, a cell or an item shows: its text, the fact that the screen masks it, or the fact
 * that what draws it could not be asked.
 *
 * <p>Masked content is never reported and never searched. All that is said of it is that it is
 * there and how long it is, which the screen shows too.
 *
 * <p>A renderer that throws when asked leaves no text either. The model's own text is not used in
 * its place: it may be exactly what the renderer was there to hide.
 *
 * @param text the text on show; null if there is none, if it is masked, or if it could not be asked
 *     for.
 * @param maskedLength how many characters are masked; negative if nothing is.
 * @param error what the renderer threw; null if it threw nothing.
 */
record Shown(@Nullable String text, int maskedLength, @Nullable String error) {

  static Shown text(@Nullable String text) {
    return new Shown(text, -1, null);
  }

  static Shown masked(int length) {
    return new Shown(null, Math.max(0, length), null);
  }

  /**
   * Masked, as a plugin says, by something that paints its own mask: how long the content is,
   * nobody knows.
   */
  static Shown maskedByPlugin() {
    return new Shown(null, LENGTH_UNKNOWN, null);
  }

  /**
   * What is left of a text that a describer might have masked and that can't be asked: no text, and
   * why.
   */
  static Shown withheld(String why) {
    return new Shown(null, -1, Texts.truncate(why, Bounds.TEXT_MAX_CHARS));
  }

  /** What a renderer leaves that threw when it was asked: no text, and what it threw. */
  static Shown failed(Throwable thrown) {
    return failed("the renderer failed: ", thrown);
  }

  /**
   * What is left where what draws the text, or what holds it, threw when it was asked: no text, and
   * what it threw.
   *
   * @param what says which failed, as the words before what it threw.
   */
  static Shown failed(String what, Throwable thrown) {
    // What it threw may say anything at any length. An answer carries the start of it.
    return new Shown(null, -1, Texts.truncate(what + thrown, Bounds.TEXT_MAX_CHARS));
  }

  /** The length of a mask that only a plugin knows of. */
  private static final int LENGTH_UNKNOWN = Integer.MAX_VALUE;

  boolean isMasked() {
    return maskedLength >= 0;
  }

  /**
   * As a tool reports it where only one value has a place, such as a cell in a row: the text,
   * {@code {"masked": true, "length": n}}, or {@code {"error": "..."}}. A text longer than a page
   * carries is cut: {@code {"text": "...", "truncated": true, "length": n}}.
   */
  @Nullable Object json() {
    if (maskedLength == LENGTH_UNKNOWN) {
      return Map.of(Fields.MASKED, true);
    }

    if (isMasked()) {
      return Map.of(Fields.MASKED, true, Fields.LENGTH, maskedLength);
    }

    return error != null ? Map.of(Fields.ERROR, error) : Texts.cut(text);
  }

  /**
   * Reports it in an object that has a field for the text, among other rows or items: the text, the
   * masked object or the cut text under that field, or an {@code error} beside it and no text.
   */
  void putInto(Map<String, Object> json, String field) {
    if (error != null) {
      json.put(Fields.ERROR, error);
    } else {
      json.put(field, json());
    }
  }

  /**
   * Reports it as the one thing that was asked for, in an object that has a field for it: as {@link
   * #putInto}, but in full. A text longer than one value may be is cut there, with {@code
   * truncated} and its {@code length} beside it.
   */
  void putWholeInto(Map<String, Object> json, String field) {
    if (error != null) {
      json.put(Fields.ERROR, error);
    } else if (isMasked() || text == null || text.length() <= Bounds.VALUE_MAX_CHARS) {
      json.put(field, isMasked() ? json() : text);
    } else {
      json.put(field, Texts.head(text, Bounds.VALUE_MAX_CHARS));
      json.put(Fields.TRUNCATED, true);
      json.put(Fields.LENGTH, text.length());
    }
  }
}
