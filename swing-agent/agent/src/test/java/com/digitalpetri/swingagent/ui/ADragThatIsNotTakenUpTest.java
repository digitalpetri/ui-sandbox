package com.digitalpetri.swingagent.ui;

import static com.digitalpetri.swingagent.ui.Failures.assertFails;
import static com.digitalpetri.swingagent.ui.Stage.arguments;
import static com.digitalpetri.swingagent.ui.Stage.map;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.digitalpetri.swingagent.ui.ToolException.Code;
import java.awt.EventQueue;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import javax.swing.JComponent;
import javax.swing.JList;
import javax.swing.TransferHandler;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * What the agent does with a real drag that drag and drop did not take up, judged by what a watch
 * heard. With no display: each drag here is handed a watch that says what a test has it say, and
 * the input is written down and goes nowhere, one line for every gesture.
 *
 * <p>The rule under test: a drag is sent a second time only where its caller says that it was drag
 * and drop before, the watch heard the whole of what says it was not taken up, and the same gesture
 * can be sent. Each of those is broken here, one at a time.
 */
class ADragThatIsNotTakenUpTest {

  private static final Map<String, Object> PARTS = map("name", "parts");

  /** What a watch says of one gesture, as a test has it. */
  private static final class Said implements DragWatch {

    private boolean takenUp;
    private @Nullable Boolean accepted;
    private boolean toTheFarEnd;
    private boolean release;
    private int drags;

    /** What happens while the agent waits to hear what became of the gesture, once. */
    private Runnable meanwhile = () -> {};

    /** For how long the agent was willing to wait for what was let go. */
    private long waitedForAtMostMs = -1;

    /** Drag and drop said nothing, the component followed the drag to the end, and a release. */
    static Said notTakenUp(int drags) {
      Said said = new Said();

      said.toTheFarEnd = true;
      said.release = true;
      said.drags = drags;

      return said;
    }

    /** Drag and drop carried the drag, and said how it ended. */
    static Said carried(boolean accepted) {
      Said said = new Said();

      said.takenUp = true;
      said.accepted = accepted;
      said.drags = 1;

      return said;
    }

    Said meanwhile(Runnable happens) {
      meanwhile = happens;

      return this;
    }

    @Override
    public void released() {}

    @Override
    public boolean takenUp() {
      return takenUp;
    }

    @Override
    public @Nullable Boolean accepted() {
      return accepted;
    }

    @Override
    public boolean heardToTheFarEnd() {
      return toTheFarEnd;
    }

    @Override
    public boolean releaseHeard() {
      return release;
    }

    @Override
    public int dragsHeard() {
      return drags;
    }

    @Override
    public @Nullable Double takenAfterMs() {
      return null;
    }

    @Override
    public void awaitTheEnd(long millis) {}

    @Override
    public void awaitWhatWasLetGo(long millis) {
      waitedForAtMostMs = millis;

      Runnable once = meanwhile;
      meanwhile = () -> {};

      once.run();
    }

    @Override
    public boolean listens() {
      return true;
    }

    @Override
    public void close() {}
  }

  private Stage stage;
  private SwingDriver driver;

  private JList<String> parts;

  @BeforeEach
  void openStage() {
    stage = Stage.open();

    stage.window(
        "Plant",
        content -> {
          content.setLayout(null);

          // A list of Swing's that is set to drag: it can be told so only where there is a
          // display, so here it says that it is.
          parts =
              new JList<>(new String[] {"Pump", "Valve", "Tank"}) {
                private static final long serialVersionUID = 1L;

                @Override
                public boolean getDragEnabled() {
                  return true;
                }
              };

          parts.setName("parts");
          parts.setTransferHandler(handsOver());
          parts.setBounds(10, 10, 120, 80);

          JList<String> lines = new JList<>(new String[] {"Line 1", "Line 2", "Line 3"});
          lines.setName("lines");
          lines.setBounds(300, 10, 120, 80);

          content.add(parts);
          content.add(lines);
        });

    driver = stage.driver();
  }

  @AfterEach
  void closeStage() {
    stage.close();
  }

  private static TransferHandler handsOver() {
    return new TransferHandler() {
      private static final long serialVersionUID = 1L;

      @Override
      public int getSourceActions(JComponent component) {
        return COPY;
      }
    };
  }

  /**
   * The valve dragged onto a line, as a caller drags it for the first time, or as one that says
   * what carried it before does.
   */
  private Arguments theValveOntoALine(boolean wasDragAndDrop, Object... more) {
    List<Object> all =
        new ArrayList<>(
            List.of(
                "action",
                "drag",
                "query",
                PARTS,
                "item",
                "Valve",
                "to",
                map("query", map("name", "lines"), "item", "Line 2")));

    if (wasDragAndDrop) {
      all.addAll(List.of("carriedBy", "drag_and_drop"));
    }

    all.addAll(List.of(more));

    return arguments(all.toArray());
  }

  private void heard(Said... ofEachGesture) {
    stage.input().watches.addAll(List.of(ofEachGesture));
  }

  private int gestures() {
    return stage.input().sent.size();
  }

  private static Map<String, Object> dropped(Map<String, Object> answer) {
    return Results.object(answer.get("dropped"));
  }

  // ---- for saying, and not for doing

  // A second gesture sent on the agent's own judgement moved boxes, rows and strokes twice: a
  // caller's own drag is sent once.
  @Test
  void aDragOfACallersOwnThatWasNotTakenUpIsSentOnceAndTheAnswerSaysWhatWasHeard()
      throws Exception {
    heard(Said.notTakenUp(14));

    Map<String, Object> dropped = dropped(driver.perform(theValveOntoALine(false)));

    // The agent judged that drag and drop stood ready, and says so. It did nothing for it.
    assertEquals(1, gestures(), stage.input().sent.toString());

    assertEquals("drag_enabled", dropped.get("readyBy"));
    assertEquals(false, dropped.get("takenUp"));
    assertEquals(List.of(14), dropped.get("dragsHeard"));
    assertFalse(dropped.containsKey("attempts"), dropped.toString());
    assertFalse(dropped.containsKey("accepted"), dropped.toString());
  }

  // ---- a drag that was drag and drop before

  // Only a caller's word that the drag was drag and drop before allows a second gesture.
  @Test
  void aDragThatWasDragAndDropBeforeIsSentOnceMoreAndSaysThatTheSecondWasTakenUp()
      throws Exception {
    heard(Said.notTakenUp(14), Said.carried(true));

    Map<String, Object> dropped = dropped(driver.perform(theValveOntoALine(true)));

    assertEquals(2, gestures(), stage.input().sent.toString());
    assertEquals(stage.input().sent.get(0), stage.input().sent.get(1), "the same gesture");

    assertEquals(2, dropped.get("attempts"));
    assertEquals(true, dropped.get("takenUp"));
    assertEquals(true, dropped.get("accepted"));
    assertEquals(List.of(14), dropped.get("dragsHeard"));
  }

  // A drag drag and drop never took up was answered as made, and its caller learned otherwise
  // actions later.
  @Test
  void takenUpAtNeitherAttemptItIsAFailureThatSaysWhatWasHeardAndNotWhatBecameOfTheApplication() {
    heard(Said.notTakenUp(14), Said.notTakenUp(12));

    Map<?, ?> failed =
        assertFails(Code.DRAG_NOT_TAKEN_UP, () -> driver.perform(theValveOntoALine(true)));

    assertEquals(2, gestures());

    assertEquals(2, failed.get("attempts"));
    assertEquals(List.of(14, 12), failed.get("dragsHeard"));
    assertEquals("drag_enabled", failed.get("readyBy"));
    assertFalse(failed.containsKey("why"), failed.toString());
    assertEquals("parts", Results.object(failed.get("target")).get("name"));

    // Whether the component did something with the drag by itself is not the agent's to know.
    assertFalse(failed.get("message").toString().contains("othing was dropped"), failed.toString());
  }

  // An edt_timeout from the second gesture lost its attempts on the way out of the call.
  @Test
  void aSecondGestureThatRunsOutOfTimeSaysThatItWasTheSecondToo() {
    // The application keeps its event thread from the second gesture's last look on, for longer
    // than the call has left. The call ran out of time, with a button that was pressed twice.
    CountDownLatch release = new CountDownLatch(1);
    Said first =
        Said.notTakenUp(14)
            .meanwhile(
                () -> stage.beforeRealInput(() -> stage.beforeRealInput(() -> await(release))));

    heard(first, Said.carried(true));

    try {
      Map<?, ?> failed =
          assertFails(
              Code.EDT_TIMEOUT, () -> driver.perform(theValveOntoALine(true, "timeout_ms", 400)));

      assertEquals(2, failed.get("attempts"));
      assertEquals(true, failed.get("started"));
    } finally {
      release.countDown();
    }
  }

  // ---- what says that a drag was not taken up, each part of it by itself

  // A release the application sends is no sign that nothing was dropped: an item was dropped twice
  // that way.
  @Test
  void aDragThatASourceNobodyHeardCarriedIsNeverSentAgainThoughTheApplicationSendsARelease()
      throws Exception {
    // The component heard the drag begin and nothing of the way: the system has the drag. An
    // application may send its component a release of its own when such a drag ends.
    Said carriedUnheard = new Said();

    carriedUnheard.release = true;
    carriedUnheard.drags = 1;

    heard(carriedUnheard);

    Map<String, Object> dropped = dropped(driver.perform(theValveOntoALine(true)));

    assertEquals(1, gestures(), "a second gesture would drop twice");
    assertFalse(dropped.containsKey("takenUp"), dropped.toString());
    assertFalse(dropped.containsKey("attempts"), dropped.toString());

    // And it is waited for no longer than a drag ever was.
    assertTrue(carriedUnheard.waitedForAtMostMs <= 300, carriedUnheard.waitedForAtMostMs + " ms");
  }

  // With the word, a lost drag whose release came late was answered ok with nothing said, 2 times
  // in 12.
  @Test
  void aDragThatWasDragAndDropBeforeWhoseReleaseIsNotHeardInTheCallsTimeFailsAndSaysSo() {
    // No drag source said anything and the list followed the drag to the far end: the drag is
    // lost, for all that was heard. The application has not taken the release when the call's
    // time ends, so nothing can be sent again. Answered ok, the call would say nothing of it.
    Said noRelease = new Said();

    noRelease.toTheFarEnd = true;
    noRelease.drags = 14;

    heard(noRelease, Said.carried(true));

    Map<?, ?> failed = assertFails(Code.EDT_TIMEOUT, () -> driver.perform(theValveOntoALine(true)));

    assertEquals(1, gestures(), stage.input().sent.toString());

    assertEquals(true, failed.get("started"));
    assertEquals(true, failed.get("released"));
    assertEquals(List.of(14), failed.get("dragsHeard"));
    assertEquals("drag_enabled", failed.get("readyBy"));
    assertEquals("parts", Results.object(failed.get("target")).get("name"));
    assertFalse(failed.containsKey("attempts"), failed.toString());

    // The release was waited for as long as the call had, and not for three seconds of it.
    assertTrue(noRelease.waitedForAtMostMs > 3000, noRelease.waitedForAtMostMs + " ms");
  }

  // ---- the same gesture, each condition of it by itself

  // A second gesture withheld for want of time was answered ok, as if the drag had been made.
  @Test
  void withNoTimeLeftForASecondGestureTheCallFailsSayingThatTheDragWasLostAndWhy() {
    // The first gesture takes most of the call's time.
    heard(Said.notTakenUp(14).meanwhile(() -> sleep(160)));

    Map<?, ?> failed =
        assertFails(
            Code.DRAG_NOT_TAKEN_UP,
            () -> driver.perform(theValveOntoALine(true, "timeout_ms", 300)));

    assertEquals(1, gestures());
    assertEquals(1, failed.get("attempts"));
    assertEquals("out_of_time", failed.get("why"));
    assertEquals(List.of(14), failed.get("dragsHeard"));
  }

  // The first drag was lost for certain: that, and not the event thread's silence, is what the call
  // says.
  @Test
  void whereTheEventThreadDoesNotAnswerTheCallFailsAsADragThatWasLostAndNotAsATimeout() {
    // Once the gesture is over the application keeps its event thread for longer than the call
    // has left: the agent's own questions before a second gesture go unanswered.
    CountDownLatch release = new CountDownLatch(1);
    heard(Said.notTakenUp(14).meanwhile(() -> EventQueue.invokeLater(() -> await(release))));

    try {
      Map<?, ?> failed =
          assertFails(
              Code.DRAG_NOT_TAKEN_UP,
              () -> driver.perform(theValveOntoALine(true, "timeout_ms", 350)));

      assertEquals(1, gestures());
      assertEquals(1, failed.get("attempts"));

      // Not for want of time: the first gesture took none of it. A reader told "out of time" would
      // raise the call's time, and the event thread would not answer the sooner for that.
      assertEquals("event_thread_busy", failed.get("why"));
      assertTrue(failed.get("message").toString().contains("event thread did not answer"));

      // Where the event thread was kept, as a timeout says it: in the application's own code.
      assertTrue(
          failed.get("stuckAt").toString().contains("ADragThatIsNotTakenUpTest"),
          failed.toString());
    } finally {
      release.countDown();
    }
  }

  // A second gesture is the same gesture or none: sent elsewhere it would drag something else.
  @Test
  void whereTheSourceIsNoLongerWhereItWasNothingMoreIsSentAndTheAnswerIsTheFirstGestures()
      throws Exception {
    heard(
        Said.notTakenUp(14).meanwhile(() -> stage.run(() -> parts.setLocation(10, 100))),
        Said.carried(true));

    Map<String, Object> dropped = dropped(driver.perform(theValveOntoALine(true)));

    // What changed under the first gesture may be what it did.
    assertEquals(1, gestures(), stage.input().sent.toString());
    assertEquals(false, dropped.get("takenUp"));
    assertEquals(List.of(14), dropped.get("dragsHeard"));
    assertFalse(dropped.containsKey("attempts"), dropped.toString());
  }

  // ---- the time of a call that may send its drag twice

  // Which time such a failure names was once broken with every test passing: the first gesture's
  // half, not the call's.
  @Test
  void aFirstGestureThatRunsOutAfterItsPlanSaysTheTimeItHadAndNotTheCalls() {
    // The plan is made, and the application stops answering before the gesture is sent: the
    // failure is of a turn that came after one that ran, and the time it names is the first
    // gesture's half, which is what ran out.
    CountDownLatch release = new CountDownLatch(1);
    stage.beforeRealInput(() -> EventQueue.invokeLater(() -> await(release)));

    try {
      long began = System.nanoTime();

      Map<?, ?> failed =
          assertFails(
              Code.EDT_TIMEOUT,
              () -> driver.perform(theValveOntoALine(true, "method", "robot", "timeout_ms", 400)));

      long tookMs = (System.nanoTime() - began) / 1_000_000;

      assertEquals(0, gestures());
      assertEquals(true, failed.get("started"));
      assertTrue(tookMs >= 160 && tookMs < 380, "told after " + tookMs + " ms");
      assertTrue(failed.get("message").toString().contains("within 200 ms"), failed.toString());
      assertFalse(failed.containsKey("attempts"), failed.toString());
    } finally {
      release.countDown();
    }
  }

  private static void sleep(long millis) {
    try {
      Thread.sleep(millis);
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
    }
  }

  private static void await(CountDownLatch release) {
    try {
      release.await(10, TimeUnit.SECONDS);
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
    }
  }
}
