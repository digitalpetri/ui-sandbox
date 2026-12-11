package com.digitalpetri.swingagent.ui;

import static com.digitalpetri.swingagent.ui.Stage.arguments;
import static com.digitalpetri.swingagent.ui.Stage.map;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeFalse;

import java.awt.BorderLayout;
import java.awt.Dimension;
import java.awt.EventQueue;
import java.awt.Graphics;
import java.awt.GraphicsEnvironment;
import java.awt.Window;
import java.lang.reflect.InvocationTargetException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.atomic.AtomicBoolean;
import javax.swing.JDialog;
import javax.swing.JFrame;
import javax.swing.JOptionPane;
import javax.swing.JScrollPane;
import javax.swing.JTree;
import javax.swing.text.Position;
import javax.swing.tree.TreePath;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * A select through the component of a node whose branch is closed, in a tree whose paint of the
 * open branch throws once, in an application whose failure handler reports a failure in a modal
 * dialog. The select is carried out in its call and answered as done; the dialog comes afterwards.
 *
 * <p>The dialog holds the event thread in an event loop of its own, so a failure reported inside
 * the turn that acts would hold the action until somebody closed it. So this runs only on the
 * display of the windowed tests' container, {@code ./gradlew :swing-agent:agent:testOnDisplay}: the
 * build leaves it out, and a headless JVM skips it.
 */
@Tag("display")
class AnApplicationsPaintThatFailsOnTheDisplayTest {

  /** How many rows the tree shows with its three branches closed. */
  private static final int CLOSED = 4;

  private final SwingDriver driver = new SwingDriver(Roots.WINDOWS, new RobotInput());

  /** Whether the tree's paint of an open branch has thrown yet: it throws once. */
  private final AtomicBoolean thrown = new AtomicBoolean();

  private Thread.UncaughtExceptionHandler handler;
  private JTree tree;

  @BeforeAll
  static void onlyOnADisplay() {
    assumeFalse(GraphicsEnvironment.isHeadless(), "a dialog needs a display of its own");
  }

  @BeforeEach
  void show() throws Exception {
    handler = Thread.getDefaultUncaughtExceptionHandler();

    // The application reports a failure in a modal dialog, from the event thread.
    Thread.setDefaultUncaughtExceptionHandler((thread, failure) -> {
      if (EventQueue.isDispatchThread()) {
        JOptionPane.showMessageDialog(
            null, failure.getMessage(), "Failed", JOptionPane.ERROR_MESSAGE);
      }
    });

    onEventThread(() -> {
      tree =
          new JTree() {
            @Override
            protected void paintComponent(Graphics g) {
              super.paintComponent(g);

              if (getRowCount() > CLOSED && thrown.compareAndSet(false, true)) {
                throw new IllegalStateException("the open branch could not be painted");
              }
            }
          };
      tree.setName("tree");

      JScrollPane scrolled = new JScrollPane(tree);
      scrolled.setPreferredSize(new Dimension(240, 220));

      JFrame frame = new JFrame("Plant");
      frame.setDefaultCloseOperation(JFrame.DISPOSE_ON_CLOSE);
      frame.getContentPane().add(scrolled, BorderLayout.CENTER);
      frame.pack();
      frame.setLocation(100, 100);
      frame.setVisible(true);
      frame.toFront();

      return null;
    });

    Thread.sleep(500);
    onEventThread(() -> null);
  }

  @AfterEach
  void closeEverything() throws Exception {
    Thread.setDefaultUncaughtExceptionHandler(handler);

    onEventThread(() -> {
      for (Window window : Window.getWindows()) {
        window.dispose();
      }

      return null;
    });
  }

  // On a real display: a failure dialog opened inside the turn that acts held the action until
  // somebody closed it.
  @Test
  void theSelectIsCarriedOutInItsCallAndTheDialogComesAfterwards() throws Exception {
    Map<String, Object> selected =
        driver.perform(
            arguments(
                "action",
                "select",
                "query",
                map("name", "tree"),
                "path",
                List.of("JTree", "food", "pizza"),
                "timeout_ms",
                5_000));

    assertEquals("component", selected.get("method"));
    assertTrue(selected.containsKey("inViewAfterMs"), selected.toString());
    assertTrue(
        onEventThread(() -> tree.isPathSelected(pizza())),
        "the node is selected as the answer comes");

    // The application has its failure all the same, in its dialog.
    long until = System.nanoTime() + 5_000_000_000L;

    while (!onEventThread(this::aDialogShows)) {
      assertTrue(System.nanoTime() < until, "the application's dialog never came");

      Thread.sleep(50);
    }

    assertTrue(thrown.get());
  }

  private boolean aDialogShows() {
    for (Window window : Window.getWindows()) {
      if (window instanceof JDialog && window.isShowing()) {
        return true;
      }
    }

    return false;
  }

  private TreePath pizza() {
    TreePath food = tree.getNextMatch("food", 0, Position.Bias.Forward);
    Object node = tree.getModel().getChild(food.getLastPathComponent(), 1);

    return food.pathByAddingChild(node);
  }

  private static <T> T onEventThread(Callable<T> work) throws Exception {
    List<T> result = new ArrayList<>(1);

    try {
      EventQueue.invokeAndWait(() -> {
        try {
          result.add(work.call());
        } catch (Exception e) {
          throw new IllegalStateException(e);
        }
      });
    } catch (InvocationTargetException e) {
      throw new AssertionError("the event thread failed", e.getCause());
    }

    return result.get(0);
  }
}
