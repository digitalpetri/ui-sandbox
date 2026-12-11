package com.digitalpetri.mcp.json;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.nio.ByteBuffer;
import java.nio.CharBuffer;
import java.nio.charset.CharsetDecoder;
import java.nio.charset.CoderResult;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.jspecify.annotations.Nullable;

/**
 * Reads and writes JSON as RFC 8259 defines it.
 *
 * <p>A value is read as, and written from:
 *
 * <ul>
 *   <li>an object: a {@link Map} with string keys, in the order of the text;
 *   <li>an array: a {@link List};
 *   <li>a string: a {@link String};
 *   <li>a number: exactly. A {@link Long} if it is written as an integer and fits one, a {@link
 *       BigInteger} if it is written as an integer and does not, and a {@link BigDecimal} if it is
 *       written with a fraction or an exponent. No number is rounded to a {@code double} on the way
 *       in;
 *   <li>{@code true} and {@code false}: a {@link Boolean};
 *   <li>{@code null}: null.
 * </ul>
 *
 * <p>The reader is strict: what RFC 8259 does not allow is refused, and so is an object that names
 * a member twice, since two readers of such an object need not agree on what it says. It reads no
 * deeper than {@link #MAX_DEPTH} levels, so that no text can make it run out of stack.
 *
 * <p>The writer has no such limit. What it writes is what its caller built, and a value its caller
 * built is never refused for how deep it goes: a tree of components is as deep as the application
 * made it. Depth costs the writer no stack.
 */
public final class Json {

  /** How deeply arrays and objects may be nested in what is read. What is written may be deeper. */
  public static final int MAX_DEPTH = 64;

  /**
   * Deeper than anything a server builds, by a long way: the deepest thing one writes is a tree of
   * components, which is cut far above this. A value nested this deep holds itself, and writing it
   * would never end. That mistake ends here as an error, and not as all the memory there is.
   */
  static final int ENDLESS_DEPTH = 100_000;

  /**
   * The most characters one number may be written in. Longer than any number a caller means, and
   * short enough that reading it exactly costs nothing: the cost of that grows with the square of
   * the length.
   */
  public static final int MAX_NUMBER_LENGTH = 1000;

  private static final char[] HEX = "0123456789abcdef".toCharArray();

  private Json() {}

  /**
   * Reads one JSON value from UTF-8 bytes.
   *
   * @param utf8 the text. It must be UTF-8, without a byte order mark.
   * @return the value.
   * @throws JsonException if the bytes are not UTF-8, the text is not one JSON value, or it nests
   *     too deeply.
   */
  public static @Nullable Object parse(byte[] utf8) throws JsonException {
    return parse(utf8, utf8.length, Integer.MAX_VALUE);
  }

  /**
   * Reads one JSON value from the first of some UTF-8 bytes, and gives up on a text that holds too
   * much.
   *
   * <p>How much a text takes to hold once it is read is not bounded by how long it is: an empty
   * object is two characters of text and a good deal more than that in memory. So a reader that
   * must not be made to hold much says how many values it will take, and the text is given up at
   * the first one beyond that, before anything is made of it.
   *
   * @param utf8 the text, in the first {@code length} bytes. It must be UTF-8, without a byte order
   *     mark.
   * @param maxValues the most values the text may hold, counting every object, array, string,
   *     number, {@code true}, {@code false} and {@code null} in it. A member's name is not counted
   *     by itself.
   * @return the value.
   * @throws JsonException if the bytes are not UTF-8, the text is not one JSON value, it nests too
   *     deeply, or it holds more values than that, in which case {@link
   *     JsonException#holdsTooMuch()} says so.
   */
  public static @Nullable Object parse(byte[] utf8, int length, int maxValues)
      throws JsonException {
    return parse(decoded(utf8, length), maxValues);
  }

  /**
   * The bytes as text, if they are UTF-8.
   *
   * <p>They are gone through once to see that they are, into a little room that is used over and
   * over, and then made into a string in one step. Decoded into characters first, a text would be
   * held three times over before any of it is read.
   */
  private static String decoded(byte[] utf8, int length) throws JsonException {
    CharsetDecoder decoder =
        StandardCharsets.UTF_8
            .newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT);

    ByteBuffer bytes = ByteBuffer.wrap(utf8, 0, length);
    CharBuffer room = CharBuffer.allocate(1024);

    while (true) {
      CoderResult result = decoder.decode(bytes, room, true);

      if (result.isError()) {
        throw new JsonException("the text is not UTF-8", 0);
      }

      if (result.isUnderflow()) {
        break;
      }

      room.clear();
    }

    return new String(utf8, 0, length, StandardCharsets.UTF_8);
  }

  /**
   * Reads one JSON value.
   *
   * @param text the text.
   * @return the value.
   * @throws JsonException if the text is not one JSON value, or it nests too deeply.
   */
  public static @Nullable Object parse(String text) throws JsonException {
    return parse(text, Integer.MAX_VALUE);
  }

  private static @Nullable Object parse(String text, int maxValues) throws JsonException {
    Reader reader = new Reader(text, maxValues);

    reader.skipWhitespace();

    Object value = reader.value(0);

    reader.skipWhitespace();

    if (reader.position < text.length()) {
      throw reader.failure("there is more after the value");
    }

    return value;
  }

  /**
   * Writes a value as JSON.
   *
   * @param value a map, an iterable, a string, a number, a boolean or null, nested as deep as it
   *     likes.
   * @return the text, with no whitespace between its parts.
   * @throws IllegalArgumentException if the value holds something JSON has no form for: a number
   *     that is not finite, a key that is not a string, an object of another kind, or itself.
   */
  public static String write(@Nullable Object value) {
    StringBuilder out = new StringBuilder();

    try {
      write(value, out);
    } catch (IOException e) {
      // A StringBuilder does no I/O.
      throw new UncheckedIOException(e);
    }

    return out.toString();
  }

  /**
   * Writes a value as JSON to where the text is wanted.
   *
   * @param value as for {@link #write(Object)}.
   * @param out where the text goes.
   * @throws IOException if {@code out} fails.
   * @throws IllegalArgumentException as for {@link #write(Object)}.
   */
  public static void write(@Nullable Object value, Appendable out) throws IOException {
    // The objects and arrays that are open, the innermost last. They are kept here and not on the
    // stack, so a value may be nested as deep as it likes.
    ArrayDeque<Open> open = new ArrayDeque<>();

    begin(value, out, open);

    while (!open.isEmpty()) {
      Open innermost = open.peekLast();

      if (!innermost.rest.hasNext()) {
        out.append(innermost.isObject ? '}' : ']');
        open.removeLast();

        continue;
      }

      if (innermost.begun) {
        out.append(',');
      }

      innermost.begun = true;

      Object next = innermost.rest.next();

      if (innermost.isObject) {
        Map.Entry<?, ?> member = (Map.Entry<?, ?>) next;

        if (!(member.getKey() instanceof String name)) {
          throw new IllegalArgumentException(
              "a JSON object's names are strings, and one here is " + member.getKey());
        }

        writeString(name, out);
        out.append(':');

        next = member.getValue();
      }

      begin(next, out, open);
    }
  }

  /**
   * An object or an array that is being written: what is left of it, and whether anything of it is
   * out yet.
   */
  private static final class Open {

    private final Iterator<?> rest;
    private final boolean isObject;

    private boolean begun;

    Open(Iterator<?> rest, boolean isObject) {
      this.rest = rest;
      this.isObject = isObject;
    }
  }

  /**
   * Writes a value that is whole in itself, or opens an object or an array for its parts to follow.
   */
  private static void begin(@Nullable Object value, Appendable out, ArrayDeque<Open> open)
      throws IOException {
    if (value == null) {
      out.append("null");
    } else if (value instanceof CharSequence text) {
      writeString(text, out);
    } else if (value instanceof Boolean flag) {
      out.append(flag ? "true" : "false");
    } else if (value instanceof Number number) {
      out.append(number(number));
    } else if (value instanceof Map<?, ?> || value instanceof Iterable<?>) {
      if (open.size() >= ENDLESS_DEPTH) {
        throw new IllegalArgumentException("the value is nested without end: it holds itself");
      }

      if (value instanceof Map<?, ?> object) {
        out.append('{');
        open.addLast(new Open(object.entrySet().iterator(), true));
      } else {
        out.append('[');
        open.addLast(new Open(((Iterable<?>) value).iterator(), false));
      }
    } else {
      throw new IllegalArgumentException("JSON has no form for a " + value.getClass().getName());
    }
  }

  /**
   * Writes a string as a JSON string, quoted and escaped.
   *
   * @param text the string.
   * @param out where the text goes.
   * @throws IOException if {@code out} fails.
   */
  public static void writeString(CharSequence text, Appendable out) throws IOException {
    out.append('"');

    for (int i = 0; i < text.length(); i++) {
      char c = text.charAt(i);

      switch (c) {
        case '"' -> out.append("\\\"");
        case '\\' -> out.append("\\\\");
        case '\n' -> out.append("\\n");
        case '\r' -> out.append("\\r");
        case '\t' -> out.append("\\t");
        case '\b' -> out.append("\\b");
        case '\f' -> out.append("\\f");
        default -> {
          if (c < 0x20 || isUnpaired(text, i)) {
            // A control character, which JSON forbids bare, or half of a surrogate pair, which no
            // encoding of the text could carry.
            escape(c, out);
          } else {
            out.append(c);
          }
        }
      }
    }

    out.append('"');
  }

  private static boolean isUnpaired(CharSequence text, int at) {
    char c = text.charAt(at);

    if (Character.isHighSurrogate(c)) {
      return at + 1 >= text.length() || !Character.isLowSurrogate(text.charAt(at + 1));
    }

    if (Character.isLowSurrogate(c)) {
      return at == 0 || !Character.isHighSurrogate(text.charAt(at - 1));
    }

    return false;
  }

  private static void escape(char c, Appendable out) throws IOException {
    out.append("\\u");
    out.append(HEX[c >> 12 & 0xF]);
    out.append(HEX[c >> 8 & 0xF]);
    out.append(HEX[c >> 4 & 0xF]);
    out.append(HEX[c & 0xF]);
  }

  private static String number(Number number) {
    if (number instanceof Double || number instanceof Float) {
      double value = number.doubleValue();

      if (Double.isNaN(value) || Double.isInfinite(value)) {
        throw new IllegalArgumentException("JSON has no form for " + value);
      }

      return number.toString();
    }

    if (number instanceof BigDecimal decimal) {
      return decimal.toString();
    }

    if (number instanceof Integer
        || number instanceof Long
        || number instanceof Short
        || number instanceof Byte
        || number instanceof BigInteger) {
      return number.toString();
    }

    throw new IllegalArgumentException("JSON has no form for a " + number.getClass().getName());
  }

  /** One pass over a text, from its start to its end. */
  private static final class Reader {

    private final String text;
    private final int maxValues;

    private int position;
    private int values;

    Reader(String text, int maxValues) {
      this.text = text;
      this.maxValues = maxValues;
    }

    JsonException failure(String what) {
      return new JsonException(what, position);
    }

    void skipWhitespace() {
      while (position < text.length()) {
        char c = text.charAt(position);

        if (c != ' ' && c != '\t' && c != '\n' && c != '\r') {
          return;
        }

        position++;
      }
    }

    @Nullable Object value(int depth) throws JsonException {
      if (position >= text.length()) {
        throw failure("the text ends where a value should be");
      }

      // Counted before anything is made of it, so that a text is given up without its next value.
      if (values >= maxValues) {
        throw new JsonException(
            "the text holds more than " + maxValues + " values", position, true);
      }

      values++;

      char c = text.charAt(position);

      return switch (c) {
        case '{' -> object(depth);
        case '[' -> array(depth);
        case '"' -> string();
        case 't' -> literal("true", Boolean.TRUE);
        case 'f' -> literal("false", Boolean.FALSE);
        case 'n' -> literal("null", null);
        default -> {
          if (c == '-' || (c >= '0' && c <= '9')) {
            yield number();
          }

          throw failure("no value starts with '" + c + "'");
        }
      };
    }

    private @Nullable Object literal(String word, @Nullable Object value) throws JsonException {
      if (!text.startsWith(word, position)) {
        throw failure("expected " + word);
      }

      position += word.length();

      return value;
    }

    private Map<String, Object> object(int depth) throws JsonException {
      if (depth >= MAX_DEPTH) {
        throw failure("the text is nested deeper than " + MAX_DEPTH + " levels");
      }

      Map<String, @Nullable Object> members = new LinkedHashMap<>();

      position++;
      skipWhitespace();

      if (peek() == '}') {
        position++;

        return unchecked(members);
      }

      while (true) {
        skipWhitespace();

        if (peek() != '"') {
          throw failure("an object's member starts with its name, a string");
        }

        String name = string();

        if (members.containsKey(name)) {
          throw failure("the object names \"" + name + "\" twice");
        }

        skipWhitespace();

        if (peek() != ':') {
          throw failure("expected ':' after a member's name");
        }

        position++;
        skipWhitespace();

        members.put(name, value(depth + 1));

        skipWhitespace();

        char next = peek();

        position++;

        if (next == '}') {
          return unchecked(members);
        }

        if (next != ',') {
          position--;

          throw failure("expected ',' or '}' in an object");
        }
      }
    }

    /**
     * A map that holds nulls for JSON's nulls, seen as the map of values that callers treat it as.
     */
    @SuppressWarnings("unchecked")
    private static Map<String, Object> unchecked(Map<String, @Nullable Object> members) {
      return (Map<String, Object>) (Map<String, ?>) members;
    }

    private List<@Nullable Object> array(int depth) throws JsonException {
      if (depth >= MAX_DEPTH) {
        throw failure("the text is nested deeper than " + MAX_DEPTH + " levels");
      }

      List<@Nullable Object> elements = new ArrayList<>();

      position++;
      skipWhitespace();

      if (peek() == ']') {
        position++;

        return elements;
      }

      while (true) {
        skipWhitespace();

        elements.add(value(depth + 1));

        skipWhitespace();

        char next = peek();

        position++;

        if (next == ']') {
          return elements;
        }

        if (next != ',') {
          position--;

          throw failure("expected ',' or ']' in an array");
        }
      }
    }

    /**
     * The character at the position, or a character no JSON token starts or ends with if the text
     * is over.
     */
    private char peek() {
      return position < text.length() ? text.charAt(position) : '\0';
    }

    private String string() throws JsonException {
      StringBuilder out = null;

      position++;

      int start = position;

      while (true) {
        if (position >= text.length()) {
          throw failure("the text ends inside a string");
        }

        char c = text.charAt(position);

        if (c == '"') {
          String rest = text.substring(start, position);

          position++;

          return out == null ? rest : out.append(rest).toString();
        }

        if (c < 0x20) {
          throw failure("a control character must be escaped inside a string");
        }

        if (c == '\\') {
          if (out == null) {
            out = new StringBuilder();
          }

          out.append(text, start, position);
          position++;

          out.append(escaped());

          start = position;
        } else {
          position++;
        }
      }
    }

    private char escaped() throws JsonException {
      if (position >= text.length()) {
        throw failure("the text ends inside an escape");
      }

      char c = text.charAt(position++);

      return switch (c) {
        case '"' -> '"';
        case '\\' -> '\\';
        case '/' -> '/';
        case 'b' -> '\b';
        case 'f' -> '\f';
        case 'n' -> '\n';
        case 'r' -> '\r';
        case 't' -> '\t';
        case 'u' -> unicode();
        default -> {
          position--;

          throw failure("there is no escape \\" + c);
        }
      };
    }

    private char unicode() throws JsonException {
      if (position + 4 > text.length()) {
        throw failure("a \\u escape takes four hexadecimal digits");
      }

      int value = 0;

      for (int i = 0; i < 4; i++) {
        int digit = Character.digit(text.charAt(position + i), 16);

        // Character.digit knows digits of other scripts too. JSON's are ASCII.
        if (digit < 0 || text.charAt(position + i) > 'f') {
          throw failure("a \\u escape takes four hexadecimal digits");
        }

        value = value << 4 | digit;
      }

      position += 4;

      return (char) value;
    }

    private Number number() throws JsonException {
      int start = position;
      boolean whole = true;

      if (peek() == '-') {
        position++;
      }

      if (peek() == '0') {
        position++;
      } else if (peek() >= '1' && peek() <= '9') {
        digits();
      } else {
        throw failure("a number needs a digit here");
      }

      if (peek() == '.') {
        whole = false;
        position++;

        if (!isDigit(peek())) {
          throw failure("a number needs a digit after its point");
        }

        digits();
      }

      if (peek() == 'e' || peek() == 'E') {
        whole = false;
        position++;

        if (peek() == '+' || peek() == '-') {
          position++;
        }

        if (!isDigit(peek())) {
          throw failure("a number needs a digit in its exponent");
        }

        digits();
      }

      if (position - start > MAX_NUMBER_LENGTH) {
        position = start;

        throw failure("the number is written in more than " + MAX_NUMBER_LENGTH + " characters");
      }

      String written = text.substring(start, position);

      if (!whole) {
        try {
          return new BigDecimal(written);
        } catch (NumberFormatException e) {
          // An exponent beyond what any number here could mean.
          position = start;

          throw failure("the number's exponent is out of range");
        }
      }

      // Up to eighteen digits and a sign always fit a long.
      if (written.length() <= 18) {
        return Long.parseLong(written);
      }

      BigInteger exact = new BigInteger(written);

      return exact.bitLength() <= 63 ? (Number) exact.longValueExact() : exact;
    }

    private void digits() {
      while (isDigit(peek())) {
        position++;
      }
    }

    private static boolean isDigit(char c) {
      return c >= '0' && c <= '9';
    }
  }
}
