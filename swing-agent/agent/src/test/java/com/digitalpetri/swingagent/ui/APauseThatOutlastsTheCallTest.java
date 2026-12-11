package com.digitalpetri.swingagent.ui;

import static com.digitalpetri.swingagent.ui.Failures.assertFails;
import static com.digitalpetri.swingagent.ui.Stage.arguments;
import static com.digitalpetri.swingagent.ui.Stage.map;
import static org.junit.jupiter.api.Assertions.assertEquals;

import com.digitalpetri.swingagent.ui.ToolException.Code;
import java.awt.AWTEvent;
import java.awt.EventQueue;
import java.awt.Toolkit;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.locks.LockSupport;
import javax.swing.JTree;
import javax.swing.event.TreeExpansionEvent;
import javax.swing.event.TreeExpansionListener;
import javax.swing.tree.DefaultMutableTreeNode;
import javax.swing.tree.DefaultTreeModel;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * A call for a tree node whose time runs out about the pause between two looks, on a busy machine.
 * A probe showed a look begun after the time acting, where its caller was not run just after it
 * posted it. Here that caller is held so: the event queue keeps whoever posts to it for 30 ms, once
 * the event is in, while the time is nearly up. And the pause lasts until the call's own deadline
 * says what each test has it say, so that nothing here leans on how long a look takes.
 */
class APauseThatOutlastsTheCallTest {

  /** Time enough for a first look on a busy machine: the pause is what runs it out. */
  private static final int TIMEOUT_MS = 300;

  /** The deadline of the call that is pausing, which the event queue reads. */
  private final AtomicReference<@Nullable Deadline> pausing = new AtomicReference<>();

  private final AtomicBoolean armed = new AtomicBoolean();

  private final SlowToLetGo slowToLetGo = new SlowToLetGo();

  private Stage stage;

  /** Set once the pause has ended: what the model is asked after it, a later look asked. */
  private final AtomicBoolean paused = new AtomicBoolean();

  private final AtomicInteger asksAfterThePause = new AtomicInteger();
  private final AtomicLong selectedNanos = new AtomicLong();

  /** How long the model takes to answer a later look, which the second test makes long. */
  private volatile long laterLookTakesMs;

  @BeforeEach
  void openStage() {
    Toolkit.getDefaultToolkit().getSystemEventQueue().push(slowToLetGo);

    stage = Stage.open();

    stage.window(
        "Pause",
        content -> {
          DefaultMutableTreeNode root = new DefaultMutableTreeNode("JTree");
          DefaultMutableTreeNode colors = new DefaultMutableTreeNode("colors");
          colors.add(new DefaultMutableTreeNode("blue"));
          root.add(colors);

          DefaultTreeModel model =
              new DefaultTreeModel(root) {
                @Override
                public int getChildCount(Object parent) {
                  if (parent == colors && paused.get()) {
                    asksAfterThePause.incrementAndGet();
                    pauseFor(laterLookTakesMs);
                  }

                  return super.getChildCount(parent);
                }
              };

          JTree tree = new JTree(model);
          tree.setName("plant");

          // The node comes once the first look has expanded its parent: during the pause.
          tree.addTreeExpansionListener(
              new TreeExpansionListener() {
                @Override
                public void treeExpanded(TreeExpansionEvent event) {
                  EventQueue.invokeLater(() ->
                      model.insertNodeInto(
                          new DefaultMutableTreeNode("mauve"), colors, colors.getChildCount()));
                }

                @Override
                public void treeCollapsed(TreeExpansionEvent event) {}
              });

          tree.addTreeSelectionListener(event -> selectedNanos.compareAndSet(0, System.nanoTime()));

          content.add(tree);
        });
  }

  @AfterEach
  void closeStage() {
    armed.set(false);
    stage.close();
    slowToLetGo.letGo();
  }

  // On a busy machine the pause between two looks outlasted the call, and a look the event thread
  // took up then could act.
  @Test
  void aPauseThatOutlastsTheCallsTimeIsFollowedByNoLook() throws Exception {
    // The pause ends 50 ms after the time is up.
    stage
        .driver()
        .pauseBetweenLooks((millis, deadline) -> {
          pausing.set(deadline);

          while (!deadline.hasPassed()) {
            pauseFor(1);
          }

          pauseFor(20);
          paused.set(true);
        });

    Map<?, ?> error = call();

    assertEquals("mauve", error.get("missing"), error.toString());
    assertEquals(0, asksAfterThePause.get(), "a look was begun after the call's time was up");
    assertEquals(0, selectedNanos.get(), "a look acted after the call's time was up");
  }

  // A look begun after the time was up acted, where its caller was not run just after it posted it.
  @Test
  void aLaterLookThatComesToActAfterTheCallsTimeIsUpDoesNotAct() throws Exception {
    // The pause ends with a little time left, and the look begun then takes long enough to find
    // the node that the time is up when it comes to act.
    stage
        .driver()
        .pauseBetweenLooks((millis, deadline) -> {
          pausing.set(deadline);

          while (deadline.remainingMs() > 5) {
            pauseFor(1);
          }

          paused.set(true);
        });
    laterLookTakesMs = 15;

    Map<?, ?> error = call();

    assertEquals("mauve", error.get("missing"), error.toString());
    assertEquals(0, selectedNanos.get(), "a look acted after the call's time was up");
  }

  /** The call for the node that comes during the pause, which fails: what it failed with. */
  private Map<?, ?> call() throws InterruptedException {
    armed.set(true);

    Map<?, ?> error =
        assertFails(
            Code.NOT_FOUND,
            () ->
                stage
                    .driver()
                    .perform(
                        arguments(
                            "action",
                            "select",
                            "query",
                            map("name", "plant"),
                            "path",
                            List.of("JTree", "colors", "mauve"),
                            "timeout_ms",
                            TIMEOUT_MS)));

    armed.set(false);

    // Whatever the event thread was given goes through before anything is looked at.
    Thread.sleep(20);
    stage.drain();

    return error;
  }

  private static void pauseFor(long millis) {
    if (millis > 0) {
      LockSupport.parkNanos(millis * 1_000_000L);
    }
  }

  /**
   * An event queue that keeps whoever posts to it for 30 ms, once the event is in, while a call is
   * armed and the deadline of its pause is nearly up: a caller's thread that is not run just after
   * it posts.
   */
  private final class SlowToLetGo extends EventQueue {

    @Override
    public void postEvent(AWTEvent event) {
      super.postEvent(event);

      Deadline deadline = pausing.get();
      boolean nearlyUp = deadline != null && deadline.remainingMs() < 30;

      if (armed.get() && nearlyUp && !EventQueue.isDispatchThread()) {
        LockSupport.parkNanos(30_000_000);
      }
    }

    /** Takes this queue out again, so that the next test has the JVM's own. */
    void letGo() {
      pop();
    }
  }
}
