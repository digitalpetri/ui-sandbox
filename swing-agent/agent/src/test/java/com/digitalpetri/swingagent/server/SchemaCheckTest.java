package com.digitalpetri.swingagent.server;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.digitalpetri.mcp.json.Json;
import com.digitalpetri.mcp.json.JsonException;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;

/**
 * The check that makes a tool's published schema true: what it lets through, and what it says of
 * the rest.
 */
class SchemaCheckTest {

  // JSON Schema: an integer is any number with no fraction, 7.0 and 7E0 among them.
  @Test
  void anIntegerIsAnyNumberWithNoFractionHoweverItIsWritten() {
    for (String whole : List.of("5", "5.0", "5e0", "50e-1", "0.5e1", "-0", "0.0", "1e3")) {
      assertNull(violation("{\"type\":\"integer\"}", whole), whole);
    }

    for (String fraction :
        List.of("5.5", "5e-1", "0.0000000000000000000000001", "5.0000000000000000000000001")) {
      assertEquals(
          "the arguments must be an integer, and is " + new BigDecimal(fraction),
          violation("{\"type\":\"integer\"}", fraction));
    }
  }

  // A bound compared through a double lets a number just outside it in.
  @Test
  void aNumberIsHeldToItsBoundsExactly() {
    String schema = "{\"type\":\"integer\",\"minimum\":100,\"maximum\":120000}";

    assertNull(violation(schema, "100"));
    assertNull(violation(schema, "120000"));
    assertNull(violation(schema, "1.2e5"));

    assertEquals("the arguments must be at least 100, and is 99", violation(schema, "99"));
    assertEquals(
        "the arguments must be at most 120000, and is 120001", violation(schema, "120001"));

    // Numbers a double could not tell from a bound, or could not hold at all.
    String number = "{\"type\":\"number\",\"minimum\":0.05,\"maximum\":1.0}";

    assertNull(violation(number, "0.05"));
    assertNull(violation(number, "1.00000000000000000000"));
    assertTrue(
        violation(number, "0.0499999999999999999999999999").contains("must be at least 0.05"));
    assertTrue(violation(number, "1.0000000000000000000000000001").contains("must be at most 1.0"));
    assertTrue(violation(number, "1e400").contains("must be at most 1.0"));
    assertTrue(violation(number, "-1e400").contains("must be at least 0.05"));
    assertTrue(
        violation(schema, "123456789012345678901234567890").contains("must be at most 120000"));
  }

  // The schema's check and the tools' own reading must agree, or a value one passes the other
  // refuses.
  @Test
  void whatTheToolsHandOverIsHeldToTheSameBounds() {
    // Values as a test or a plugin gives them, which are no parsed JSON: the JDK's boxed numbers.
    Map<String, Object> schema = Map.of("type", "integer", "minimum", 1, "maximum", 10);

    assertNull(SchemaCheck.violation(schema, 10));
    assertNull(SchemaCheck.violation(schema, 10L));
    assertNull(SchemaCheck.violation(schema, 10.0));
    assertNull(SchemaCheck.violation(schema, new BigInteger("10")));
    assertNull(SchemaCheck.violation(schema, new BigDecimal("1E+1")));

    assertEquals("the arguments must be at most 10, and is 11", SchemaCheck.violation(schema, 11));
    assertEquals(
        "the arguments must be an integer, and is 9.5", SchemaCheck.violation(schema, 9.5));
    assertEquals(
        "the arguments must be an integer, and is Infinity",
        SchemaCheck.violation(schema, Double.POSITIVE_INFINITY));
    assertEquals(
        "the arguments must be an integer, and is NaN", SchemaCheck.violation(schema, Double.NaN));
  }

  // JSON Schema counts a string's length in characters, not in UTF-16 units.
  @Test
  void aStringIsHeldToItsLengthInCharactersAndToItsChoices() {
    String schema = "{\"type\":\"string\",\"maxLength\":3}";

    assertNull(violation(schema, "\"abc\""));
    assertEquals(
        "the arguments may be at most 3 characters, and is 4", violation(schema, "\"abcd\""));

    // A character outside the basic plane is one character, though it takes two of Java's.
    assertNull(violation(schema, "\"\\ud83d\\ude00\\ud83d\\ude00\\ud83d\\ude00\""));

    String choice = "{\"type\":\"string\",\"enum\":[\"exact\",\"contains\"]}";

    assertNull(violation(choice, "\"contains\""));
    assertEquals(
        "the arguments must be one of [exact, contains], and is \"regex\"",
        violation(choice, "\"regex\""));
  }

  // An argument the schema does not name would be ignored by the tool, which then does something
  // else than asked.
  @Test
  void anObjectMayHoldOnlyWhatItsSchemaNamesAndMustHoldWhatItRequires() {
    String schema =
        "{\"type\":\"object\",\"properties\":{\"query\":{\"type\":\"object\",\"properties\":"
            + "{\"nth\":{\"type\":\"integer\",\"minimum\":0}},\"additionalProperties\":false},"
            + "\"limit\":{\"type\":\"integer\"}},\"required\":[\"query\"],\"additionalProperties\":false}";

    assertNull(violation(schema, "{\"query\":{}}"));
    assertNull(violation(schema, "{\"query\":{\"nth\":0},\"limit\":5}"));

    assertEquals("query is required", violation(schema, "{}"));
    assertEquals(
        "depth is not an argument of this tool", violation(schema, "{\"query\":{},\"depth\":3}"));
    assertEquals(
        "query.near is not an argument here", violation(schema, "{\"query\":{\"near\":\"x\"}}"));

    // A fault inside is named by its place.
    assertEquals(
        "query.nth must be at least 0, and is -1", violation(schema, "{\"query\":{\"nth\":-1}}"));
    assertEquals(
        "limit must be an integer, and is \"5\"",
        violation(schema, "{\"query\":{},\"limit\":\"5\"}"));

    // An argument given as null is given, and null is no integer.
    assertEquals(
        "limit must be an integer, and is null",
        violation(schema, "{\"query\":{},\"limit\":null}"));
  }

  // JSON Schema: members are allowed unless additionalProperties forbids them.
  @Test
  void anObjectThatDoesNotForbidOtherMembersTakesThem() {
    assertNull(
        violation(
            "{\"type\":\"object\",\"properties\":{\"a\":{\"type\":\"string\"}}}", "{\"b\":1}"));
  }

  // A keyword the check does not know can't be published as if it were enforced.
  @Test
  void everySchemaTheAgentServesIsWrittenInKeywordsThatAreChecked() {
    List<String> unknown = new ArrayList<>();

    SchemasTest.TOOLS.forEach((tool, schema) -> collectUnknownKeywords(tool, schema, unknown));

    // A keyword the check does not know would be published as a rule and enforced by nobody.
    assertEquals(List.of(), unknown);
  }

  private static void collectUnknownKeywords(String at, Map<?, ?> schema, List<String> unknown) {
    for (Map.Entry<?, ?> member : schema.entrySet()) {
      String keyword = String.valueOf(member.getKey());

      if (!SchemaCheck.KEYWORDS.contains(keyword)) {
        unknown.add(at + ": " + keyword);
      }

      if (keyword.equals("properties")) {
        ((Map<?, ?>) member.getValue())
            .forEach((name, property) ->
                collectUnknownKeywords(at + "." + name, (Map<?, ?>) property, unknown));
      } else if (keyword.equals("items")) {
        collectUnknownKeywords(at + "[]", (Map<?, ?>) member.getValue(), unknown);
      } else if (keyword.equals("anyOf")) {
        for (Object alternative : (List<?>) member.getValue()) {
          collectUnknownKeywords(at + "|", (Map<?, ?>) alternative, unknown);
        }
      }
    }
  }

  /** What the check says of a value, both given as JSON text. */
  @SuppressWarnings("unchecked")
  private static @Nullable String violation(String schema, String value) {
    try {
      return SchemaCheck.violation((Map<String, Object>) Json.parse(schema), Json.parse(value));
    } catch (JsonException e) {
      throw new AssertionError("the test's own JSON is wrong: " + e.getMessage(), e);
    }
  }
}
