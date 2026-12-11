package com.digitalpetri.swingagent.testing;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;

/**
 * What the JDK's HTTP server answers by itself, before the agent is asked and so before any token:
 * one line of HTML for each request it will not pass on.
 *
 * <p>The words are the JDK's and change with its updates, on Java 17 and on Java 25 alike: measured
 * on nine updates, they changed twice, and the same way in both lines. So the list is held for the
 * updates on which it was measured, and for no other: on an update that is not named here a test
 * can hold only what holds on every one, that no answer names a product or a version.
 */
public final class JdksOwnAnswers {

  private static final String NOT_FOUND = "<h1>404 Not Found</h1>No context found for request";
  private static final String BAD_REQUEST = "<h1>400 Bad Request</h1>";

  /** A request the endpoint never sees, as the text a client sends. */
  private static final String DOUBLE_SLASH =
      "POST //mcp HTTP/1.1\r\nHost: x\r\nContent-Length: 0\r\n\r\n";

  private static final String ASTERISK = "OPTIONS * HTTP/1.1\r\nHost: x\r\n\r\n";
  private static final String EMPTY_PATH = "GET  HTTP/1.1\r\nHost: x\r\n\r\n";
  private static final String NO_HTTP_AT_ALL = "this is not a request\r\n\r\n";
  private static final String NO_VERSION = "POST /mcp\r\n\r\n";
  private static final String NUL_BYTES = "\0\0\0\0\r\n\r\n";
  private static final String NO_HOST = "POST /mcp HTTP/1.1\r\nContent-Length: 0\r\n\r\n";
  private static final String NO_COLON = "POST /mcp HTTP/1.1\r\nHost x\r\n\r\n";
  private static final String NO_ADDRESS =
      "POST /%zz HTTP/1.1\r\nHost: x\r\nContent-Length: 0\r\n\r\n";
  private static final String HALF_AN_ESCAPE =
      "POST /mcp% HTTP/1.1\r\nHost: x\r\nContent-Length: 0\r\n\r\n";

  /** The updates the lists were measured on, by the first three numbers of their version. */
  private static final List<String> FIRST_UPDATES =
      List.of("17.0.17", "17.0.18", "17.0.19", "25.0.3");

  private static final List<String> SECOND_UPDATES = List.of("17.0.20", "25.0.4");

  private static final List<String> THIRD_UPDATES = List.of("17.0.21", "25.0.5");

  private static final Pattern UPDATE = Pattern.compile("(\\d+)\\.(\\d+)\\.(\\d+)");

  private JdksOwnAnswers() {}

  /**
   * The requests and the bodies of their answers on one update of the JDK.
   *
   * @param javaVersion a Java version, as {@code java.version} or the first line of {@code java
   *     -version} has it.
   * @return each request with the body it is answered with, or null if the list is not held for
   *     that update.
   */
  public static @Nullable Map<String, String> on(String javaVersion) {
    Matcher update = UPDATE.matcher(javaVersion);

    if (!update.find()) {
      return null;
    }

    if (FIRST_UPDATES.contains(update.group())) {
      return first();
    }

    if (SECOND_UPDATES.contains(update.group())) {
      return second();
    }

    return THIRD_UPDATES.contains(update.group()) ? third() : null;
  }

  /** Every request either list holds, for a test that can check only what holds on every update. */
  public static List<String> requests() {
    return List.copyOf(third().keySet());
  }

  /** The updates the lists are held for, to tell whoever runs a test on another. */
  public static String updatesHeld() {
    return String.join(", ", FIRST_UPDATES)
        + ", "
        + String.join(", ", SECOND_UPDATES)
        + ", "
        + String.join(", ", THIRD_UPDATES);
  }

  /** What every update answers alike. */
  private static Map<String, String> onEveryUpdate() {
    Map<String, String> answers = new LinkedHashMap<>();

    answers.put(ASTERISK, NOT_FOUND);
    answers.put(EMPTY_PATH, NOT_FOUND);
    answers.put(NO_VERSION, BAD_REQUEST + "Bad request line");

    answers.put(
        "POST /mcp HTTP/1.1\r\nHost: x\r\nContent-Length: abc\r\n\r\n",
        BAD_REQUEST + "NumberFormatException thrown");
    answers.put(
        "POST /mcp HTTP/1.1\r\nHost: x\r\nContent-Length: " + "1".repeat(30) + "\r\n\r\n",
        BAD_REQUEST + "NumberFormatException thrown");
    answers.put(
        "POST /mcp HTTP/1.1\r\nHost: x\r\nContent-Length: -1\r\n\r\n",
        BAD_REQUEST + "Illegal Content-Length value");

    // Two lengths, whether or not they agree, and a length beside chunks.
    answers.put(
        "POST /mcp HTTP/1.1\r\nHost: x\r\nContent-Length: 2\r\nContent-Length: 3\r\n\r\n{}",
        BAD_REQUEST + "Conflicting or malformed headers detected");
    answers.put(
        "POST /mcp HTTP/1.1\r\nHost: x\r\nContent-Length: 2\r\nContent-Length: 2\r\n\r\n{}",
        BAD_REQUEST + "Conflicting or malformed headers detected");
    answers.put(
        "POST /mcp HTTP/1.1\r\nHost: x\r\nContent-Length: 2\r\nTransfer-Encoding: chunked\r\n\r\n"
            + "2\r\n{}\r\n0\r\n\r\n",
        BAD_REQUEST + "Conflicting or malformed headers detected");

    answers.put(
        "POST /mcp HTTP/1.1\r\nHost: x\r\nTransfer-Encoding: gzip\r\n\r\n",
        "<h1>501 Not Implemented</h1>Unsupported Transfer-Encoding value");

    return answers;
  }

  /** The first: a request with no Host header is passed on, and asked for the token. */
  private static Map<String, String> first() {
    Map<String, String> answers = onEveryUpdate();

    answers.put(DOUBLE_SLASH, NOT_FOUND);
    answers.put(NO_HTTP_AT_ALL, NOT_FOUND);
    answers.put(NUL_BYTES, BAD_REQUEST + "Bad request line");
    answers.put(NO_COLON, BAD_REQUEST + "Header key contains illegal characters");
    answers.put(NO_ADDRESS, BAD_REQUEST + "URISyntaxException thrown");
    answers.put(HALF_AN_ESCAPE, BAD_REQUEST + "URISyntaxException thrown");

    return answers;
  }

  /** The second: an address that is none is said to be none, and no exception is named for it. */
  private static Map<String, String> second() {
    Map<String, String> answers = first();

    answers.put(DOUBLE_SLASH, BAD_REQUEST + "Bad request URI");
    answers.put(NO_ADDRESS, BAD_REQUEST + "Bad request URI");
    answers.put(HALF_AN_ESCAPE, BAD_REQUEST + "Bad request URI");

    return answers;
  }

  /**
   * The third: a request with no Host header is the JDK's to refuse, and its head is read more
   * strictly.
   */
  private static Map<String, String> third() {
    Map<String, String> answers = second();

    answers.put(NO_HTTP_AT_ALL, BAD_REQUEST + "Missing Host header");
    answers.put(NO_HOST, BAD_REQUEST + "Missing Host header");
    answers.put(NUL_BYTES, BAD_REQUEST + "Unexpected start of request line");
    answers.put(NO_COLON, BAD_REQUEST + "Failed to parse headers: Missing field separator");

    return answers;
  }
}
