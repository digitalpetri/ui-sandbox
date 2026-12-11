package com.digitalpetri.swingagent.sample;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

/**
 * What the plant is doing, beside its items: a setpoint that someone writes, a valve that someone
 * turns, and a clock that advances by itself.
 *
 * <p>The setpoint is the application's round trip: written on one face, it is seen on every other.
 * The clock is its value that never goes quiet. Confined to the event dispatch thread.
 */
final class Plant {

  /** A plain decimal number, which is also a number in JSON as it stands. */
  private static final Pattern NUMBER = Pattern.compile("-?(0|[1-9]\\d{0,8})(\\.\\d{1,6})?");

  private final List<Runnable> changeListeners = new ArrayList<>();
  private final List<Runnable> tickListeners = new ArrayList<>();

  private String setpoint = "50";
  private boolean valveOpen;
  private long clock;

  /** The setpoint, as a number is written: no sign it does not need, no zeros that say nothing. */
  String setpoint() {
    return setpoint;
  }

  /**
   * Takes a setpoint as a person typed it.
   *
   * @throws IllegalArgumentException if it is not a number the plant can take. The setpoint stays
   *     as it was.
   */
  void setSetpoint(String typed) {
    String written = written(typed);

    if (!written.equals(setpoint)) {
      setpoint = written;

      changeListeners.forEach(Runnable::run);
    }
  }

  /**
   * A typed number as the plant writes it: {@code 42.50} is {@code 42.5}, and {@code -0} is {@code
   * 0}.
   *
   * @throws IllegalArgumentException if it is no number, or one of more than nine digits before the
   *     point or six after.
   */
  static String written(String typed) {
    String text = typed.trim();

    if (!NUMBER.matcher(text).matches()) {
      throw new IllegalArgumentException("Setpoint must be a number, such as 42.5");
    }

    // The pattern bounds the digits, so writing the number out in full is never long.
    return new BigDecimal(text).stripTrailingZeros().toPlainString();
  }

  boolean isValveOpen() {
    return valveOpen;
  }

  /** Opens the valve if it is closed, and closes it if it is open. */
  void turnValve() {
    valveOpen = !valveOpen;

    changeListeners.forEach(Runnable::run);
  }

  /** How many times the clock has advanced. */
  long clock() {
    return clock;
  }

  /** Advances the clock by one. */
  void tick() {
    clock++;

    tickListeners.forEach(Runnable::run);
  }

  /** Calls {@code listener} whenever the setpoint or the valve has changed. */
  void onChange(Runnable listener) {
    changeListeners.add(listener);
  }

  /** Calls {@code listener} whenever the clock has advanced. */
  void onTick(Runnable listener) {
    tickListeners.add(listener);
  }
}
