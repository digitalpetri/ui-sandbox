package com.digitalpetri.swingagent.ui;

import static com.digitalpetri.swingagent.ui.Stage.arguments;
import static com.digitalpetri.swingagent.ui.Stage.map;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.EventQueue;
import java.awt.FlowLayout;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import javax.swing.JButton;
import javax.swing.RepaintManager;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * The turn of the event thread that an action, and a plugin's tool for fixtures, is answered after,
 * on a stage with a repaint manager that counts the paints the turn asks for: what it costs an
 * answer, what it never does, what it keeps of a wait once the wait has ended, and where what the
 * application's paint throws in it goes.
 */
class TheTurnBeforeAnAnswerTest {

  /** How many turns are given while the event thread is held, where none is to be taken. */
  private static final int TURNS_NOT_TAKEN = 10;

  private Stage stage;
  private SwingDriver driver;

  private Counting repaints;
  private RepaintManager before;

  /** What the button does when it is pressed. */
  private volatile Runnable onPress = () -> {};

  @BeforeEach
  void openStage() {
    stage = Stage.open();
    driver = stage.driver();

    stage.window(
        "Turn",
        content -> {
          JButton act = new JButton("Act");
          act.setName("act");
          act.addActionListener(event -> onPress.run());

          content.setLayout(new FlowLayout());
          content.add(act);
        });

    // The manager the application's components are painted through, which the turn asks.
    repaints = new Counting();

    stage.run(() -> {
      before = RepaintManager.currentManager(null);
      RepaintManager.setCurrentManager(repaints);
    });
  }

  @AfterEach
  void closeStage() {
    // Whatever a test left queued has run before the stage goes.
    stage.drain();
    stage.run(() -> RepaintManager.setCurrentManager(before));
    stage.close();
  }

  // A picture taken as an action's answer came in showed the moment before it: the answer waits for
  // a turn that paints.
  @Test
  void anActionIsAnsweredAfterATurnThatPaints() throws ToolException {
    assertEquals("click", press(5_000).get("action"));
    assertTrue(repaints.byTheTurn.get() >= 1, "no turn painted");
  }

  // What the application's paint threw in the agent's turn was caught with the turn's failures, and
  // its log never had it.
  @Test
  void whatTheApplicationsPaintThrowsInTheTurnGoesToTheEventThreadsHandlerAndTheActionIsDone()
      throws ToolException {

    List<Throwable> handed = new CopyOnWriteArrayList<>();
    IllegalStateException thrown = new IllegalStateException("a paint of the application's failed");

    Thread.UncaughtExceptionHandler[] own = new Thread.UncaughtExceptionHandler[1];

    stage.run(() -> {
      own[0] = Thread.currentThread().getUncaughtExceptionHandler();
      Thread.currentThread().setUncaughtExceptionHandler((thread, e) -> handed.add(e));
    });

    try {
      repaints.throwing.set(thrown);

      assertEquals("click", press(5_000).get("action"));
    } finally {
      repaints.throwing.set(null);

      stage.run(() -> Thread.currentThread().setUncaughtExceptionHandler(own[0]));
    }

    assertEquals(1, handed.size(), handed.toString());
    assertSame(thrown, handed.get(0));
  }

  // A turn that begins after its call has answered would paint and sync for nobody, in the
  // application's time.
  @Test
  void aTurnTheEventThreadHasNotBegunInTimeNeverRuns() throws Exception {
    CountDownLatch released = new CountDownLatch(1);
    onPress = () -> EventQueue.invokeLater(() -> awaitQuietly(released));

    try {
      long began = System.nanoTime();

      assertEquals("click", press(5_000).get("action"));

      long tookMs = (System.nanoTime() - began) / 1_000_000;

      assertTrue(
          tookMs < PaintTurn.MOST_MS + 500,
          "the answer waited for the event thread: " + tookMs + " ms");
    } finally {
      released.countDown();
    }

    // Once the event thread is free again, the turn that was not taken has still not run.
    stage.drain();

    assertEquals(0, repaints.byTheTurn.get());
  }

  // The turn before an answer must never turn an action that was done into a timeout.
  @Test
  void aCallWithLittleTimeIsAnsweredAsDoneThoughTheEventThreadIsHeld() throws ToolException {
    CountDownLatch released = new CountDownLatch(1);
    onPress = () -> EventQueue.invokeLater(() -> awaitQuietly(released));

    try {
      long began = System.nanoTime();

      assertEquals("click", press(100).get("action"));

      long tookMs = (System.nanoTime() - began) / 1_000_000;

      assertTrue(
          tookMs < PaintTurn.MOST_MS + 500,
          "the answer waited for the event thread: " + tookMs + " ms");
    } finally {
      released.countDown();
    }
  }

  // An application that always queues more work would hold an answer for ever if the turn were
  // given again without end.
  @Test
  void theTurnIsGivenThreeTimesAtMostWhereEventsAlwaysWaitBehindIt() {
    AtomicBoolean busy = new AtomicBoolean(true);

    // Work that puts itself back in the queue each time it runs: events always wait.
    Runnable again =
        new Runnable() {
          @Override
          public void run() {
            if (busy.get()) {
              EventQueue.invokeLater(this);
            }
          }
        };

    EventQueue.invokeLater(again);

    try {
      assertEquals(PaintTurn.MOST_TURNS, PaintTurn.give(Deadline.in(5_000)));
      assertEquals(PaintTurn.MOST_TURNS, repaints.byTheTurn.get());
    } finally {
      busy.set(false);
    }
  }

  // Each wait left a dependent behind for the JVM's life where its turn was never taken: forty
  // turns, forty left.
  @Test
  void aWaitForATurnIsKeptForTheJvmsEndOnlyWhileItLastsWhetherTheTurnIsTakenOrNot() {
    assertTrue(PaintTurn.give(Deadline.in(5_000)) >= 1, "no turn taken");
    assertEquals(1, repaints.waitsAtTheTurn, "the turn's own wait was not among those under way");
    assertEquals(0, PaintTurn.waitsUnderWay(), "a turn taken left its wait behind");

    CountDownLatch released = new CountDownLatch(1);
    EventQueue.invokeLater(() -> awaitQuietly(released));

    try {
      for (int i = 0; i < TURNS_NOT_TAKEN; i++) {
        assertEquals(0, PaintTurn.give(Deadline.in(5)), "the held event thread took a turn");
      }

      assertEquals(0, PaintTurn.waitsUnderWay(), "turns not taken left their waits behind");
    } finally {
      released.countDown();
    }
  }

  private Map<String, Object> press(int timeoutMs) throws ToolException {
    return driver.perform(
        arguments(
            "action",
            "click",
            "query",
            map("name", "act"),
            "method",
            "component",
            "timeout_ms",
            timeoutMs));
  }

  private static void awaitQuietly(CountDownLatch latch) {
    try {
      latch.await();
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
    }
  }

  /**
   * A repaint manager that counts the paints the agent's turn asks of it, and can be made to throw
   * in one of them as an application's paint may. Swing's own paints, which go through the same
   * method, are neither counted nor made to throw.
   */
  private static final class Counting extends RepaintManager {

    final AtomicInteger byTheTurn = new AtomicInteger();

    /** How many waits for a turn were under way at the last paint the turn asked for. */
    volatile int waitsAtTheTurn = -1;

    /** What the next paint the turn asks for throws, once; nothing where it is null. */
    final AtomicReference<RuntimeException> throwing = new AtomicReference<>();

    @Override
    public void paintDirtyRegions() {
      if (askedByTheTurn()) {
        byTheTurn.incrementAndGet();
        waitsAtTheTurn = PaintTurn.waitsUnderWay();

        RuntimeException thrown = throwing.getAndSet(null);

        if (thrown != null) {
          throw thrown;
        }
      }

      super.paintDirtyRegions();
    }

    private static boolean askedByTheTurn() {
      return StackWalker.getInstance()
          .walk(frames -> frames.anyMatch(f -> f.getClassName().equals(PaintTurn.class.getName())));
    }
  }
}
