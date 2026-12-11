package com.digitalpetri.swingagent.ui;

import java.awt.image.BufferedImage;
import java.awt.image.DataBufferInt;
import java.awt.image.SinglePixelPackedSampleModel;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.zip.CRC32;
import java.util.zip.Deflater;
import java.util.zip.DeflaterOutputStream;

/**
 * Encodes an image as a PNG: 8-bit RGB, no alpha, no interlacing.
 *
 * <p>The agent writes its own PNGs so as not to use ImageIO. ImageIO keeps one registry of plugins
 * for the whole JVM and fills it the first time anyone asks, with the class loader of whoever
 * asked. Asked first by the agent, it would be set up for the agent's class loader, and the
 * application would get that registry afterwards.
 *
 * <p>An image is encoded a band of rows at a time, so the encoder never needs all of its pixels at
 * once, and into no more bytes than it is allowed: pixels that don't compress make a PNG three
 * bytes a pixel. The bytes are held in blocks, so that encoding takes no more room than the PNG it
 * makes.
 */
final class Png {

  private static final byte[] SIGNATURE = {(byte) 0x89, 'P', 'N', 'G', '\r', '\n', 0x1A, '\n'};

  private static final int BIT_DEPTH = 8;
  private static final int COLOR_TYPE_RGB = 2;
  private static final int FILTER_NONE = 0;

  /**
   * Image data goes out in chunks of this size, so that no second copy of all of it is ever held.
   */
  private static final int CHUNK_SIZE = 1 << 16;

  /** How many pixels of a row are turned into bytes at a time, whatever the row's width. */
  private static final int PIXELS_AT_A_TIME = 8192;

  /**
   * What every PNG holds besides its image data: the signature, the header chunk and the end chunk.
   * The image data adds twelve bytes for each chunk it is split into, and the compressor a few for
   * each block.
   */
  private static final int FIXED_BYTES = 8 + 25 + 12;

  private Png() {}

  /** The encoded image would hold more bytes than it may. */
  static final class TooLarge extends IOException {

    private static final long serialVersionUID = 1L;

    TooLarge(int maxBytes) {
      super("the PNG would be more than " + maxBytes + " bytes");
    }
  }

  /**
   * How hard an encoder works at making an image small: zlib's usual effort, or its least.
   *
   * <p>The least is seven to nine times quicker on a picture that is hard to compress, and leaves
   * it a half larger. It is for a picture that has to be encoded while the application's event
   * thread is held: there a second of the application's time is worth more than a third of a
   * picture's size.
   */
  enum Effort {
    BETTER(Deflater.DEFAULT_COMPRESSION),
    FAST(Deflater.BEST_SPEED);

    private final int level;

    Effort(int level) {
      this.level = level;
    }
  }

  /** Encodes a whole image that is already in memory, into as many bytes as it takes. */
  static byte[] encode(BufferedImage image) {
    return encode(image, Effort.BETTER);
  }

  /**
   * Encodes a whole image that is already in memory, with the effort given, into as many bytes as
   * it takes.
   */
  static byte[] encode(BufferedImage image, Effort effort) {
    try (Encoder encoder =
        new Encoder(image.getWidth(), image.getHeight(), Integer.MAX_VALUE, effort)) {
      encoder.write(image, image.getHeight());

      return encoder.finish().toByteArray();
    } catch (TooLarge e) {
      // There was no limit to pass.
      throw new IllegalStateException(e);
    }
  }

  /**
   * The most bytes the PNG of an image can be, which is its size when no pixel compresses: three
   * bytes a pixel and one a row, with the compressor's and the chunks' overhead on top.
   */
  static long largestSize(long width, long height) {
    long raw = height * (3 * width + 1);

    // What does not compress is stored as it is, in blocks that cost a few bytes each. zlib's own
    // bound on
    // that is about a fortieth of a percent; this allows a tenth, for whichever zlib the JVM runs
    // on.
    long deflated = raw + (raw >> 10) + 64;

    return FIXED_BYTES + deflated + 12 * (deflated / CHUNK_SIZE + 1);
  }

  /**
   * Encodes one image, given a band of rows at a time from the top down.
   *
   * <p>It holds the encoded bytes and a few small buffers, and nothing whose size depends on the
   * image.
   */
  static final class Encoder implements AutoCloseable {

    private final int width;
    private final int height;

    private final Limited png;
    private final Deflater deflater;
    private final OutputStream data;

    private final byte[] bytes = new byte[3 * PIXELS_AT_A_TIME];

    private int rowsWritten;

    /**
     * @param maxBytes the most bytes the PNG may be. A write that would pass it throws {@link
     *     TooLarge}.
     * @param effort how hard to work at making it small.
     */
    Encoder(int width, int height, int maxBytes, Effort effort) {
      this.width = width;
      this.height = height;

      this.png = new Limited(maxBytes);
      this.deflater = new Deflater(effort.level);

      try {
        png.write(SIGNATURE);
        writeChunk(png, "IHDR", header(width, height), 13);
      } catch (IOException e) {
        // A limit too small for a header is a mistake in the caller.
        throw new IllegalArgumentException(e);
      }

      this.data = new DeflaterOutputStream(new ChunkedData(png), deflater, CHUNK_SIZE);
    }

    /**
     * Adds the next rows of the image.
     *
     * @param band an image as wide as the one being encoded, of type {@code TYPE_INT_RGB}.
     * @param rows how many of its rows to take, from its top.
     * @throws TooLarge if the encoded image passes the most it may be.
     */
    void write(BufferedImage band, int rows) throws TooLarge {
      if (band.getWidth() != width || rowsWritten + rows > height) {
        throw new IllegalArgumentException("the band does not fit the image");
      }

      int[] pixels = pixelsOf(band, rows);
      int stride = band.getWidth();

      try {
        for (int y = 0; y < rows; y++) {
          data.write(FILTER_NONE);

          for (int x = 0; x < width; x += PIXELS_AT_A_TIME) {
            int count = Math.min(PIXELS_AT_A_TIME, width - x);
            int from = y * stride + x;

            for (int i = 0; i < count; i++) {
              int pixel = pixels[from + i];

              bytes[3 * i] = (byte) (pixel >> 16);
              bytes[3 * i + 1] = (byte) (pixel >> 8);
              bytes[3 * i + 2] = (byte) pixel;
            }

            data.write(bytes, 0, 3 * count);
          }

          rowsWritten++;
        }
      } catch (TooLarge e) {
        throw e;
      } catch (IOException e) {
        // Nothing here does I/O: every stream ends in memory.
        throw new IllegalStateException(e);
      }
    }

    /**
     * How many rows have been taken so far, counting those of a band that was cut short by the
     * limit.
     */
    int rowsWritten() {
      return rowsWritten;
    }

    /**
     * Ends the image.
     *
     * @return the PNG, in the blocks it was written in.
     * @throws TooLarge if the last of the image data passes the most the PNG may be.
     */
    Blocks finish() throws TooLarge {
      if (rowsWritten != height) {
        throw new IllegalStateException(
            "the image has " + height + " rows and was given " + rowsWritten);
      }

      try {
        data.close();

        writeChunk(png, "IEND", new byte[0], 0);
      } catch (TooLarge e) {
        throw e;
      } catch (IOException e) {
        throw new IllegalStateException(e);
      }

      return png.bytes;
    }

    @Override
    public void close() {
      deflater.end();
    }

    /** A band's pixels, without copying them where the band holds them as integers already. */
    private static int[] pixelsOf(BufferedImage band, int rows) {
      if (band.getType() == BufferedImage.TYPE_INT_RGB
          && band.getRaster().getDataBuffer() instanceof DataBufferInt integers
          && band.getRaster().getSampleModel() instanceof SinglePixelPackedSampleModel packed
          && packed.getScanlineStride() == band.getWidth()
          && integers.getOffset() == 0
          && band.getRaster().getSampleModelTranslateX() == 0
          && band.getRaster().getSampleModelTranslateY() == 0) {
        return integers.getData();
      }

      return band.getRGB(0, 0, band.getWidth(), rows, null, 0, band.getWidth());
    }
  }

  private static byte[] header(int width, int height) {
    byte[] header = new byte[13];

    putInt(header, 0, width);
    putInt(header, 4, height);

    header[8] = BIT_DEPTH;
    header[9] = COLOR_TYPE_RGB;

    // Bytes 10 to 12, the compression method, the filter method and interlacing, are all zero.
    return header;
  }

  private static void writeChunk(OutputStream png, String type, byte[] data, int length)
      throws IOException {
    byte[] name = type.getBytes(StandardCharsets.US_ASCII);

    CRC32 checksum = new CRC32();
    checksum.update(name);
    checksum.update(data, 0, length);

    byte[] number = new byte[4];

    putInt(number, 0, length);
    png.write(number);

    png.write(name);
    png.write(data, 0, length);

    putInt(number, 0, (int) checksum.getValue());
    png.write(number);
  }

  private static void putInt(byte[] bytes, int offset, int value) {
    bytes[offset] = (byte) (value >>> 24);
    bytes[offset + 1] = (byte) (value >>> 16);
    bytes[offset + 2] = (byte) (value >>> 8);
    bytes[offset + 3] = (byte) value;
  }

  /** The encoded bytes, which refuse to become more than they may. */
  private static final class Limited extends OutputStream {

    private final int maxBytes;
    private final Blocks bytes = new Blocks();

    Limited(int maxBytes) {
      this.maxBytes = maxBytes;
    }

    @Override
    public void write(int value) throws IOException {
      write(new byte[] {(byte) value}, 0, 1);
    }

    @Override
    public void write(byte[] added, int offset, int length) throws IOException {
      if ((long) bytes.length() + length > maxBytes) {
        throw new TooLarge(maxBytes);
      }

      bytes.append(added, offset, length);
    }
  }

  /**
   * Collects deflated image data and writes it out as IDAT chunks, one for every {@link
   * #CHUNK_SIZE} bytes.
   */
  private static final class ChunkedData extends OutputStream {

    private final OutputStream png;
    private final byte[] buffer = new byte[CHUNK_SIZE];

    private int filled;

    ChunkedData(OutputStream png) {
      this.png = png;
    }

    @Override
    public void write(int value) throws IOException {
      if (filled == buffer.length) {
        flushChunk();
      }

      buffer[filled++] = (byte) value;
    }

    @Override
    public void write(byte[] bytes, int offset, int length) throws IOException {
      while (length > 0) {
        if (filled == buffer.length) {
          flushChunk();
        }

        int taken = Math.min(length, buffer.length - filled);
        System.arraycopy(bytes, offset, buffer, filled, taken);

        filled += taken;
        offset += taken;
        length -= taken;
      }
    }

    @Override
    public void close() throws IOException {
      if (filled > 0) {
        flushChunk();
      }
    }

    private void flushChunk() throws IOException {
      writeChunk(png, "IDAT", buffer, filled);

      filled = 0;
    }
  }
}
