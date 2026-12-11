package com.digitalpetri.swingagent.ui;

import static com.digitalpetri.swingagent.ui.Failures.assertFails;
import static com.digitalpetri.swingagent.ui.Stage.arguments;
import static com.digitalpetri.swingagent.ui.Stage.map;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.digitalpetri.swingagent.ui.ToolException.Code;
import java.awt.EventQueue;
import java.awt.FlowLayout;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import javax.swing.JButton;
import javax.swing.JLabel;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;

/**
 * Every tool takes {@code timeout_ms}, and it bounds the whole call: the wait for its turn, and for
 * the event thread.
 */
class TimeoutsTest {

  private static final Map<String, Object> STATUS = map("name", "status");

  private Stage stage;
  private SwingDriver driver;

  @BeforeEach
  void openStage() {
    stage = Stage.open();
    driver = stage.driver();

    stage.window(
        "Sample",
        content -> {
          JLabel status = new JLabel("Ready");
          status.setName("status");

          content.setLayout(new FlowLayout());
          content.add(new JButton("Refresh"));
          content.add(status);
        });
  }

  @AfterEach
  void closeStage() {
    stage.close();
  }

  /**
   * Each tool, called with the timeout given and otherwise as it would be called to look at the
   * status.
   */
  private Map<String, Executable> everyTool(int timeoutMs) {
    Map<String, Executable> calls = new LinkedHashMap<>();

    calls.put("observe", () -> driver.observe(arguments("timeout_ms", timeoutMs)));
    calls.put("locate", () -> driver.locate(arguments("query", STATUS, "timeout_ms", timeoutMs)));
    calls.put(
        "describe", () -> driver.describe(arguments("query", STATUS, "timeout_ms", timeoutMs)));
    calls.put(
        "perform",
        () ->
            driver.perform(
                arguments(
                    "action", "click", "query", map("role", "button"), "timeout_ms", timeoutMs)));
    calls.put("settle", () -> driver.settle(arguments("quiet_ms", 10, "timeout_ms", timeoutMs)));
    calls.put("read", () -> driver.read(arguments("query", STATUS, "timeout_ms", timeoutMs)));
    calls.put(
        "screenshot", () -> driver.screenshot(arguments("query", STATUS, "timeout_ms", timeoutMs)));

    return calls;
  }

  // perform once accepted a timeout of 0: it always failed, and once it had clicked all the same.
  @Test
  void noToolTakesATimeoutInWhichNoCallCouldAnswer() {
    // Perform once accepted 0: it always failed, and once it had clicked all the same.
    for (int tooShort : new int[] {0, 1, 99}) {
      everyTool(tooShort)
          .forEach((tool, call) -> {
            Map<?, ?> error = assertFails(Code.INVALID_ARGUMENT, call);

            assertTrue(
                String.valueOf(error.get("message")).contains("timeout_ms"), tool + ": " + error);
          });
    }
  }

  // The tools that only look waited 15 s for the event thread, whatever they were told.
  @Test
  void everyToolStopsWaitingForAnEventThreadThatDoesNotAnswerWhenItsTimeIsUp() throws Exception {
    CountDownLatch release = new CountDownLatch(1);

    EventQueue.invokeLater(() -> await(release));

    try {
      for (Map.Entry<String, Executable> call : everyTool(120).entrySet()) {
        long start = System.nanoTime();

        Map<?, ?> error = assertFails(Code.EDT_TIMEOUT, call.getValue());

        long elapsedMs = (System.nanoTime() - start) / 1_000_000;

        // Nothing of the call had begun. The tools that only look used to wait 15 s here, whatever
        // the caller asked for.
        assertSaysWhetherItStartedOnlyForAnAction(call.getKey(), error);
        assertTrue(
            elapsedMs >= 100 && elapsedMs < 3000,
            call.getKey() + " with timeout_ms 120 took " + elapsedMs + " ms");
      }
    } finally {
      release.countDown();
    }
  }

  // A call waited for another caller's turn without limit, and only then began to count its time.
  @Test
  void theWaitForAnotherCallersCallCountsAgainstTheTimeout() throws Exception {
    CountDownLatch edtHeld = new CountDownLatch(1);
    CountDownLatch release = new CountDownLatch(1);

    EventQueue.invokeLater(() -> {
      edtHeld.countDown();
      await(release);
    });
    assertTrue(edtHeld.await(5, TimeUnit.SECONDS));

    // One caller's call is stuck behind the event thread, and holds its turn for as long as it is.
    CompletableFuture<Object> stuck =
        CompletableFuture.supplyAsync(() -> {
          try {
            return driver.observe(arguments("timeout_ms", 20_000));
          } catch (ToolException e) {
            return e;
          }
        });

    try {
      Thread.sleep(80);

      Map<String, CompletableFuture<Void>> checks = new LinkedHashMap<>();
      for (Map.Entry<String, Executable> call : everyTool(120).entrySet()) {
        checks.put(
            call.getKey(),
            CompletableFuture.runAsync(() -> {
              long start = System.nanoTime();

              Map<?, ?> error = assertFails(Code.EDT_TIMEOUT, call.getValue());

              long elapsedMs = (System.nanoTime() - start) / 1_000_000;

              assertSaysWhetherItStartedOnlyForAnAction(call.getKey(), error);
              assertTrue(
                  String.valueOf(error.get("message"))
                      .contains("another tool call was still running"),
                  call.getKey() + ": " + error);
              assertTrue(
                  elapsedMs >= 100 && elapsedMs < 3000,
                  call.getKey() + " with timeout_ms 120 waited " + elapsedMs + " ms for its turn");
            }));
      }

      for (CompletableFuture<Void> check : checks.values()) {
        check.get(10, TimeUnit.SECONDS);
      }
    } finally {
      release.countDown();
    }

    // The call that was in the way finishes once the event thread is free again.
    assertTrue(
        stuck.get(10, TimeUnit.SECONDS) instanceof Map, "the first call failed: " + stuck.get());
  }

  private static void await(CountDownLatch latch) {
    try {
      assertTrue(latch.await(30, TimeUnit.SECONDS));
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
    }
  }

  /**
   * Whether its work had started is said by {@code perform}, whose caller must look before trying
   * again, and by no tool that changes nothing.
   */
  private static void assertSaysWhetherItStartedOnlyForAnAction(String tool, Map<?, ?> error) {
    if (tool.equals("perform")) {
      assertEquals(false, error.get("started"), error.toString());
    } else {
      assertFalse(error.containsKey("started"), tool + ": " + error);
    }
  }
}
