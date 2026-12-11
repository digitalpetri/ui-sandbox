package com.digitalpetri.swingagent.ui;

import com.digitalpetri.swingagent.ui.Bounds.OfInteger;
import com.digitalpetri.swingagent.ui.Bounds.OfNumber;
import com.digitalpetri.swingagent.ui.ToolException.Code;
import java.awt.Dimension;
import java.awt.Point;
import java.awt.Rectangle;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import org.jspecify.annotations.Nullable;

/**
 * A tool call's arguments, with typed and range-checked access.
 *
 * <p>The server checks arguments against a tool's schema before the tool runs. These checks repeat
 * that, so that the tools hold their own bounds whoever calls them.
 *
 * <p>A number is compared exactly, as it was written. It is never rounded first: a number just
 * outside a bound is outside it, and one with a fraction is no integer, however small the fraction.
 */
public final class Arguments {

  private final Map<String, Object> values;

  /**
   * @param values the arguments as parsed JSON; null stands for none.
   */
  public Arguments(@Nullable Map<String, Object> values) {
    this.values = values != null ? values : Map.of();
  }

  /** The arguments as they came: for a plugin's tool, which reads its own. */
  public Map<String, Object> asGiven() {
    return values;
  }

  /** The names of the arguments that were given. */
  Set<String> names() {
    return values.keySet();
  }

  /** Whether an argument was given at all, whatever its value. */
  boolean has(String key) {
    return values.get(key) != null;
  }

  /** The value under {@code key} as parsed JSON, or null if there is none. */
  @Nullable Object raw(String key) {
    return values.get(key);
  }

  /** The string under {@code key}, or null if there is none. */
  @Nullable String string(String key) throws ToolException {
    Object value = values.get(key);

    if (value == null || value instanceof String) {
      return (String) value;
    }

    throw new ToolException(Code.INVALID_ARGUMENT, key + " must be a string");
  }

  /** The integer under {@code key}, or the bound's default if there is none. */
  int integer(String key, OfInteger bound) throws ToolException {
    Integer value = optionalInteger(key, bound);

    if (value != null) {
      return value;
    }

    if (bound.defaultValue() == null) {
      throw new IllegalStateException(key + " has no default");
    }

    return bound.defaultValue();
  }

  /** The integer under {@code key}, or null if there is none. */
  @Nullable Integer optionalInteger(String key, OfInteger bound) throws ToolException {
    Object value = values.get(key);

    return value != null ? integer(key, value, bound) : null;
  }

  /**
   * Reads a parsed JSON value as an integer within a bound.
   *
   * @param what names the value in the error message.
   */
  static int integer(String what, Object value, OfInteger bound) throws ToolException {
    BigDecimal exact = exact(value);

    if (exact != null && isWithin(exact, bound.minimum(), bound.maximum()) && isWhole(exact)) {
      return exact.intValue();
    }

    throw new ToolException(
        Code.INVALID_ARGUMENT,
        what + " must be an integer from " + bound.minimum() + " to " + bound.maximum());
  }

  /** The number under {@code key}, or the bound's default if there is none. */
  double number(String key, OfNumber bound) throws ToolException {
    Object value = values.get(key);

    if (value == null) {
      return bound.defaultValue();
    }

    BigDecimal exact = exact(value);

    if (exact != null && isWithin(exact, bound.minimum(), bound.maximum())) {
      return exact.doubleValue();
    }

    throw new ToolException(
        Code.INVALID_ARGUMENT,
        key + " must be a number from " + bound.minimum() + " to " + bound.maximum());
  }

  /**
   * A parsed JSON number as exactly the number it is; null for anything else, and for what is no
   * number.
   */
  private static @Nullable BigDecimal exact(Object value) {
    if (value instanceof BigDecimal decimal) {
      return decimal;
    }

    if (value instanceof BigInteger integer) {
      return new BigDecimal(integer);
    }

    if (value instanceof Double || value instanceof Float) {
      double number = ((Number) value).doubleValue();

      return Double.isNaN(number) || Double.isInfinite(number) ? null : BigDecimal.valueOf(number);
    }

    if (value instanceof Long
        || value instanceof Integer
        || value instanceof Short
        || value instanceof Byte) {
      return BigDecimal.valueOf(((Number) value).longValue());
    }

    return null;
  }

  private static boolean isWithin(BigDecimal number, double minimum, double maximum) {
    return number.compareTo(BigDecimal.valueOf(minimum)) >= 0
        && number.compareTo(BigDecimal.valueOf(maximum)) <= 0;
  }

  /** Whether a number has no fraction, however it is written: 5, 5.0 and 5e0 are all whole. */
  private static boolean isWhole(BigDecimal number) {
    return number.signum() == 0 || number.stripTrailingZeros().scale() <= 0;
  }

  /** The boolean under {@code key}; false if there is none. */
  boolean flag(String key) throws ToolException {
    Object value = values.get(key);

    if (value == null || value instanceof Boolean) {
      return Boolean.TRUE.equals(value);
    }

    throw new ToolException(Code.INVALID_ARGUMENT, key + " must be a boolean");
  }

  /** The point under {@code key}, given as {@code [x, y]}; null if there is none. */
  @Nullable Point point(String key) throws ToolException {
    Object value = values.get(key);

    if (value == null) {
      return null;
    }

    if (value instanceof List<?> pair
        && pair.size() == 2
        && pair.get(0) != null
        && pair.get(1) != null) {
      return new Point(
          integer(key + "[0]", pair.get(0), Bounds.COORDINATE),
          integer(key + "[1]", pair.get(1), Bounds.COORDINATE));
    }

    throw new ToolException(Code.INVALID_ARGUMENT, key + " must be [x, y]");
  }

  /** The size under {@code key}, given as {@code [width, height]}; null if there is none. */
  @Nullable Dimension size(String key) throws ToolException {
    List<Integer> numbers = integers(key, 2, "[width, height]");

    return numbers != null ? new Dimension(numbers.get(0), numbers.get(1)) : null;
  }

  /**
   * The rectangle under {@code key}, given as {@code [x, y, width, height]}; null if there is none.
   */
  @Nullable Rectangle rectangle(String key) throws ToolException {
    List<Integer> numbers = integers(key, 4, "[x, y, width, height]");

    return numbers != null
        ? new Rectangle(numbers.get(0), numbers.get(1), numbers.get(2), numbers.get(3))
        : null;
  }

  /** So many whole numbers from 0 up under {@code key}; null if there is nothing under it. */
  private @Nullable List<Integer> integers(String key, int count, String form)
      throws ToolException {
    Object value = values.get(key);

    if (value == null) {
      return null;
    }

    if (!(value instanceof List<?> given) || given.size() != count) {
      throw new ToolException(Code.INVALID_ARGUMENT, key + " must be " + form);
    }

    List<Integer> numbers = new ArrayList<>();

    for (int i = 0; i < count; i++) {
      Object one = given.get(i);

      // Asked of each in turn: a list that can't hold a null can't be asked whether it holds one.
      if (one == null) {
        throw new ToolException(Code.INVALID_ARGUMENT, key + " must be " + form);
      }

      numbers.add(integer(key + "[" + i + "]", one, Bounds.COORDINATE));
    }

    return numbers;
  }

  /** The strings under {@code key}; null if there are none. An empty array is turned down. */
  @Nullable List<String> strings(String key) throws ToolException {
    Object value = values.get(key);

    if (value == null) {
      return null;
    }

    if (value instanceof List<?> list
        && !list.isEmpty()
        && list.stream().allMatch(String.class::isInstance)) {
      return list.stream().map(String.class::cast).toList();
    }

    throw new ToolException(Code.INVALID_ARGUMENT, key + " must be a non-empty array of strings");
  }

  /**
   * The enum constant whose lower-case name is under {@code key}, or {@code defaultValue} if there
   * is none.
   */
  <E extends Enum<E>> E choice(String key, Class<E> type, E defaultValue) throws ToolException {
    E choice = optionalChoice(key, type);

    return choice != null ? choice : defaultValue;
  }

  /** The enum constant whose lower-case name is under {@code key}, or null if there is none. */
  <E extends Enum<E>> @Nullable E optionalChoice(String key, Class<E> type) throws ToolException {
    String value = string(key);

    if (value == null) {
      return null;
    }

    for (E constant : type.getEnumConstants()) {
      if (constant.name().toLowerCase(Locale.ROOT).equals(value)) {
        return constant;
      }
    }

    String allowed = Arrays.toString(type.getEnumConstants()).toLowerCase(Locale.ROOT);

    throw new ToolException(Code.INVALID_ARGUMENT, key + " must be one of " + allowed);
  }

  /** The object under {@code key} as arguments of its own, or null if there is none. */
  @Nullable Arguments object(String key) throws ToolException {
    Object value = values.get(key);

    if (value == null) {
      return null;
    }

    if (value instanceof Map<?, ?> map) {
      return new Arguments(strictlyKeyed(map));
    }

    throw new ToolException(Code.INVALID_ARGUMENT, key + " must be an object");
  }

  /** Parsed JSON objects always have string keys; the cast only says so. */
  @SuppressWarnings("unchecked")
  static Map<String, Object> strictlyKeyed(Map<?, ?> object) {
    return (Map<String, Object>) object;
  }
}
