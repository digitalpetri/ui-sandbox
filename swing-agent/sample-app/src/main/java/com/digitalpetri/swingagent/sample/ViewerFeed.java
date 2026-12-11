package com.digitalpetri.swingagent.sample;

import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import org.jspecify.annotations.Nullable;

/**
 * What the application tells a viewer, through the viewer's standard input: the rows of the items
 * table, whole, each time they change.
 *
 * <p>One message is the number of rows, then each row's name, type and value. A text is its length
 * in bytes, then the bytes, in UTF-8. The two ends are the same program, started from the same
 * class path, so the form needs no version and no name.
 */
final class ViewerFeed {

  /** What a row of the viewer's table holds, in order. */
  static final List<String> COLUMNS = List.of("Name", "Type", "Value");

  /**
   * Far more than a table shows. What is sent is cut to these, and what arrives beyond them is not
   * a feed and is given no room.
   */
  private static final int MAX_ROWS = 100_000;

  private static final int MAX_TEXT_BYTES = 1 << 20;

  private ViewerFeed() {}

  static void send(DataOutputStream out, List<Item> items) throws IOException {
    List<Item> rows = items.subList(0, Math.min(items.size(), MAX_ROWS));

    out.writeInt(rows.size());

    for (Item item : rows) {
      send(out, item.name());
      send(out, item.type());
      send(out, item.value());
    }

    out.flush();
  }

  /**
   * Reads the next message.
   *
   * @return the rows, or null when the application has closed the feed.
   * @throws EOFException if the feed ended in the middle of a message, as it does when the
   *     application is killed.
   * @throws IOException if what arrives is no feed.
   */
  static @Nullable List<List<String>> receive(DataInputStream in) throws IOException {
    // The feed ends between two messages, or it was cut: only the first is an end.
    int first = in.read();

    if (first < 0) {
      return null;
    }

    int count = first << 24 | in.readUnsignedByte() << 16 | in.readUnsignedShort();

    if (count < 0 || count > MAX_ROWS) {
      throw new IOException("not the application's feed: " + count + " rows");
    }

    List<List<String>> rows = new ArrayList<>();

    for (int row = 0; row < count; row++) {
      rows.add(List.of(receiveText(in), receiveText(in), receiveText(in)));
    }

    return rows;
  }

  private static void send(DataOutputStream out, String text) throws IOException {
    byte[] bytes = text.getBytes(StandardCharsets.UTF_8);
    int length = Math.min(bytes.length, MAX_TEXT_BYTES);

    out.writeInt(length);
    out.write(bytes, 0, length);
  }

  private static String receiveText(DataInputStream in) throws IOException {
    int length = in.readInt();

    if (length < 0 || length > MAX_TEXT_BYTES) {
      throw new IOException("not the application's feed: a text of " + length + " bytes");
    }

    byte[] bytes = in.readNBytes(length);

    if (bytes.length < length) {
      throw new EOFException();
    }

    return new String(bytes, StandardCharsets.UTF_8);
  }
}
