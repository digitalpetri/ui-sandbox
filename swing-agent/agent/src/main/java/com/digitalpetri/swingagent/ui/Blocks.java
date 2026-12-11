package com.digitalpetri.swingagent.ui;

import com.digitalpetri.mcp.Picture;
import java.util.ArrayList;
import java.util.List;

/**
 * Bytes held in the blocks they were written in, and never as one array.
 *
 * <p>An encoded picture is as large as it turns out to be, which is known only when it is finished.
 * Held as one array it would be copied each time it outgrew the array, and once more to its final
 * size, so that making it took twice its size and more. Held in blocks, making it takes its size
 * and no more, and that is what lets the memory one screenshot takes be stated: one band of pixels
 * and the picture's own bytes.
 */
public final class Blocks implements Picture {

  private static final int BLOCK_BYTES = 1 << 16;

  private final List<byte[]> blocks = new ArrayList<>();

  private int length;

  Blocks() {}

  /** The bytes of an array, held in blocks. */
  public static Blocks of(byte[] bytes) {
    Blocks blocks = new Blocks();

    blocks.append(bytes, 0, bytes.length);

    return blocks;
  }

  /** Adds bytes after those already held. */
  void append(byte[] added, int offset, int count) {
    int from = offset;
    int left = count;

    while (left > 0) {
      int used = length % BLOCK_BYTES;

      if (used == 0) {
        blocks.add(new byte[BLOCK_BYTES]);
      }

      int taken = Math.min(left, BLOCK_BYTES - used);

      System.arraycopy(added, from, blocks.get(blocks.size() - 1), used, taken);

      length += taken;
      from += taken;
      left -= taken;
    }
  }

  /** How many bytes there are. */
  @Override
  public int length() {
    return length;
  }

  /**
   * Copies some of the bytes into an array, from the array's start.
   *
   * @param from the position of the first byte to copy.
   * @param into where to copy them to.
   * @param count how many to copy.
   * @throws IndexOutOfBoundsException if the bytes asked for are not all there, or the array is too
   *     short.
   */
  @Override
  public void copy(int from, byte[] into, int count) {
    if (from < 0 || count < 0 || from + count > length || count > into.length) {
      throw new IndexOutOfBoundsException(count + " bytes from " + from + " of " + length);
    }

    int position = from;
    int copied = 0;

    while (copied < count) {
      int within = position % BLOCK_BYTES;
      int taken = Math.min(count - copied, BLOCK_BYTES - within);

      System.arraycopy(blocks.get(position / BLOCK_BYTES), within, into, copied, taken);

      position += taken;
      copied += taken;
    }
  }

  /** All of the bytes as one array, for whoever needs them so. The server never does. */
  public byte[] toByteArray() {
    byte[] all = new byte[length];

    copy(0, all, length);

    return all;
  }
}
