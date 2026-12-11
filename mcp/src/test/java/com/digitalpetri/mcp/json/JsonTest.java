package com.digitalpetri.mcp.json;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** The module's own JSON, against the corners of RFC 8259. */
class JsonTest {

  // A member that is null is not one that is absent, and the schema file's order is the server's.
  @Test
  void anObjectKeepsTheOrderOfItsTextAndItsNulls() throws JsonException {
    Map<?, ?> object = (Map<?, ?>) Json.parse("{\"z\":1,\"a\":null,\"m\":{\"b\":[],\"a\":{}}}");

    assertEquals(List.of("z", "a", "m"), new ArrayList<>(object.keySet()));
    assertTrue(object.containsKey("a"));
    assertNull(object.get("a"));
    assertEquals(List.of("b", "a"), new ArrayList<>(((Map<?, ?>) object.get("m")).keySet()));
  }

  // RFC 8259: whitespace is space, tab, line feed and carriage return, anywhere between tokens.
  @Test
  void whitespaceIsTheFourCharactersJsonNamesAndGoesAnywhereBetweenTokens() throws JsonException {
    assertEquals(Map.of("a", List.of(1L, 2L)), Json.parse(" \t\r\n{ \"a\" \n:\t[ 1 ,\r\n2 ] } \n"));
  }

  // RFC 8259: nothing else is whitespace, a form feed or a no-break space included.
  @ParameterizedTest
  @ValueSource(
      strings = {
        // A byte order mark, a form feed, a no-break space and a vertical tab are not whitespace.
        "\uFEFF1",
        "\f1",
        "\u00A01",
        "1\u000B",
      })
  void nothingElseIsWhitespace(String text) {
    assertThrows(JsonException.class, () -> Json.parse(text));
  }

  // Bounds are compared on the exact number, which a long or a double would round.
  @Test
  void anIntegerIsReadExactlyHoweverLarge() throws JsonException {
    assertEquals(0L, Json.parse("0"));
    assertEquals(0L, Json.parse("-0"));
    assertEquals(-17L, Json.parse("-17"));

    // One more than the largest integer a double holds exactly: read through a double it would be
    // ...992.
    assertEquals(9007199254740993L, Json.parse("9007199254740993"));

    assertEquals(Long.MAX_VALUE, Json.parse("9223372036854775807"));
    assertEquals(Long.MIN_VALUE, Json.parse("-9223372036854775808"));
    assertEquals(new BigInteger("9223372036854775808"), Json.parse("9223372036854775808"));
    assertEquals(new BigInteger("-9223372036854775809"), Json.parse("-9223372036854775809"));
    assertEquals(
        new BigInteger("123456789012345678901234567890"),
        Json.parse("123456789012345678901234567890"));
  }

  // Read through a double, a number just outside a bound rounds into it.
  @Test
  void aNumberWithAFractionOrAnExponentIsReadExactlyAsWritten() throws JsonException {
    // 0.1 has no exact double. Read as one it would be 0.1000000000000000055511151231257827...
    assertEquals(new BigDecimal("0.1"), Json.parse("0.1"));
    assertEquals(new BigDecimal("-0.0"), Json.parse("-0.0"));
    assertEquals(new BigDecimal("1.0"), Json.parse("1.0"));
    assertEquals(new BigDecimal("1E+2"), Json.parse("1e2"));
    assertEquals(new BigDecimal("1E+2"), Json.parse("1E+2"));
    assertEquals(new BigDecimal("0.015"), Json.parse("1.5e-2"));
    assertEquals(
        new BigDecimal("1E+400"), Json.parse("1e400"), "beyond any double, and still a number");
    assertEquals(
        new BigDecimal("0.30000000000000000000000000001"),
        Json.parse("0.30000000000000000000000000001"));
  }

  // RFC 8259's grammar of a number: no leading zero, no plus sign, no bare point.
  @ParameterizedTest
  @ValueSource(
      strings = {
        "01",
        "-01",
        "00",
        "-",
        "+1",
        "1.",
        ".5",
        "-.5",
        "1e",
        "1e+",
        "1E-",
        "1.e2",
        "0x10",
        "1_000",
        "NaN",
        "Infinity",
        "-Infinity",
        "1.2.3",
        "1e2e3",
        "--1",
        "\uFF11",
      })
  void whatIsNoNumberInJsonIsRefused(String text) {
    assertThrows(JsonException.class, () -> Json.parse(text));
  }

  // Reading an exponent of millions of digits exactly costs without bound: such a number is refused
  // first.
  @Test
  void aNumberTooLongToMeanAnythingIsRefusedBeforeItIsReadExactly() throws JsonException {
    String longest = "1" + "0".repeat(Json.MAX_NUMBER_LENGTH - 1);

    assertEquals(new BigInteger(longest), Json.parse(longest));

    assertThrows(JsonException.class, () -> Json.parse(longest + "0"));
    assertThrows(JsonException.class, () -> Json.parse("0." + "1".repeat(Json.MAX_NUMBER_LENGTH)));

    // An exponent the JDK's exact numbers can't hold is no reason to fail any other way.
    assertThrows(JsonException.class, () -> Json.parse("1e99999999999"));
    assertThrows(JsonException.class, () -> Json.parse("1e-99999999999"));
  }

  // RFC 8259: every escape a string may hold, a surrogate pair of escapes among them.
  @Test
  void readsEveryEscapeAStringMayHold() throws JsonException {
    assertEquals("\" \\ / \b \f \n \r \t", Json.parse("\"\\\" \\\\ \\/ \\b \\f \\n \\r \\t\""));
    assertEquals("A\u00e9\u20ac", Json.parse("\"\\u0041\\u00e9\\u20AC\""));
    assertEquals("\u0000", Json.parse("\"\\u0000\""));

    // A character outside the basic plane, as the pair of escapes JSON gives it, and as itself.
    assertEquals("\uD83D\uDE00", Json.parse("\"\\ud83d\\ude00\""));
    assertEquals("\uD83D\uDE00", Json.parse("\"\uD83D\uDE00\""));

    // Half a pair is allowed by the grammar. It is read as what it is, and written back escaped.
    assertEquals("\uD800", Json.parse("\"\\ud800\""));
    assertEquals("\"\\ud800\"", Json.write("\uD800"));
  }

  // RFC 8259: a string may hold anything unescaped but a quote, a backslash and the control
  // characters.
  @Test
  void aStringMayHoldAnythingButAQuoteABackslashAndControlCharacters() throws JsonException {
    // The delete character and the line separators are no control characters to JSON.
    assertEquals(
        "a/b \u007F \u2028 \u2029 \u00e9", Json.parse("\"a/b \u007F \u2028 \u2029 \u00e9\""));

    for (char control = 0; control < 0x20; control++) {
      String text = "\"a" + control + "b\"";

      assertThrows(
          JsonException.class, () -> Json.parse(text), "U+" + Integer.toHexString(text.charAt(2)));
    }
  }

  // RFC 8259: an escape it does not name, or a string left open, is refused.
  @ParameterizedTest
  @ValueSource(
      strings = {
        "\"\\x41\"",
        "\"\\a\"",
        "\"\\'\"",
        "\"\\u12G4\"",
        "\"\\u12\"",
        "\"\\u\"",
        "\"\\U0041\"",
        "\"\\",
        "\"abc",
        "\"",
        "'single'",
        "\"\\u\uFF11234\"",
      })
  void aStringThatIsNotOneIsRefused(String text) {
    assertThrows(JsonException.class, () -> Json.parse(text));
  }

  // RFC 8259: a text is one value and nothing after it.
  @ParameterizedTest
  @ValueSource(
      strings = {
        "",
        " ",
        "[1,]",
        "[,1]",
        "[1,,2]",
        "[1 2]",
        "[",
        "]",
        "[1",
        "{\"a\":1,}",
        "{,}",
        "{\"a\"}",
        "{\"a\":}",
        "{\"a\" 1}",
        "{a:1}",
        "{'a':1}",
        "{1:1}",
        "{\"a\":1 \"b\":2}",
        "{",
        "}",
        "{\"a\":1",
        "tru",
        "True",
        "nul",
        "NULL",
        "undefined",
        "1 2",
        "{} x",
        "[] []",
        "// a comment\n1",
        "/* a comment */ 1",
        "1 // a comment",
        "<a/>",
      })
  void whatIsNotOneJsonValueIsRefused(String text) {
    assertThrows(JsonException.class, () -> Json.parse(text));
  }

  // Two readers of an object that names a member twice need not agree on what it says.
  @Test
  void anObjectThatNamesAMemberTwiceIsRefused() {
    // Two readers of such an object need not agree on what it says, which is how one request comes
    // to mean two things.
    JsonException refused =
        assertThrows(
            JsonException.class, () -> Json.parse("{\"name\":\"read\",\"name\":\"perform\"}"));

    assertTrue(refused.getMessage().contains("name"), refused.getMessage());

    assertThrows(
        JsonException.class, () -> Json.parse("{\"a\":1,\"\\u0061\":2}"), "the same name, escaped");
  }

  // A request nested deeply enough runs a recursive reader out of stack.
  @Test
  void readsAsDeepAsItSaysAndNoDeeper() throws JsonException {
    Json.parse("[".repeat(Json.MAX_DEPTH) + "]".repeat(Json.MAX_DEPTH));
    Json.parse("{\"a\":".repeat(Json.MAX_DEPTH) + "1" + "}".repeat(Json.MAX_DEPTH));

    assertThrows(
        JsonException.class,
        () -> Json.parse("[".repeat(Json.MAX_DEPTH + 1) + "]".repeat(Json.MAX_DEPTH + 1)));
    assertThrows(
        JsonException.class,
        () ->
            Json.parse(
                "{\"a\":".repeat(Json.MAX_DEPTH + 1) + "1" + "}".repeat(Json.MAX_DEPTH + 1)));

    // Deep enough to run a reader that follows it out of stack. It is refused at the first level
    // too many.
    assertThrows(JsonException.class, () -> Json.parse("[".repeat(1_000_000)));
    assertThrows(JsonException.class, () -> Json.parse("{\"a\":".repeat(1_000_000)));
  }

  // A megabyte of 349,001 empty objects read as 20 MB of values.
  @Test
  void givesUpOnATextThatHoldsMoreValuesThanItWasToldToTake() throws JsonException {
    // An array and the three numbers in it are four values. A member's name is not one by itself.
    byte[] four = "[1,2,3]".getBytes(StandardCharsets.UTF_8);
    byte[] alsoFour = "{\"a\":{\"b\":[null]}}".getBytes(StandardCharsets.UTF_8);

    assertEquals(List.of(1L, 2L, 3L), Json.parse(four, four.length, 4));
    assertEquals(
        Map.of("a", Map.of("b", java.util.Arrays.asList((Object) null))),
        Json.parse(alsoFour, alsoFour.length, 4));

    for (byte[] text : List.of(four, alsoFour)) {
      JsonException givenUp =
          assertThrows(JsonException.class, () -> Json.parse(text, text.length, 3));

      assertTrue(givenUp.holdsTooMuch());
      assertTrue(
          givenUp.getMessage().startsWith("the text holds more than 3 values"),
          givenUp.getMessage());
    }

    // A request of empty objects by the hundred thousand, each two characters of text.
    byte[] empties = ("[" + "{},".repeat(349_000) + "{}]").getBytes(StandardCharsets.UTF_8);

    JsonException givenUp =
        assertThrows(JsonException.class, () -> Json.parse(empties, empties.length, 1000));

    // Given up at the first value too many, which is where the text has not been read past.
    assertTrue(givenUp.holdsTooMuch());
    assertEquals(1 + 999 * 3, givenUp.position());

    // A text that is not JSON is that, and not too much, however it is counted.
    assertFalse(
        assertThrows(JsonException.class, () -> Json.parse(four, four.length - 1, 4))
            .holdsTooMuch());
  }

  // The reader must stop at the request's bound, whatever the stream holds after it.
  @Test
  void readsOnlyAsManyBytesAsItIsGiven() throws JsonException {
    byte[] roomy = "[1,2]xxxxxxxx".getBytes(StandardCharsets.UTF_8);

    assertEquals(List.of(1L, 2L), Json.parse(roomy, 5, 10));
    assertThrows(JsonException.class, () -> Json.parse(roomy, 6, 10));
  }

  // RFC 8259: a text exchanged between systems is UTF-8; anything else is refused, not guessed at.
  @Test
  void bytesMustBeUtf8() throws JsonException {
    assertEquals(
        "\u00e9\u20ac\uD83D\uDE00",
        Json.parse("\"\u00e9\u20ac\uD83D\uDE00\"".getBytes(StandardCharsets.UTF_8)));

    byte[][] notUtf8 = {
      {'"', (byte) 0xFF, '"'},
      // A continuation byte with nothing to continue.
      {'"', (byte) 0x80, '"'},
      // A slash in two bytes where one would do, which is how a check for a character is slipped
      // past.
      {'"', (byte) 0xC0, (byte) 0xAF, '"'},
      // Half a surrogate pair, encoded as if it were a character.
      {'"', (byte) 0xED, (byte) 0xA0, (byte) 0x80, '"'},
      // A sequence cut short.
      {'"', (byte) 0xE2, (byte) 0x82, '"'},
      // Latin-1.
      {'"', (byte) 0xE9, '"'},
    };

    for (byte[] bytes : notUtf8) {
      assertThrows(JsonException.class, () -> Json.parse(bytes), Arrays.toString(bytes));
    }

    // A byte order mark is not part of JSON.
    assertThrows(
        JsonException.class,
        () -> Json.parse(new byte[] {(byte) 0xEF, (byte) 0xBB, (byte) 0xBF, '1'}));
  }

  // RFC 8259: what a string must escape when written, so that any reader reads it back.
  @Test
  void writesAStringSoThatAnyReaderReadsItBack() throws JsonException {
    assertEquals("\"\\\" \\\\ / \\b \\f \\n \\r \\t\"", Json.write("\" \\ / \b \f \n \r \t"));
    assertEquals("\"\\u0000\\u0001\\u001f\"", Json.write("\u0000\u0001\u001f"));

    // What needs no escape is written as it is: other scripts, and a pair that is whole.
    assertEquals(
        "\"\u00e9\u20ac\uD83D\uDE00\u007F\"", Json.write("\u00e9\u20ac\uD83D\uDE00\u007F"));

    // Half a pair can't be carried by any encoding, so each half is escaped where it stands alone.
    assertEquals("\"a\\ud83db\"", Json.write("a\uD83Db"));
    assertEquals("\"\\ude00\"", Json.write("\uDE00"));
    assertEquals("\"\\ude00\\ud83d\"", Json.write("\uDE00\uD83D"));

    StringBuilder every = new StringBuilder();

    for (int c = 0; c < 0x3000; c++) {
      every.append((char) c);
    }

    every.append("\uD83D\uDE00\uD800\uDFFF");

    assertEquals(every.toString(), Json.parse(Json.write(every.toString())));
  }

  // A number is written as exactly as it is held, never through a double.
  @Test
  void writesNumbersExactly() {
    assertEquals("9007199254740993", Json.write(9007199254740993L));
    assertEquals(
        "123456789012345678901234567890",
        Json.write(new BigInteger("123456789012345678901234567890")));
    assertEquals("0.1", Json.write(new BigDecimal("0.1")));
    assertEquals(
        "0.30000000000000000000000000001",
        Json.write(new BigDecimal("0.30000000000000000000000000001")));
    assertEquals("0.25", Json.write(0.25));
    assertEquals("-7", Json.write(-7));
    assertEquals("3", Json.write((short) 3));
  }

  // A number written and read back is the same number.
  @Test
  void whatANumberIsWrittenAsIsReadBackAsTheSameNumber() throws JsonException {
    for (Number number :
        List.<Number>of(
            0.1,
            1e21,
            1e-7,
            123456.789,
            Double.MAX_VALUE,
            Double.MIN_VALUE,
            -0.0,
            1.0f,
            new BigDecimal("1E+400"))) {

      Object read = Json.parse(Json.write(number));

      assertEquals(
          0,
          new BigDecimal(number.toString()).compareTo((BigDecimal) read),
          number + " as " + read);
    }
  }

  // RFC 8259: NaN and the infinities have no form in JSON.
  @Test
  void refusesToWriteWhatJsonHasNoFormFor() {
    assertThrows(IllegalArgumentException.class, () -> Json.write(Double.NaN));
    assertThrows(IllegalArgumentException.class, () -> Json.write(Double.POSITIVE_INFINITY));
    assertThrows(IllegalArgumentException.class, () -> Json.write(Float.NEGATIVE_INFINITY));
    assertThrows(IllegalArgumentException.class, () -> Json.write(Map.of(1, "a")));
    assertThrows(IllegalArgumentException.class, () -> Json.write(List.of(new Object())));
    assertThrows(IllegalArgumentException.class, () -> Json.write(new int[] {1}));
  }

  // The writer refused, for its depth, a tree of forty nested panels a server had built to answer.
  @Test
  void writesAValueHoweverDeepItIsAndSpendsNoStackOnItsDepth() {
    // What a server builds is as deep as an application's components are, which is deeper than it
    // reads.
    assertEquals(
        "[".repeat(100) + "\"leaf\"" + "]".repeat(100),
        Json.write(nested(200)).replace("{\"a\":", "").replace("}", ""));

    // Deeper by far than a thread's stack could follow, one call inside the next.
    int deep = Json.ENDLESS_DEPTH - 1;

    String written = Json.write(nested(deep));

    assertTrue(
        written.startsWith("[{\"a\":[{\"a\":") || written.startsWith("{\"a\":[{\"a\":["),
        written.substring(0, 20));
    assertTrue(written.contains("\"leaf\""));
    assertEquals(deep, written.chars().filter(c -> c == '[' || c == '{').count());
    assertEquals(deep, written.chars().filter(c -> c == ']' || c == '}').count());
  }

  // With no limit on depth, a value that holds itself would be written without end.
  @Test
  void aValueThatHoldsItselfIsRefusedAndNotWrittenWithoutEnd() {
    List<Object> itself = new ArrayList<>();
    itself.add(itself);

    IllegalArgumentException refused =
        assertThrows(IllegalArgumentException.class, () -> Json.write(itself));

    assertEquals("the value is nested without end: it holds itself", refused.getMessage());

    Map<String, Object> object = new java.util.LinkedHashMap<>();
    object.put("inside", List.of(object));

    assertThrows(IllegalArgumentException.class, () -> Json.write(object));
  }

  private static Object nested(int depth) {
    Object value = "leaf";

    for (int i = 0; i < depth; i++) {
      value = i % 2 == 0 ? List.of(value) : Map.of("a", value);
    }

    return value;
  }
}
