package com.digitalpetri.mcp;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/** The server's worker threads and the watch kept on them, with limits a test can wait out. */
class WorkersTest {

  private static final int THREADS = 8;

  private static final long READ_LIMIT_MS = 60;
  private static final long WRITE_LIMIT_MS = 120;
  private static final long WATCH_EVERY_MS = 20;

  private final ThreadGroup group = new ThreadGroup("workers-test");

  private final Workers workers =
      new Workers("workers-test", group, THREADS, READ_LIMIT_MS, WRITE_LIMIT_MS, WATCH_EVERY_MS);

  @AfterEach
  void stop() {
    workers.close();
  }

  // Work beyond the threads waits rather than piling up in memory.
  @Test
  void noMoreWorkIsInHandAtOnceThanThereAreThreads() throws Exception {
    CountDownLatch entered = new CountDownLatch(THREADS);
    CountDownLatch release = new CountDownLatch(1);
    CountDownLatch finished = new CountDownLatch(3 * THREADS);
    AtomicInteger atOnce = new AtomicInteger();
    AtomicInteger most = new AtomicInteger();

    for (int i = 0; i < 3 * THREADS; i++) {
      workers.execute(() -> {
        most.accumulateAndGet(atOnce.incrementAndGet(), Math::max);

        // Working, so that the watch leaves it be however long the test holds it.
        Workers.Turn.current().working();
        entered.countDown();

        awaitQuietly(release);

        atOnce.decrementAndGet();
        finished.countDown();
      });
    }

    assertTrue(entered.await(5, TimeUnit.SECONDS), "workers never started");
    assertEquals(THREADS, workers.busy());

    release.countDown();

    assertTrue(finished.await(10, TimeUnit.SECONDS), "the work that waited its turn never ran");
    assertEquals(THREADS, most.get());
  }

  // The JDK's server waits on a slow client for good; interrupting the thread is what closes the
  // connection.
  @Test
  void aTurnThatTakesTooLongToReadIsInterrupted() throws Exception {
    long heldMs = heldUntilInterrupted(() -> {});

    // It begins by reading, without saying so: the server reads a request's head before the
    // endpoint sees it.
    assertTrue(
        heldMs >= READ_LIMIT_MS - 20 && heldMs < READ_LIMIT_MS + 1000,
        "interrupted after " + heldMs + " ms");
  }

  // The same for a client that does not take its answer.
  @Test
  void aTurnThatTakesTooLongToWriteIsInterrupted() throws Exception {
    long heldMs = heldUntilInterrupted(() -> Workers.Turn.current().writing());

    assertTrue(
        heldMs >= WRITE_LIMIT_MS - 20 && heldMs < WRITE_LIMIT_MS + 1000,
        "interrupted after " + heldMs + " ms");
  }

  // Only reading and writing are timed: a tool call at work must never be interrupted by the watch.
  @Test
  void aTurnThatIsWorkingIsNeverInterruptedHoweverLongItTakes() throws Exception {
    CountDownLatch done = new CountDownLatch(1);
    List<String> outcome = new CopyOnWriteArrayList<>();

    workers.execute(() -> {
      Workers.Turn.current().working();

      try {
        // A tool call has a time limit of its own, which is the caller's to choose.
        Thread.sleep(4 * READ_LIMIT_MS);

        outcome.add("finished");
      } catch (InterruptedException e) {
        outcome.add("interrupted");
      }

      done.countDown();
    });

    assertTrue(done.await(10, TimeUnit.SECONDS));
    assertEquals(List.of("finished"), outcome);
  }

  // An interrupt meant for a read that just ended must not land in the work that follows it.
  @Test
  void anInterruptThatCameTooLateForItsPhaseDoesNotReachTheNext() throws Exception {
    CountDownLatch done = new CountDownLatch(1);
    List<String> outcome = new CopyOnWriteArrayList<>();

    workers.execute(() -> {
      // Past the read limit without ever blocking where an interrupt is seen: it only sets the
      // flag.
      long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);

      while (!Thread.currentThread().isInterrupted() && System.nanoTime() < deadline) {
        Thread.onSpinWait();
      }

      outcome.add("flag set by the watch: " + Thread.currentThread().isInterrupted());

      Workers.Turn.current().working();

      outcome.add("flag carried into the work: " + Thread.currentThread().isInterrupted());

      done.countDown();
    });

    assertTrue(done.await(10, TimeUnit.SECONDS));
    assertEquals(
        List.of("flag set by the watch: true", "flag carried into the work: false"), outcome);
  }

  // A pooled thread with an interrupt left on it would fail the next request it takes.
  @Test
  void aThreadGoesBackToThePoolWithNoInterruptLeftOnIt() throws Exception {
    CountDownLatch first = new CountDownLatch(1);

    workers.execute(() -> {
      sleepQuietly(READ_LIMIT_MS + 1000);

      // The interrupt that ended the sleep is put back, as code that is interrupted does.
      Thread.currentThread().interrupt();

      first.countDown();
    });

    assertTrue(first.await(10, TimeUnit.SECONDS));

    // Enough work at once to put every thread to use, that one among them. Each turn starts clean.
    CountDownLatch together = new CountDownLatch(THREADS);
    CountDownLatch all = new CountDownLatch(THREADS);
    List<String> outcome = new CopyOnWriteArrayList<>();

    for (int i = 0; i < THREADS; i++) {
      workers.execute(() -> {
        outcome.add(
            Thread.currentThread().getName()
                + " interrupted: "
                + Thread.currentThread().isInterrupted());

        Workers.Turn.current().working();

        together.countDown();
        awaitQuietly(together);

        all.countDown();
      });
    }

    assertTrue(all.await(10, TimeUnit.SECONDS));
    assertTrue(outcome.contains("workers-test-http-1 interrupted: false"), outcome.toString());
    assertEquals(List.of(), outcome.stream().filter(line -> line.endsWith("true")).toList());
  }

  // Closed, the server leaves no thread in the application's JVM.
  @Test
  void closedItStopsItsThreads() throws Exception {
    CountDownLatch started = new CountDownLatch(1);
    CountDownLatch ended = new CountDownLatch(1);

    workers.execute(() -> {
      Workers.Turn.current().working();
      started.countDown();

      sleepQuietly(60_000);

      ended.countDown();
    });

    assertTrue(started.await(5, TimeUnit.SECONDS));

    workers.close();

    assertTrue(ended.await(5, TimeUnit.SECONDS), "a worker went on after the workers were closed");

    long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);

    while (watchAlive() && System.nanoTime() < deadline) {
      Thread.sleep(10);
    }

    assertFalse(watchAlive(), "the watch is still running");
  }

  private boolean watchAlive() {
    return Thread.getAllStackTraces().keySet().stream()
        .anyMatch(thread ->
            thread.getName().equals("workers-test-http-watch")
                && thread.isAlive()
                && thread.getThreadGroup() == group);
  }

  /**
   * How long a turn that blocks is left to before the watch interrupts it.
   *
   * @param before what the turn does before it blocks.
   */
  private long heldUntilInterrupted(Runnable before) throws InterruptedException {
    CountDownLatch done = new CountDownLatch(1);
    long[] heldMs = {-1};

    workers.execute(() -> {
      long start = System.nanoTime();

      before.run();

      try {
        Thread.sleep(30_000);
      } catch (InterruptedException e) {
        heldMs[0] = (System.nanoTime() - start) / 1_000_000;
      }

      done.countDown();
    });

    assertTrue(done.await(20, TimeUnit.SECONDS), "the turn was never interrupted");

    return heldMs[0];
  }

  private static void awaitQuietly(CountDownLatch latch) {
    try {
      latch.await(30, TimeUnit.SECONDS);
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
    }
  }

  private static void sleepQuietly(long millis) {
    try {
      Thread.sleep(millis);
    } catch (InterruptedException e) {
      // The end of the sleep is what the caller is after.
    }
  }
}
