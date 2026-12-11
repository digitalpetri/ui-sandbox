package com.digitalpetri.swingagent.ui;

import static com.digitalpetri.swingagent.ui.Stage.arguments;
import static com.digitalpetri.swingagent.ui.Stage.map;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.Dimension;
import java.awt.EventQueue;
import java.awt.SecondaryLoop;
import java.awt.Toolkit;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import javax.swing.JScrollPane;
import javax.swing.JTree;
import javax.swing.RepaintManager;
import javax.swing.Timer;
import javax.swing.tree.DefaultMutableTreeNode;
import javax.swing.tree.TreePath;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * An application whose own paint throws, and whose failure handler holds the event thread the way a
 * dialog that reports the failure does, in an event loop of its own. An action whose call brought
 * its target into view is carried out in its call and answered as done, and the application has its
 * failure all the same, in a turn of its own.
 */
class AnApplicationsPaintThatFailsTest {

  private static final Map<String, Object> PLANT = map("name", "plant");

  /** A node under a branch the tree shows closed. */
  private static final List<String> PIZZA = List.of("JTree", "food", "pizza");

  /** How long the failure handler holds the event thread in an event loop of its own. */
  private static final int HELD_MS = 100;

  private Stage stage;
  private SwingDriver driver;
  private JTree plant;

  private RepaintManager before;
  private Thread.UncaughtExceptionHandler handler;

  /** What the application's failure handler was handed, and on which thread. */
  private final List<String> failures = new CopyOnWriteArrayList<>();

  @BeforeEach
  void openStage() {
    stage = Stage.open();
    driver = stage.driver();

    stage.window(
        "Sample",
        content -> {
          plant = new JTree();
          plant.setName("plant");

          JScrollPane scrolled = new JScrollPane(plant);
          scrolled.setPreferredSize(new Dimension(200, 120));

          content.add(scrolled);
        });

    // The application paints through a repaint manager that throws, and reports a failure in an
    // event loop of its own, as a modal dialog does.
    handler = Thread.getDefaultUncaughtExceptionHandler();
    Thread.setDefaultUncaughtExceptionHandler((thread, thrown) -> {
      failures.add(thrown.getMessage() + " on " + thread.getName());

      if (EventQueue.isDispatchThread()) {
        SecondaryLoop loop =
            Toolkit.getDefaultToolkit().getSystemEventQueue().createSecondaryLoop();
        Timer closes = new Timer(HELD_MS, event -> loop.exit());

        closes.setRepeats(false);
        closes.start();
        loop.enter();
      }
    });

    stage.run(() -> {
      before = RepaintManager.currentManager(plant);
      RepaintManager.setCurrentManager(new ThrowingRepaintManager());
    });
  }

  @AfterEach
  void closeStage() {
    stage.run(() -> RepaintManager.setCurrentManager(before));
    Thread.setDefaultUncaughtExceptionHandler(handler);

    stage.close();
  }

  // The agent painted in the turn that acts, so an application whose failure handler opened a
  // dialog held the action.
  @Test
  void aSelectThatOpensAPathIsCarriedOutInItsCallAndAnsweredAsDone() throws Exception {
    Map<String, Object> selected =
        driver.perform(
            arguments("action", "select", "query", PLANT, "path", PIZZA, "timeout_ms", 5_000));

    assertEquals("component", selected.get("method"));
    assertTrue(stage.get(() -> plant.isPathSelected(pizza())), "selected at the answer");
    assertTrue(selected.containsKey("inViewAfterMs"), selected.toString());
    assertTrue(selected.containsKey("actedAfterMs"), selected.toString());

    awaitTheFailure();
  }

  // The same failing paint, by real input: the press is sent and the call answered, and the
  // application has its failure.
  @Test
  void aDoubleClickByRealInputThatOpensAPathIsSentAndAnsweredAsDone() throws Exception {
    Map<String, Object> clicked =
        driver.perform(
            arguments(
                "action", "double_click", "query", PLANT, "path", PIZZA, "timeout_ms", 5_000));

    assertEquals("robot", clicked.get("method"));
    assertEquals(1, stage.input().sent.size(), "the click was sent");
    assertTrue(clicked.containsKey("inViewAfterMs"), clicked.toString());
    assertTrue(clicked.containsKey("actedAfterMs"), clicked.toString());

    awaitTheFailure();
  }

  /** The application has its failure, on the event thread, a moment after the answer at most. */
  private void awaitTheFailure() throws InterruptedException {
    long until = System.nanoTime() + 5_000_000_000L;

    while (failures.isEmpty() && System.nanoTime() < until) {
      Thread.sleep(20);
    }

    assertTrue(
        failures.stream().anyMatch(failure -> failure.startsWith("a paint that fails on AWT")),
        failures.toString());
  }

  private TreePath pizza() {
    DefaultMutableTreeNode root = (DefaultMutableTreeNode) plant.getModel().getRoot();
    DefaultMutableTreeNode food = (DefaultMutableTreeNode) root.getChildAt(2);

    return new TreePath(((DefaultMutableTreeNode) food.getChildAt(1)).getPath());
  }

  /** A repaint manager whose paint always fails, as an application's own paint can. */
  private static final class ThrowingRepaintManager extends RepaintManager {

    @Override
    public void paintDirtyRegions() {
      throw new IllegalStateException("a paint that fails");
    }
  }
}
