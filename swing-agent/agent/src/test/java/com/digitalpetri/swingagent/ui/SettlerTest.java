package com.digitalpetri.swingagent.ui;

import static com.digitalpetri.swingagent.ui.Failures.assertFails;
import static com.digitalpetri.swingagent.ui.Stage.arguments;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.digitalpetri.swingagent.ui.ToolException.Code;
import java.awt.EventQueue;
import java.awt.FlowLayout;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import javax.swing.JButton;
import javax.swing.JLabel;
import javax.swing.Timer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** What {@code settle} waits for, how long, and what it says when it gives up. */
class SettlerTest {

  private Stage stage;
  private SwingDriver driver;
  private JLabel clock;

  @BeforeEach
  void openStage() {
    stage = Stage.open();
    driver = stage.driver();

    stage.window(
        "Sample",
        content -> {
          clock = new JLabel("0");
          clock.setName("clock");

          content.setLayout(new FlowLayout());
          content.add(new JButton("Refresh"));
          content.add(clock);
        });
  }

  @AfterEach
  void closeStage() {
    stage.close();
  }

  // settle may answer only after two reads a pause apart; the test once counted reads exactly and
  // failed one run in six.
  @Test
  void aQuietUiSettlesNoSoonerThanTwoReadsAPauseApart() throws ToolException {
    long start = System.nanoTime();

    Map<String, Object> result = driver.settle(arguments("quiet_ms", 80));

    long elapsedMs = elapsedMs(start);

    assertEquals(true, result.get("settled"));

    // At least two reads with a pause between them. How many more there were depends on what else
    // was on
    // the event queue when each read began, which every test in this JVM shares, so no number is
    // asserted.
    assertTrue((int) result.get("reads") >= 2, result.toString());
    assertTrue(elapsedMs >= 70, "took " + elapsedMs + " ms");
    assertTrue((long) result.get("elapsedMs") >= 70, result.toString());
  }

  // timeout_ms bounds the whole of a settle, says what was still changing, and never reports longer
  // than it actually waited.
  @Test
  void aUiThatKeepsChangingTimesOutAndSaysWhatWasStillChanging() {
    Timer ticking =
        new Timer(
            20, event -> clock.setText(String.valueOf(Integer.parseInt(clock.getText()) + 1)));

    stage.run(ticking::start);

    try {
      long start = System.nanoTime();

      Map<?, ?> error =
          assertFails(
              Code.TIMEOUT, () -> driver.settle(arguments("timeout_ms", 250, "quiet_ms", 60)));

      long measuredMs = elapsedMs(start);
      long reportedMs = (long) error.get("elapsedMs");

      assertTrue(String.valueOf(error.get("changed")).contains("name=clock"), error.toString());
      assertTrue(
          measuredMs >= 150 && measuredMs < 3000,
          "timeout_ms of 250 held the call for " + measuredMs + " ms");
      assertTrue(reportedMs <= measuredMs, "it says " + reportedMs + " ms and took " + measuredMs);
      assertTrue(reportedMs >= 60, error.toString());
      assertTrue((int) error.get("reads") >= 2, error.toString());

      String message = String.valueOf(error.get("message"));
      assertTrue(message.contains("after " + reportedMs + " ms"), message);
      assertFalse(message.contains("within 250 ms"), message);
    } finally {
      stage.run(ticking::stop);
    }
  }

  // A settle whose time could not hold two reads a pause apart failed at once after one read and
  // said it had waited.
  @Test
  void theTimeoutMustLeaveRoomForTwoReadsAndThePauseBetweenThem() throws ToolException {
    // In bounds, each of them, and together impossible: two reads 5 s apart can't fit in the
    // default 5 s.
    Map<?, ?> error =
        assertFails(Code.INVALID_ARGUMENT, () -> driver.settle(arguments("quiet_ms", 5000)));

    assertTrue(
        String.valueOf(error.get("message")).contains("must be at least quiet_ms (5000) plus 100"),
        error.toString());

    // A call that, accepted, failed at once after one read and said it had waited 101 ms.
    assertFails(
        Code.INVALID_ARGUMENT, () -> driver.settle(arguments("timeout_ms", 101, "quiet_ms", 100)));

    assertFails(
        Code.INVALID_ARGUMENT, () -> driver.settle(arguments("timeout_ms", 199, "quiet_ms", 100)));
    assertFails(Code.INVALID_ARGUMENT, () -> driver.settle(arguments("timeout_ms", 100)));
    assertFails(
        Code.INVALID_ARGUMENT, () -> driver.settle(arguments("timeout_ms", 99, "quiet_ms", 10)));

    // The least that is allowed is enough to settle a quiet UI.
    assertEquals(true, driver.settle(arguments("timeout_ms", 2000, "quiet_ms", 20)).get("settled"));
  }

  // A busy event thread that did not take a later read made settle answer edt_timeout where it had
  // only given up.
  @Test
  void aLaterReadTheEventThreadDoesNotTakeIsTheWaitGivingUpAndNotTheCallUnanswered()
      throws Exception {
    CountDownLatch release = new CountDownLatch(1);

    Timer ticking =
        new Timer(
            20, event -> clock.setText(String.valueOf(Integer.parseInt(clock.getText()) + 1)));

    // Reads are answered for a while, and then the application keeps its event thread past the
    // call's end.
    Timer holding = new Timer(100, event -> await(release));
    holding.setRepeats(false);

    stage.run(() -> {
      ticking.start();
      holding.start();
    });

    try {
      Map<?, ?> error =
          assertFails(
              Code.TIMEOUT, () -> driver.settle(arguments("timeout_ms", 300, "quiet_ms", 50)));

      // What the reads that were answered saw: the UI was changing, and had not settled.
      assertTrue(((Number) error.get("reads")).intValue() >= 2, error.toString());
      assertTrue(String.valueOf(error.get("changed")).contains("name=clock"), error.toString());

      // And what kept the last read from being answered.
      assertTrue(
          String.valueOf(error.get("stuckAt")).contains("SettlerTest.await"), error.toString());
    } finally {
      release.countDown();

      stage.run(ticking::stop);
    }
  }

  // timeout_ms bounds the whole call, an event thread that does not answer included.
  @Test
  void anEventThreadThatDoesNotAnswerDoesNotHoldTheCallPastItsTimeout() throws Exception {
    CountDownLatch release = new CountDownLatch(1);

    EventQueue.invokeLater(() -> await(release));

    try {
      long start = System.nanoTime();

      Map<?, ?> error =
          assertFails(
              Code.EDT_TIMEOUT, () -> driver.settle(arguments("timeout_ms", 150, "quiet_ms", 30)));

      long elapsedMs = elapsedMs(start);

      // A tool that changes nothing does not say whether its work had started: only an action's
      // caller has to look before trying again.
      assertFalse(error.containsKey("started"), error.toString());
      assertTrue(
          elapsedMs >= 120 && elapsedMs < 3000,
          "timeout_ms of 150 held the call for " + elapsedMs + " ms");
    } finally {
      release.countDown();
    }
  }

  private static long elapsedMs(long startNanos) {
    return (System.nanoTime() - startNanos) / 1_000_000;
  }

  private static void await(CountDownLatch latch) {
    try {
      assertTrue(latch.await(10, TimeUnit.SECONDS));
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
    }
  }
}
