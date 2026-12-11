package com.digitalpetri.swingagent.server;

import com.digitalpetri.swingagent.protocol.Fields;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.jspecify.annotations.Nullable;

/**
 * Checks a tool's arguments against the tool's input schema, before the tool runs.
 *
 * <p>It knows the part of JSON Schema that the agent's own schemas are written in, and nothing
 * more: {@code type}, {@code properties}, {@code required}, {@code additionalProperties: false},
 * {@code enum}, {@code minimum}, {@code maximum}, {@code maxLength}, {@code items}, {@code
 * minItems}, {@code maxItems} and {@code anyOf}. {@link #KEYWORDS} lists them, and a test holds
 * every schema the agent serves to that list, so that a keyword this does not check can't be
 * published as if it were enforced.
 *
 * <p>The tools check their arguments themselves as well. This is what makes the published schema
 * true for what the tools never look at: an argument that is not in the schema at all.
 */
final class SchemaCheck {

  /** Every keyword a schema may use: the ones checked here, and the two that only describe. */
  static final Set<String> KEYWORDS =
      Set.of(
          "type",
          "properties",
          "required",
          "additionalProperties",
          "enum",
          "minimum",
          "maximum",
          "maxLength",
          "items",
          "minItems",
          "maxItems",
          "anyOf",
          "description",
          "default");

  private SchemaCheck() {}

  /**
   * @param schema a schema written in {@link #KEYWORDS}.
   * @param value the parsed JSON to check.
   * @return what is wrong with the value, as a sentence that names the place; null if nothing is.
   */
  static @Nullable String violation(Map<String, Object> schema, @Nullable Object value) {
    return violation(schema, value, "");
  }

  private static @Nullable String violation(Map<?, ?> schema, @Nullable Object value, String at) {
    if (schema.get("anyOf") instanceof List<?> alternatives) {
      String first = null;

      for (Object alternative : alternatives) {
        String wrong = violation((Map<?, ?>) alternative, value, at);

        if (wrong == null) {
          return null;
        }

        // The alternative that takes this kind of value says best what is wrong with it.
        if (first == null || isOfType(((Map<?, ?>) alternative).get("type"), value)) {
          first = wrong;
        }
      }

      return first;
    }

    Object type = schema.get("type");

    if (type != null && !isOfType(type, value)) {
      return name(at) + " must be " + named(type) + ", and is " + describe(value);
    }

    if (schema.get("enum") instanceof List<?> allowed && !allowed.contains(value)) {
      return name(at) + " must be one of " + allowed + ", and is " + describe(value);
    }

    if (value instanceof Number number) {
      return outOfRange(schema, number, at);
    }

    if (value instanceof String text
        && schema.get("maxLength") instanceof Number most
        && text.codePointCount(0, text.length()) > most.longValue()) {
      return name(at)
          + " may be at most "
          + most
          + " characters, and is "
          + text.codePointCount(0, text.length());
    }

    if (value instanceof List<?> elements) {
      return inArray(schema, elements, at);
    }

    if (value instanceof Map<?, ?> members) {
      return inObject(schema, members, at);
    }

    return null;
  }

  private static @Nullable String outOfRange(Map<?, ?> schema, Number number, String at) {
    BigDecimal exact = exact(number);

    if (schema.get("minimum") instanceof Number least && exact.compareTo(exact(least)) < 0) {
      return name(at) + " must be at least " + least + ", and is " + number;
    }

    if (schema.get("maximum") instanceof Number most && exact.compareTo(exact(most)) > 0) {
      return name(at) + " must be at most " + most + ", and is " + number;
    }

    return null;
  }

  private static @Nullable String inArray(Map<?, ?> schema, List<?> elements, String at) {
    if (schema.get("minItems") instanceof Number least && elements.size() < least.intValue()) {
      return name(at) + " must hold at least " + least + ", and holds " + elements.size();
    }

    if (schema.get("maxItems") instanceof Number most && elements.size() > most.intValue()) {
      return name(at) + " must hold at most " + most + ", and holds " + elements.size();
    }

    if (schema.get(Fields.ITEMS) instanceof Map<?, ?> each) {
      for (int i = 0; i < elements.size(); i++) {
        String wrong = violation(each, elements.get(i), at + "[" + i + "]");

        if (wrong != null) {
          return wrong;
        }
      }
    }

    return null;
  }

  private static @Nullable String inObject(Map<?, ?> schema, Map<?, ?> members, String at) {
    Map<?, ?> properties =
        schema.get("properties") instanceof Map<?, ?> declared ? declared : Map.of();

    if (schema.get("required") instanceof List<?> required) {
      for (Object name : required) {
        if (!members.containsKey(name)) {
          return (at.isEmpty() ? name : at + "." + name) + " is required";
        }
      }
    }

    for (Map.Entry<?, ?> member : members.entrySet()) {
      String place = at.isEmpty() ? String.valueOf(member.getKey()) : at + "." + member.getKey();

      if (properties.get(member.getKey()) instanceof Map<?, ?> property) {
        String wrong = violation(property, member.getValue(), place);

        if (wrong != null) {
          return wrong;
        }
      } else if (Boolean.FALSE.equals(schema.get("additionalProperties"))) {
        return place + " is not an argument" + (at.isEmpty() ? " of this tool" : " here");
      }
    }

    return null;
  }

  /**
   * Whether a value is of a schema's type.
   *
   * @param type the schema's {@code type}: the name of one type, or a list of names, any of which
   *     will do.
   */
  private static boolean isOfType(@Nullable Object type, @Nullable Object value) {
    if (type instanceof List<?> any) {
      return any.stream().anyMatch(one -> isOfType(one, value));
    }

    return switch (String.valueOf(type)) {
      case "object" -> value instanceof Map;
      case "array" -> value instanceof List;
      case "string" -> value instanceof String;
      case "boolean" -> value instanceof Boolean;
      case "number" -> value instanceof Number;
      case "integer" -> value instanceof Number number && isWhole(number);
      case "null" -> value == null;
      default -> false;
    };
  }

  /** A schema's type as a sentence names it: "an integer", or "an integer or a string". */
  private static String named(Object type) {
    List<?> names = type instanceof List<?> any ? any : List.of(type);
    StringBuilder named = new StringBuilder();

    for (Object name : names) {
      named
          .append(named.length() > 0 ? " or " : "")
          .append("aeiou".indexOf(String.valueOf(name).charAt(0)) >= 0 ? "an " : "a ")
          .append(name);
    }

    return named.toString();
  }

  /** Whether a number has no fraction, however it is written: 5, 5.0 and 5e0 are all whole. */
  private static boolean isWhole(Number number) {
    if (number instanceof BigDecimal decimal) {
      return decimal.signum() == 0 || decimal.stripTrailingZeros().scale() <= 0;
    }

    if (number instanceof Double || number instanceof Float) {
      double value = number.doubleValue();

      return !Double.isInfinite(value) && value == Math.rint(value);
    }

    return true;
  }

  private static BigDecimal exact(Number number) {
    if (number instanceof BigDecimal decimal) {
      return decimal;
    }

    if (number instanceof BigInteger integer) {
      return new BigDecimal(integer);
    }

    if (number instanceof Double || number instanceof Float) {
      return BigDecimal.valueOf(number.doubleValue());
    }

    return BigDecimal.valueOf(number.longValue());
  }

  private static String name(String at) {
    return at.isEmpty() ? "the arguments" : at;
  }

  private static String describe(@Nullable Object value) {
    if (value == null) {
      return "null";
    }

    if (value instanceof Map) {
      return "an object";
    }

    if (value instanceof List) {
      return "an array";
    }

    if (value instanceof String text) {
      return text.length() <= 40
          ? "\"" + text + "\""
          : "a string of " + text.length() + " characters";
    }

    return String.valueOf(value);
  }
}
