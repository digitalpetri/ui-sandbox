package com.digitalpetri.mcp;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;

class Utf8OutTest {

  // The answer is written as UTF-8 by code of this module's own: every length of character as the
  // JDK writes it.
  @Test
  void writesTextAsTheUtf8TheJdkWrites() throws IOException {
    StringBuilder text = new StringBuilder();

    // Every character of one, two and three bytes, and some of four.
    for (int c = 0; c < 0xD800; c++) {
      text.append((char) c);
    }

    for (int c = 0xE000; c <= 0xFFFF; c++) {
      text.append((char) c);
    }

    text.appendCodePoint(0x10000).appendCodePoint(0x1F600).appendCodePoint(0x10FFFF);

    assertArrayEquals(text.toString().getBytes(StandardCharsets.UTF_8), written(text.toString()));
  }

  // A surrogate pair split across two writes or a buffer's edge is still one four-byte character.
  @Test
  void aPairSplitAcrossTwoAppendsOrABufferIsStillOneCharacter() throws IOException {
    ByteArrayOutputStream bytes = new ByteArrayOutputStream();
    Utf8Out out = new Utf8Out();

    out.to(bytes);

    // Enough text before the pair that it straddles the buffer, whatever the buffer's size.
    String padding = "x".repeat(8190);

    out.append(padding).append('\uD83D');
    out.drain();
    out.append('\uDE00').append("y");
    out.drain();

    assertEquals(
        padding + new String(Character.toChars(0x1F600)) + "y",
        bytes.toString(StandardCharsets.UTF_8));
  }

  // Half a surrogate pair has no UTF-8 form: it is written as U+FFFD, never as bytes a strict
  // reader refuses.
  @Test
  void halfAPairIsWrittenAsAMarkAndNeverAsBytesNoReaderTakes() throws IOException {
    assertEquals("a?b", new String(written("a\uD83Db"), StandardCharsets.UTF_8));
    assertEquals("a?b", new String(written("a\uDE00b"), StandardCharsets.UTF_8));

    // A first half that nothing follows is still waiting for its second when the text ends, and is
    // not written.
    assertEquals("?", new String(written("\uDE00\uD83D"), StandardCharsets.UTF_8));
  }

  // Bytes written between texts must leave in their place, after any text still buffered.
  @Test
  void bytesGoOutInTheirPlaceAmongTheText() throws IOException {
    ByteArrayOutputStream bytes = new ByteArrayOutputStream();
    Utf8Out out = new Utf8Out();

    out.to(bytes);

    out.append("before:");
    out.write(new byte[] {'1', '2', '3', '4'}, 1, 2);
    out.append(":after", 0, 6);
    out.drain();

    assertEquals("before:23:after", bytes.toString(StandardCharsets.UTF_8));
  }

  private static byte[] written(String text) throws IOException {
    ByteArrayOutputStream bytes = new ByteArrayOutputStream();
    Utf8Out out = new Utf8Out();

    out.to(bytes);
    out.append(text);
    out.drain();

    return bytes.toByteArray();
  }
}
