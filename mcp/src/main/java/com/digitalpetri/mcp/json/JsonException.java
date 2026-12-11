package com.digitalpetri.mcp.json;

/**
 * What was read is not JSON, is more deeply nested than the reader goes, or holds more values than
 * it may.
 */
public final class JsonException extends Exception {

  private static final long serialVersionUID = 1L;

  private final int position;
  private final boolean holdsTooMuch;

  JsonException(String message, int position) {
    this(message, position, false);
  }

  JsonException(String message, int position, boolean holdsTooMuch) {
    super(message + " at character " + position);

    this.position = position;
    this.holdsTooMuch = holdsTooMuch;
  }

  /**
   * @return where in the text the reader stopped, counted in characters from 0.
   */
  public int position() {
    return position;
  }

  /**
   * @return true if the text may well be JSON, and was given up for holding more values than its
   *     reader was told to take.
   */
  public boolean holdsTooMuch() {
    return holdsTooMuch;
  }
}
