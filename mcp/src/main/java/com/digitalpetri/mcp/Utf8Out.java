package com.digitalpetri.mcp;

import java.io.IOException;
import java.io.OutputStream;
import org.jspecify.annotations.Nullable;

/**
 * Writes text to a stream as UTF-8, a buffer at a time.
 *
 * <p>It allocates once, when it is made, and nothing while it writes. So an answer that has begun
 * can be finished whatever memory is left, and the text of an answer is never held a second time as
 * bytes.
 *
 * <p>Half of a surrogate pair that comes without its other half is written as a question mark,
 * since no encoding can carry it. The JSON this writes for never holds one: the JSON writer escapes
 * them.
 */
final class Utf8Out implements Appendable {

  private static final int BUFFER_BYTES = 8192;

  /**
   * What stands for half of a surrogate pair that came without its other half. No encoding can
   * carry one.
   */
  private static final byte REPLACEMENT = '?';

  private final byte[] buffer = new byte[BUFFER_BYTES];

  private int filled;

  /** The first half of a pair whose second half has not been appended yet, or 0. */
  private char high;

  private @Nullable OutputStream out;

  /** Says where the bytes go. Until then nothing may be appended. */
  void to(OutputStream stream) {
    this.out = stream;
  }

  @Override
  public Utf8Out append(char c) throws IOException {
    // The longest form of one character is four bytes.
    if (filled > BUFFER_BYTES - 4) {
      drain();
    }

    if (high != 0) {
      char first = high;

      high = 0;

      if (Character.isLowSurrogate(c)) {
        int codePoint = Character.toCodePoint(first, c);

        buffer[filled++] = (byte) (0xF0 | codePoint >> 18);
        buffer[filled++] = (byte) (0x80 | codePoint >> 12 & 0x3F);
        buffer[filled++] = (byte) (0x80 | codePoint >> 6 & 0x3F);
        buffer[filled++] = (byte) (0x80 | codePoint & 0x3F);

        return this;
      }

      buffer[filled++] = REPLACEMENT;

      return append(c);
    }

    if (c < 0x80) {
      buffer[filled++] = (byte) c;
    } else if (c < 0x800) {
      buffer[filled++] = (byte) (0xC0 | c >> 6);
      buffer[filled++] = (byte) (0x80 | c & 0x3F);
    } else if (Character.isHighSurrogate(c)) {
      high = c;
    } else if (Character.isLowSurrogate(c)) {
      buffer[filled++] = REPLACEMENT;
    } else {
      buffer[filled++] = (byte) (0xE0 | c >> 12);
      buffer[filled++] = (byte) (0x80 | c >> 6 & 0x3F);
      buffer[filled++] = (byte) (0x80 | c & 0x3F);
    }

    return this;
  }

  @Override
  public Utf8Out append(@Nullable CharSequence text) throws IOException {
    CharSequence given = text != null ? text : "null";

    return append(given, 0, given.length());
  }

  @Override
  public Utf8Out append(@Nullable CharSequence text, int start, int end) throws IOException {
    CharSequence given = text != null ? text : "null";

    for (int i = start; i < end; i++) {
      append(given.charAt(i));
    }

    return this;
  }

  /** Writes bytes as they are, after whatever text came before them. */
  void write(byte[] bytes, int offset, int length) throws IOException {
    drain();

    stream().write(bytes, offset, length);
  }

  /** Sends on what has been appended so far. A pair's first half waits for its second. */
  void drain() throws IOException {
    if (filled > 0) {
      stream().write(buffer, 0, filled);

      filled = 0;
    }
  }

  private OutputStream stream() {
    OutputStream stream = out;

    if (stream == null) {
      throw new IllegalStateException("nowhere to write to yet");
    }

    return stream;
  }
}
