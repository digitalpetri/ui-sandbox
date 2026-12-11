package com.digitalpetri.swingagent.ui;

import static com.digitalpetri.swingagent.ui.Failures.assertFails;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.digitalpetri.swingagent.ui.ToolException.Code;
import java.awt.EventQueue;
import java.net.URL;
import java.net.URLClassLoader;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

/**
 * How the agent uses the application's event thread: never starting it, never waiting on it without
 * bound.
 */
class EdtTest {

  // Posting to AWT starts an event thread, and one started for a JVM with no UI kept it from
  // ending.
  @Test
  void whereNoEventThreadIsRunningNothingIsPostedAndNoneIsStarted() throws Exception {
    awaitNoEventThread();

    AtomicInteger ran = new AtomicInteger();

    ToolException refused =
        assertThrows(ToolException.class, () -> Edt.call(ran::incrementAndGet, plenty()));

    assertTrue(refused.isNothingShowing());

    ToolException alsoRefused =
        assertThrows(ToolException.class, () -> Edt.act(ran::incrementAndGet, Deadline.in(1000)));

    assertTrue(alsoRefused.isNothingShowing());

    // Had anything been posted, an event thread would have started to run it.
    Thread.sleep(40);

    assertEquals(0, ran.get());
    assertFalse(Edt.isRunning(), "the agent started the application's event thread");
  }

  // AWT calls run under the application's class loader, not the agent's, or they find none of the
  // application's classes.
  @Test
  void workRunsOnTheEventThreadWithTheEventThreadsOwnClassLoader() throws Exception {
    try (Stage stage = Stage.open();
        URLClassLoader agents = new URLClassLoader(new URL[0])) {

      Thread caller = Thread.currentThread();
      ClassLoader callers = caller.getContextClassLoader();

      ClassLoader events = stage.get(() -> Thread.currentThread().getContextClassLoader());

      try {
        // The calling thread carries a loader of its own, as the agent's threads do.
        caller.setContextClassLoader(agents);

        ClassLoader seen =
            Edt.call(
                () -> {
                  assertTrue(EventQueue.isDispatchThread());

                  return Thread.currentThread().getContextClassLoader();
                },
                plenty());

        assertSame(events, seen);
        assertNotSame(agents, seen);
        assertSame(events, Edt.applicationClassLoader());
      } finally {
        caller.setContextClassLoader(callers);
      }
    }
  }

  // Work that had not started when its caller was told it timed out must never run later.
  @Test
  void workThatHadNotStartedWhenTheTimeRanOutIsCancelledAndNeverRuns() throws Exception {
    try (Stage stage = Stage.open()) {
      CountDownLatch release = new CountDownLatch(1);
      AtomicInteger ran = new AtomicInteger();

      EventQueue.invokeLater(() -> await(release));

      long start = System.nanoTime();

      Map<?, ?> error =
          assertFails(Code.EDT_TIMEOUT, () -> Edt.call(ran::incrementAndGet, Deadline.in(100)));

      long elapsedMs = (System.nanoTime() - start) / 1_000_000;

      assertEquals(false, error.get("started"));
      assertTrue(elapsedMs >= 80 && elapsedMs < 3000, "took " + elapsedMs + " ms");

      release.countDown();
      stage.drain();

      assertEquals(0, ran.get(), "the cancelled work ran once the event thread was free again");
    }
  }

  // Work that has started can't be stopped: its caller is told, and must look before trying again.
  @Test
  void workThatHadStartedWhenTheTimeRanOutSaysSo() throws Exception {
    try (Stage stage = Stage.open()) {
      CountDownLatch release = new CountDownLatch(1);
      AtomicInteger finished = new AtomicInteger();

      Map<?, ?> error =
          assertFails(
              Code.EDT_TIMEOUT,
              () ->
                  Edt.act(
                      () -> {
                        await(release);

                        return finished.incrementAndGet();
                      },
                      Deadline.in(100)));

      assertEquals(true, error.get("started"));
      assertEquals(0, finished.get());

      // It can't be stopped. It takes effect when it gets there, which is why the caller is told.
      release.countDown();
      stage.drain();

      assertEquals(1, finished.get());
    }
  }

  // A tool's failure must not reach the application's uncaught-exception handler, or end its event
  // thread.
  @Test
  void aFailureOnTheEventThreadComesBackAsTheToolsOwnAndDoesNotReachTheApplication()
      throws Exception {
    try (Stage stage = Stage.open()) {
      Map<?, ?> typed =
          assertFails(
              Code.DISABLED,
              () ->
                  Edt.call(
                      () -> {
                        throw new ToolException(Code.DISABLED, "it is disabled");
                      },
                      plenty()));

      assertEquals("it is disabled", typed.get("message"));

      assertFails(
          Code.INTERNAL,
          () ->
              Edt.call(
                  () -> {
                    throw new IllegalStateException("something in the application broke");
                  },
                  plenty()));

      // The event thread is still there and still working.
      assertEquals(7, Edt.call(() -> 7, plenty()));
      assertTrue(stage.get(EventQueue::isDispatchThread));
    }
  }

  /** More time than any of these calls needs. */
  private static Deadline plenty() {
    return Deadline.in(10_000);
  }

  /**
   * With no window on screen the event thread ends by itself, about a second after it last had
   * work.
   */
  static void awaitNoEventThread() throws InterruptedException {
    long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);

    while (Edt.isRunning()) {
      assertTrue(System.nanoTime() < deadline, "the event thread did not end");

      Thread.sleep(20);
    }
  }

  private static void await(CountDownLatch latch) {
    try {
      assertTrue(latch.await(10, TimeUnit.SECONDS));
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
    }
  }
}
