package com.digitalpetri.mcp;

/**
 * A picture's bytes, which an answer turns into Base64 a piece at a time and never holds as one
 * text.
 */
public interface Picture {

  /** How many bytes the picture has. */
  int length();

  /** Copies {@code count} of its bytes, from {@code from}, into the start of {@code into}. */
  void copy(int from, byte[] into, int count);

  /** A picture whose bytes are in hand. They are not copied, and must not change. */
  static Picture of(byte[] bytes) {
    return new Picture() {
      @Override
      public int length() {
        return bytes.length;
      }

      @Override
      public void copy(int from, byte[] into, int count) {
        System.arraycopy(bytes, from, into, 0, count);
      }
    };
  }
}
