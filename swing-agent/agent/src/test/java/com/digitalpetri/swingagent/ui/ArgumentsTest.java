package com.digitalpetri.swingagent.ui;

import static com.digitalpetri.swingagent.ui.Failures.assertFails;
import static org.junit.jupiter.api.Assertions.assertEquals;

import com.digitalpetri.swingagent.ui.ToolException.Code;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class ArgumentsTest {

  // Read through a double, 500.0000000000001 rounded into the bound it is outside of, and
  // 7.0000000000000001 into an integer.
  @Test
  void aNumberIsComparedExactlyAsItWasWrittenAndNeverRoundedFirst() throws ToolException {
    // Numbers as the agent's JSON reader hands them over: exact, whatever their size.
    assertEquals(7, integer(7L));
    assertEquals(7, integer(new BigInteger("7")));
    assertEquals(7, integer(new BigDecimal("7.000")));
    assertEquals(500, integer(new BigDecimal("5E+2")));

    // Rounded to a double, each of these is a whole number inside the bound. None of them is.
    for (Number close :
        List.<Number>of(
            new BigDecimal("7.0000000000000000000000001"),
            new BigDecimal("500.0000000000000000000000001"),
            new BigDecimal("0.9999999999999999999999999"))) {

      assertFails(Code.INVALID_ARGUMENT, () -> integer(close));
    }

    // Too large for any double to tell from infinity, or for a long.
    assertFails(Code.INVALID_ARGUMENT, () -> integer(new BigDecimal("1E+400")));
    assertFails(Code.INVALID_ARGUMENT, () -> integer(new BigDecimal("-1E+400")));
    assertFails(
        Code.INVALID_ARGUMENT, () -> integer(new BigInteger("123456789012345678901234567890")));
    assertFails(Code.INVALID_ARGUMENT, () -> integer(Long.MAX_VALUE));

    // What is no number at all.
    assertFails(Code.INVALID_ARGUMENT, () -> integer(Double.NaN));
    assertFails(Code.INVALID_ARGUMENT, () -> integer(Double.POSITIVE_INFINITY));

    assertEquals(1.0, number(new BigDecimal("1.00000000000000000000")));
    assertEquals(0.05, number(new BigDecimal("0.05")));
    assertFails(Code.INVALID_ARGUMENT, () -> number(new BigDecimal("1.0000000000000000000000001")));
    assertFails(Code.INVALID_ARGUMENT, () -> number(new BigDecimal("0.0499999999999999999999999")));
    assertFails(Code.INVALID_ARGUMENT, () -> number(new BigDecimal("1E+400")));
    assertFails(Code.INVALID_ARGUMENT, () -> number(Double.NaN));
  }

  private static int integer(Number value) throws ToolException {
    return new Arguments(Map.of("limit", value)).integer("limit", Bounds.LOCATE_LIMIT);
  }

  private static double number(Number value) throws ToolException {
    return new Arguments(Map.of("scale", value)).number("scale", Bounds.SCALE);
  }
}
