package com.digitalpetri.swingagent.ui;

import static com.digitalpetri.swingagent.ui.Failures.assertFails;
import static com.digitalpetri.swingagent.ui.Stage.arguments;
import static com.digitalpetri.swingagent.ui.Stage.map;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.digitalpetri.swingagent.ui.ToolException.Code;
import java.awt.EventQueue;
import java.awt.FlowLayout;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import javax.swing.JButton;
import javax.swing.JLabel;
import javax.swing.JTree;
import javax.swing.Timer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * A wait for something specific, in one bounded call: a caller says what the matches of a query are
 * to be, and the agent looks until they are or the time is up.
 */
class WaitingInOneCallTest {

  private Stage stage;
  private SwingDriver driver;

  private JButton apply;
  private JLabel status;
  private JLabel busy;

  /** How long the application takes, each time it is asked what one of its labels shows. */
  private volatile int slownessMs;

  @BeforeEach
  void openStage() {
    stage = Stage.open();

    stage.window(
        "Sample",
        content -> {
          apply = new JButton("Apply");
          apply.setName("apply");
          apply.setEnabled(false);

          status = new JLabel("Working");
          status.setName("status");

          // A label that takes its time to say what it shows, when a test has it do so: a look is
          // then slow.
          busy =
              new JLabel("Busy") {
                @Override
                public String getText() {
                  pause(slownessMs);

                  return super.getText();
                }
              };
          busy.setName("busy");

          JTree tree = new JTree();
          tree.setName("tree");

          content.setLayout(new FlowLayout());
          content.add(apply);
          content.add(new JButton("Cancel"));
          content.add(status);
          content.add(busy);
          content.add(tree);
        });

    driver = stage.driver();
  }

  @AfterEach
  void closeStage() {
    stage.close();
  }

  // A client reads waitedMs from a wait that ends as it should; each look is a turn of its own.
  @Test
  void aWaitLooksUntilWhatItWaitsForIsSoAndSaysHowLongThatTook() throws ToolException {
    // Shortly from now the button is enabled, the status says Done, and the busy label is gone.
    after(
        80,
        () -> {
          apply.setEnabled(true);
          status.setText("Done");
          busy.setVisible(false);
        });

    Map<String, Object> enabled =
        driver.locate(
            arguments("query", map("name", "apply"), "until", "enabled", "timeout_ms", 5000));

    assertEquals("enabled", enabled.get("until"));
    assertEquals(1, enabled.get("matchCount"));
    assertTrue(waited(enabled) >= 40 && waited(enabled) < 4000, enabled.toString());

    // What is so already is answered at once.
    Map<String, Object> text =
        driver.locate(
            arguments(
                "query",
                map("name", "status"),
                "until",
                "text",
                "text",
                "Done",
                "timeout_ms",
                5000));

    assertTrue(waited(text) < 1000, text.toString());
    assertEquals(
        0,
        driver
            .locate(arguments("query", map("name", "busy"), "until", "absent", "timeout_ms", 5000))
            .get("matchCount"));
    assertEquals(
        2,
        driver
            .locate(
                arguments(
                    "query",
                    map("role", "button"),
                    "until",
                    "count",
                    "count",
                    2,
                    "timeout_ms",
                    5000))
            .get("matchCount"));
    assertEquals(
        "present",
        driver.locate(arguments("query", map("name", "status"), "until", "present")).get("until"));

    // Without until it is the locate it always was: no wait, and nothing said of one.
    assertEquals(
        List.of("matchCount", "matches"),
        List.copyOf(driver.locate(arguments("query", map("name", "status"))).keySet()));
  }

  // A wait that runs out answers timeout with what its last look found, which a caller reports as
  // what changed.
  @Test
  void aWaitThatRunsOutSaysWhatItLastSaw() {
    long start = System.nanoTime();

    Map<?, ?> error =
        assertFails(
            Code.TIMEOUT,
            () ->
                driver.locate(
                    arguments(
                        "query",
                        map("name", "status"),
                        "until",
                        "text",
                        "text",
                        "Never",
                        "timeout_ms",
                        150)));

    long tookMs = (System.nanoTime() - start) / 1_000_000;

    assertTrue(tookMs >= 100 && tookMs < 3000, "it took " + tookMs + " ms");
    assertEquals("text", error.get("until"));
    assertEquals(1, error.get("matchCount"));
    assertEquals("Working", ((Map<?, ?>) ((List<?>) error.get("matches")).get(0)).get("text"));

    // A button that stays disabled is present and is not enabled.
    assertFails(
        Code.TIMEOUT,
        () ->
            driver.locate(
                arguments("query", map("name", "apply"), "until", "enabled", "timeout_ms", 100)));
  }

  // A look begun in a wait's last milliseconds made the call fail edt_timeout where the wait had
  // only run out.
  @Test
  void aWaitWhoseLastLookTheEventThreadDoesNotTakeHasRunOutAndSaysWhereTheThreadWasKept()
      throws Exception {
    CountDownLatch release = new CountDownLatch(1);

    try {
      // Looks are answered for a while, and then the application keeps its event thread past the
      // wait's end.
      after(60, () -> hold(release));

      Map<?, ?> error =
          assertFails(
              Code.TIMEOUT,
              () ->
                  driver.locate(
                      arguments(
                          "query",
                          map("name", "status"),
                          "until",
                          "text",
                          "text",
                          "Never",
                          "timeout_ms",
                          200)));

      // It is the wait that ran out, with what the last look that was answered saw: not a failure
      // of the
      // call, which was answered until then.
      assertEquals("text", error.get("until"));
      assertEquals(1, error.get("matchCount"));
      assertEquals("Working", ((Map<?, ?>) ((List<?>) error.get("matches")).get(0)).get("text"));

      // And it says what kept the last look from being answered.
      assertTrue(
          ((List<?>) error.get("stuckAt"))
              .stream()
                  .anyMatch(frame -> String.valueOf(frame).contains("WaitingInOneCallTest.hold")),
          String.valueOf(error.get("stuckAt")));
    } finally {
      release.countDown();
    }
  }

  // Where a look took longer, the last one answered began earlier than the fixed window, and
  // nothing near was said.
  @Test
  void aWaitWhoseLooksAreSlowStillSaysWhatWasNearWhenItRunsOut() {
    // Each look now takes longer than the pause between two looks, as in an application that is
    // busy.
    slownessMs = 80;

    try {
      Map<?, ?> ranOut =
          assertFails(
              Code.TIMEOUT,
              () ->
                  driver.locate(
                      arguments(
                          "query",
                          map("name", "status", "role", "button"),
                          "until",
                          "present",
                          "timeout_ms",
                          400)));

      // What is near is looked for in the looks that may be the last, by how long a look takes: the
      // last
      // one that was answered has it.
      assertEquals(0, ranOut.get("matchCount"));
      assertEquals("another role", ((Map<?, ?>) ((List<?>) ranOut.get("near")).get(0)).get("why"));
    } finally {
      slownessMs = 0;
    }
  }

  private static void pause(int millis) {
    if (millis <= 0) {
      return;
    }

    try {
      Thread.sleep(millis);
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
    }
  }

  // With no look answered at all the wait knows nothing, and the event thread is the one at fault.
  @Test
  void aFirstLookTheEventThreadNeverTakesIsTheCallNotAnswered() throws Exception {
    CountDownLatch release = new CountDownLatch(1);

    try {
      EventQueue.invokeLater(() -> hold(release));

      // Nothing was ever seen, so there is nothing a wait could say it last saw.
      assertFails(
          Code.EDT_TIMEOUT,
          () ->
              driver.locate(
                  arguments(
                      "query", map("name", "status"), "until", "present", "timeout_ms", 100)));
    } finally {
      release.countDown();
    }
  }

  private static void hold(CountDownLatch release) {
    try {
      release.await(20, TimeUnit.SECONDS);
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
    }
  }

  private static long waited(Map<String, Object> located) {
    return ((Number) located.get("waitedMs")).longValue();
  }

  /**
   * Has the event thread do something after a while, as an application does when its work is done.
   */
  private static void after(int millis, Runnable change) {
    Timer timer = new Timer(millis, event -> change.run());
    timer.setRepeats(false);
    timer.start();
  }
}
