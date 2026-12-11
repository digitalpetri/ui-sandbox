package com.digitalpetri.swingagent.ui;

import org.jspecify.annotations.Nullable;

/**
 * The range of every numeric tool argument, in one place.
 *
 * <p>The tool schemas declare these and the tools enforce them, both from here. A caller can read a
 * limit in the schema instead of running into it, and the two can't drift apart.
 */
public final class Bounds {

  /**
   * The range of an integer argument.
   *
   * @param minimum the least value allowed.
   * @param maximum the greatest value allowed.
   * @param defaultValue what leaving the argument out means; null where leaving it out means
   *     something no value says, as with {@code nth}.
   */
  public record OfInteger(int minimum, int maximum, @Nullable Integer defaultValue) {}

  /**
   * The range of a number argument.
   *
   * @param minimum the least value allowed.
   * @param maximum the greatest value allowed.
   * @param defaultValue what leaving the argument out means.
   */
  public record OfNumber(double minimum, double maximum, double defaultValue) {}

  /** {@code observe.max_nodes}. */
  public static final OfInteger MAX_NODES = new OfInteger(1, 10_000, 400);

  /** {@code observe.max_items}. */
  public static final OfInteger MAX_ITEMS = new OfInteger(0, 1000, 20);

  /** {@code locate.limit}. */
  public static final OfInteger LOCATE_LIMIT = new OfInteger(1, 500, 20);

  /** {@code read.limit}. */
  public static final OfInteger READ_LIMIT = new OfInteger(1, 1000, 50);

  /** {@code read.offset}. */
  public static final OfInteger OFFSET = new OfInteger(0, Integer.MAX_VALUE, 0);

  /**
   * {@code timeout_ms} of {@code perform} and {@code settle}. It bounds the whole call, and a call
   * can't answer in less than its least value, so less is refused.
   */
  public static final OfInteger TIMEOUT_MS = new OfInteger(100, 120_000, 5000);

  /**
   * {@code timeout_ms} of the tools that only look: observe, locate, describe, read and screenshot.
   */
  public static final OfInteger READ_TIMEOUT_MS = new OfInteger(100, 120_000, 15_000);

  /**
   * How much longer than {@code quiet_ms} the {@code timeout_ms} of {@code settle} must be, at
   * least: room for the two reads on either side of the pause.
   */
  public static final int SETTLE_MARGIN_MS = 100;

  /** {@code settle.quiet_ms}. */
  public static final OfInteger QUIET_MS = new OfInteger(10, 5000, 150);

  /**
   * A position counted from 0 that has no default: {@code nth}, a {@code row} index, {@code index}.
   */
  public static final OfInteger POSITION = new OfInteger(0, Integer.MAX_VALUE, null);

  /** A table column by its position in the view. Leaving it out means the first column. */
  public static final OfInteger COLUMN = new OfInteger(0, Integer.MAX_VALUE, 0);

  /** One coordinate of {@code at}, a point within the target measured from its top-left corner. */
  public static final OfInteger COORDINATE = new OfInteger(0, Integer.MAX_VALUE, null);

  /** {@code screenshot.scale}. */
  public static final OfNumber SCALE = new OfNumber(0.05, 1.0, 1.0);

  /** How many components a wait can be told to wait for. */
  public static final OfInteger MATCH_COUNT = new OfInteger(0, 10_000, null);

  /** How many components a caller of {@code perform} can say its query is to match. */
  public static final OfInteger EXPECTED_MATCHES = new OfInteger(1, 10_000, null);

  /**
   * How many rows or items a caller of {@code perform} can say its target is to have. None is a
   * count: what is dropped on an empty table was dropped on a table with no rows.
   */
  public static final OfInteger EXPECTED_ITEMS = new OfInteger(0, Integer.MAX_VALUE, null);

  /**
   * How many columns a caller of {@code perform} can say its target table is to have. None is a
   * count here too.
   */
  public static final OfInteger EXPECTED_COLUMNS = new OfInteger(0, Integer.MAX_VALUE, null);

  /** How many notches a scroll turns the wheel. */
  public static final OfInteger SCROLL_AMOUNT = new OfInteger(1, 100, 3);

  /** The most characters {@code perform} takes as {@code text} for {@code type}. */
  public static final int TEXT_MAX_LENGTH = 100_000;

  /** The most pixels a screenshot holds, after scaling. */
  public static final long IMAGE_MAX_PIXELS = 32_000_000;

  /**
   * The most bytes a screenshot is as a PNG. The image travels as text inside the answer, each copy
   * of which is larger still, so this is what keeps the answer to a call from growing with the
   * picture.
   */
  public static final int IMAGE_MAX_BYTES = 4 << 20;

  /**
   * The most characters of one text that a page, a tree or a list of matches carries: a cell, an
   * item, a row of a tree, a node's name or caption. A longer text is cut there and says so. A
   * thousand characters is more than a cell shows and more than a query matches on.
   */
  public static final int TEXT_MAX_CHARS = 1000;

  /**
   * The most characters of the one value {@code read} is asked for by itself: a text component's
   * text, one cell, one item. A longer one is cut there and says so.
   */
  public static final int VALUE_MAX_CHARS = 100_000;

  /**
   * About how many characters the rows, items, nodes or matches of one answer hold together. An
   * answer that reaches it ends there, with fewer of them than were asked for, and says where to go
   * on from. It is a thousand cells of the longest text there is.
   */
  public static final int ANSWER_MAX_CHARS = 1_000_000;

  /**
   * How many nodes deep {@code observe} reports a tree. A node at that depth is reported without
   * what is inside it and says so, and {@code observe} with that node as its root reports the rest.
   *
   * <p>Nothing in the agent needs this: depth costs it no stack. It is for whoever reads the
   * answer. Each node nests its children two levels deeper in the JSON, and the readers in common
   * use refuse a text nested deeper than a thousand levels or so. Trees of components in real
   * applications are a few dozen nodes deep.
   */
  public static final int TREE_MAX_DEPTH = 256;

  /**
   * About how many characters a failure spends on listing what there is instead of what was asked
   * for.
   */
  public static final int HINT_MAX_CHARS = 20_000;

  private Bounds() {}
}
