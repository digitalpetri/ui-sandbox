package com.digitalpetri.swingagent.ui;

import java.util.Map;
import org.jspecify.annotations.Nullable;

/**
 * How much more of an answer there is room for.
 *
 * <p>A page of rows is bounded in count, and that is not enough: a thousand rows of long cells is
 * as large as a picture, and one {@code read} of such a table ran an application out of memory. So
 * an answer is bounded in size as well. Whatever builds a page, a tree or a list of matches takes
 * room for each row, node or match before it adds it, and when there is no more, the answer ends
 * there and says so.
 *
 * <p>Room is counted in characters of JSON text, near enough: the answer is held as that text once,
 * and as the values it is made from once.
 */
final class Room {

  private long left;
  private boolean spent;

  /**
   * @param characters about how many characters of JSON text there is room for.
   */
  Room(long characters) {
    this.left = characters;
  }

  /** The room one answer has for its rows, its items, its nodes or its matches. */
  static Room forOneAnswer() {
    return new Room(Bounds.ANSWER_MAX_CHARS);
  }

  /**
   * The room a failure has for what it lists to help the caller: the items there are, the columns
   * there are.
   */
  static Room forAHint() {
    return new Room(Bounds.HINT_MAX_CHARS);
  }

  /**
   * Takes room for a value that is about to become part of the answer.
   *
   * @param json the value, as the JSON it will be: a map, a list, a string, a number, a boolean or
   *     null.
   * @return false if there is not room for it. Then none is taken, and nothing after it gets any
   *     either: what an answer leaves out, it leaves out from one place on.
   */
  boolean take(@Nullable Object json) {
    return take(sizeOf(json));
  }

  /**
   * Takes room for so many characters. As {@link #take(Object)}, for a value whose size is already
   * known.
   */
  boolean take(long characters) {
    if (spent || characters > left) {
      spent = true;

      return false;
    }

    left -= characters;

    return true;
  }

  /**
   * Takes room for something the answer can do without, such as the list of what is selected beside
   * a page of rows. If there is not room for it, it alone is left out: what comes after it may
   * still fit.
   *
   * @return whether there was room, and it was taken.
   */
  boolean takeIfThereIs(long characters) {
    if (spent || characters > left) {
      return false;
    }

    left -= characters;

    return true;
  }

  /**
   * Whether there would be room for so many characters. Asked while a row is being put together, so
   * that one that can't fit is given up before all of it has been read.
   */
  boolean has(long characters) {
    return !spent && characters <= left;
  }

  /** Whether something has been left out for want of room. */
  boolean isSpent() {
    return spent;
  }

  /** About how many characters a value is as JSON text. */
  static long sizeOf(@Nullable Object json) {
    if (json instanceof CharSequence text) {
      return text.length() + 2L;
    }

    if (json instanceof Map<?, ?> object) {
      long size = 2;

      for (Map.Entry<?, ?> member : object.entrySet()) {
        size += sizeOf(member.getKey()) + 1 + sizeOf(member.getValue()) + 1;
      }

      return size;
    }

    if (json instanceof Iterable<?> array) {
      long size = 2;

      for (Object element : array) {
        size += sizeOf(element) + 1;
      }

      return size;
    }

    // A number, a boolean or null: a few characters, whichever.
    return 8;
  }
}
