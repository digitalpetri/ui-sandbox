package com.digitalpetri.swingagent.ui;

import java.awt.image.BufferedImage;
import java.nio.charset.StandardCharsets;

/**
 * The hash of a picture, as the agent and every client that compares pictures take it: SHA-256, in
 * lower-case hexadecimal, of the ASCII text {@code <width>x<height>:} followed by the pixels row by
 * row from the top, left to right, three bytes a pixel, red, green, blue.
 *
 * <p>SHA-256 is worked out here and not asked of the JDK. Asking would set up the JVM's security
 * providers at a moment of the agent's choosing, in an application that may not have set them up
 * yet.
 */
final class PictureHash {

  private static final int[] K = {
    0x428a2f98, 0x71374491, 0xb5c0fbcf, 0xe9b5dba5, 0x3956c25b, 0x59f111f1, 0x923f82a4, 0xab1c5ed5,
    0xd807aa98, 0x12835b01, 0x243185be, 0x550c7dc3, 0x72be5d74, 0x80deb1fe, 0x9bdc06a7, 0xc19bf174,
    0xe49b69c1, 0xefbe4786, 0x0fc19dc6, 0x240ca1cc, 0x2de92c6f, 0x4a7484aa, 0x5cb0a9dc, 0x76f988da,
    0x983e5152, 0xa831c66d, 0xb00327c8, 0xbf597fc7, 0xc6e00bf3, 0xd5a79147, 0x06ca6351, 0x14292967,
    0x27b70a85, 0x2e1b2138, 0x4d2c6dfc, 0x53380d13, 0x650a7354, 0x766a0abb, 0x81c2c92e, 0x92722c85,
    0xa2bfe8a1, 0xa81a664b, 0xc24b8b70, 0xc76c51a3, 0xd192e819, 0xd6990624, 0xf40e3585, 0x106aa070,
    0x19a4c116, 0x1e376c08, 0x2748774c, 0x34b0bcb5, 0x391c0cb3, 0x4ed8aa4a, 0x5b9cca4f, 0x682e6ff3,
    0x748f82ee, 0x78a5636f, 0x84c87814, 0x8cc70208, 0x90befffa, 0xa4506ceb, 0xbef9a3f7, 0xc67178f2
  };

  private final int[] state = {
    0x6a09e667, 0xbb67ae85, 0x3c6ef372, 0xa54ff53a, 0x510e527f, 0x9b05688c, 0x1f83d9ab, 0x5be0cd19
  };

  private final byte[] block = new byte[64];
  private final int[] words = new int[64];

  private int filled;
  private long length;

  private PictureHash() {}

  /**
   * The hash of a picture's pixels. Whatever the image holds beyond red, green and blue is left
   * out.
   */
  static String of(BufferedImage image) {
    int width = image.getWidth();
    int height = image.getHeight();

    PictureHash hash = new PictureHash();
    hash.update((width + "x" + height + ":").getBytes(StandardCharsets.US_ASCII));

    int[] row = new int[width];
    byte[] bytes = new byte[width * 3];

    for (int y = 0; y < height; y++) {
      image.getRGB(0, y, width, 1, row, 0, width);

      for (int x = 0; x < width; x++) {
        bytes[3 * x] = (byte) (row[x] >> 16);
        bytes[3 * x + 1] = (byte) (row[x] >> 8);
        bytes[3 * x + 2] = (byte) row[x];
      }

      hash.update(bytes);
    }

    return hash.hex();
  }

  /**
   * SHA-256 of some bytes, in lower-case hexadecimal: for a test to hold the arithmetic to a known
   * answer.
   */
  static String sha256(byte[] bytes) {
    PictureHash hash = new PictureHash();
    hash.update(bytes);

    return hash.hex();
  }

  /** Whether a text is a hash as this class writes one: 64 digits, lower-case hexadecimal. */
  static boolean isOne(String text) {
    if (text.length() != 64) {
      return false;
    }

    for (int i = 0; i < 64; i++) {
      char c = text.charAt(i);

      if (!(c >= '0' && c <= '9') && !(c >= 'a' && c <= 'f')) {
        return false;
      }
    }

    return true;
  }

  private void update(byte[] bytes) {
    for (byte one : bytes) {
      block[filled++] = one;

      if (filled == 64) {
        compress();

        filled = 0;
      }
    }

    length += bytes.length;
  }

  private String hex() {
    long bits = length * 8;

    // A one bit, zeros up to the last eight bytes of a block, and the length in bits.
    block[filled++] = (byte) 0x80;

    if (filled > 56) {
      while (filled < 64) {
        block[filled++] = 0;
      }

      compress();

      filled = 0;
    }

    while (filled < 56) {
      block[filled++] = 0;
    }

    for (int i = 7; i >= 0; i--) {
      block[filled++] = (byte) (bits >>> (8 * i));
    }

    compress();

    StringBuilder hex = new StringBuilder(64);

    for (int word : state) {
      for (int shift = 28; shift >= 0; shift -= 4) {
        hex.append(Character.forDigit((word >>> shift) & 0xf, 16));
      }
    }

    return hex.toString();
  }

  private void compress() {
    for (int i = 0; i < 16; i++) {
      words[i] =
          (block[4 * i] & 0xff) << 24
              | (block[4 * i + 1] & 0xff) << 16
              | (block[4 * i + 2] & 0xff) << 8
              | (block[4 * i + 3] & 0xff);
    }

    for (int i = 16; i < 64; i++) {
      int s0 =
          Integer.rotateRight(words[i - 15], 7)
              ^ Integer.rotateRight(words[i - 15], 18)
              ^ (words[i - 15] >>> 3);
      int s1 =
          Integer.rotateRight(words[i - 2], 17)
              ^ Integer.rotateRight(words[i - 2], 19)
              ^ (words[i - 2] >>> 10);

      words[i] = words[i - 16] + s0 + words[i - 7] + s1;
    }

    int a = state[0];
    int b = state[1];
    int c = state[2];
    int d = state[3];
    int e = state[4];
    int f = state[5];
    int g = state[6];
    int h = state[7];

    for (int i = 0; i < 64; i++) {
      int s1 = Integer.rotateRight(e, 6) ^ Integer.rotateRight(e, 11) ^ Integer.rotateRight(e, 25);
      int choice = (e & f) ^ (~e & g);
      int first = h + s1 + choice + K[i] + words[i];

      int s0 = Integer.rotateRight(a, 2) ^ Integer.rotateRight(a, 13) ^ Integer.rotateRight(a, 22);
      int majority = (a & b) ^ (a & c) ^ (b & c);
      int second = s0 + majority;

      h = g;
      g = f;
      f = e;
      e = d + first;
      d = c;
      c = b;
      b = a;
      a = first + second;
    }

    state[0] += a;
    state[1] += b;
    state[2] += c;
    state[3] += d;
    state[4] += e;
    state[5] += f;
    state[6] += g;
    state[7] += h;
  }
}
