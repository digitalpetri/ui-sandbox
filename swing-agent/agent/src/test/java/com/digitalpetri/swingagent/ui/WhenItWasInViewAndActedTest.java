package com.digitalpetri.swingagent.ui;

import static com.digitalpetri.swingagent.ui.Stage.arguments;
import static com.digitalpetri.swingagent.ui.Stage.map;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Rectangle;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import javax.swing.JButton;
import javax.swing.JComponent;
import javax.swing.JList;
import javax.swing.JScrollPane;
import javax.swing.JTree;
import javax.swing.Timer;
import javax.swing.tree.DefaultMutableTreeNode;
import javax.swing.tree.DefaultTreeModel;
import javax.swing.tree.TreePath;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * What an action says of when, inside its call, its target came into view and its first input was
 * sent: {@code inViewAfterMs} where the call brought the target there, and {@code actedAfterMs}.
 */
class WhenItWasInViewAndActedTest {

  private static final Map<String, Object> SAVE = map("role", "button", "text", "Save");
  private static final Map<String, Object> PLANT = map("name", "plant");
  private static final Map<String, Object> CANVAS = map("name", "canvas");

  /** A row of a list that its pane, 120 pixels high, shows only once it is scrolled there. */
  private static final Map<String, Object> ROW_40 = map("query", map("name", "rows"), "index", 40);

  private static final int ROWS_IN_THE_LIST = 60;

  /** A node under a branch the tree shows closed. */
  private static final List<String> PIZZA = List.of("JTree", "food", "pizza");

  /**
   * How far apart an answer's two moments are at the least, in the tests that hold the pretend
   * input back before its first press.
   */
  private static final long HELD_BACK_MS = 40;

  /**
   * How long the input is held back for that: a millisecond longer. An answer says the moment in
   * view rounded up to a whole millisecond and the moment it acted rounded down, so its two numbers
   * can stand up to a millisecond nearer than the moments did.
   */
  private static final long PAUSE_MS = HELD_BACK_MS + 1;

  private Stage stage;
  private SwingDriver driver;

  private final AtomicInteger saves = new AtomicInteger();

  private JTree plant;
  private JList<String> rows;

  @BeforeEach
  void openStage() {
    stage = Stage.open();
    driver = stage.driver();

    stage.window(
        "Sample",
        content -> {
          JButton save = new JButton("Save");
          save.addActionListener(event -> saves.incrementAndGet());

          plant = new JTree();
          plant.setName("plant");

          JScrollPane scrolled = new JScrollPane(plant);
          scrolled.setPreferredSize(new Dimension(200, 120));

          JComponent canvas = new JComponent() {};
          canvas.setName("canvas");
          canvas.setPreferredSize(new Dimension(80, 40));

          String[] items = new String[ROWS_IN_THE_LIST];

          for (int i = 0; i < items.length; i++) {
            items[i] = "Row " + i;
          }

          rows = new JList<>(items);
          rows.setName("rows");

          JScrollPane rowsScrolled = new JScrollPane(rows);
          rowsScrolled.setPreferredSize(new Dimension(120, 120));

          content.setLayout(new FlowLayout());
          content.add(save);
          content.add(scrolled);
          content.add(canvas);
          content.add(rowsScrolled);
        });
  }

  @AfterEach
  void closeStage() {
    stage.close();
  }

  // A caller cuts a video at inViewAfterMs: where the call brought nothing into view it must not
  // say it did.
  @Test
  void anActionOnATargetAlreadyInViewSaysOnlyWhenItWasCarriedOut() throws ToolException {
    long began = System.nanoTime();
    Map<String, Object> pressed = driver.perform(arguments("action", "click", "query", SAVE));
    long tookMs = millisSince(began);

    assertEquals("component", pressed.get("method"));
    assertEquals(1, saves.get());

    assertFalse(pressed.containsKey("inViewAfterMs"), pressed.toString());
    assertWithin(pressed.get("actedAfterMs"), 0, tookMs);
  }

  // By real input the press goes in a later turn than the opening, and the two moments must say so.
  @Test
  void aClickByRealInputSaysItsPressWentAfterTheNodeCameIntoView() throws ToolException {
    stage.input().beforeSending = () -> pause(PAUSE_MS);

    long began = System.nanoTime();
    Map<String, Object> clicked =
        driver.perform(arguments("action", "double_click", "query", PLANT, "path", PIZZA));
    long tookMs = millisSince(began);

    assertEquals("robot", clicked.get("method"));
    assertEquals(1, stage.input().sent.size());

    long inView = assertWithin(clicked.get("inViewAfterMs"), 0, tookMs);
    long acted = assertWithin(clicked.get("actedAfterMs"), inView + HELD_BACK_MS, tookMs);

    assertTrue(acted - inView >= HELD_BACK_MS, clicked.toString());
  }

  // A window raised between the plan and the first look left the call saying nothing of when its
  // target came into view.
  @Test
  void aWindowRaisedBeforeTheFirstLookAtItSaysWhenItsTargetCameIntoView() throws ToolException {
    // Not the active window as the click is planned, and the active one by the time the agent asks.
    stage.setActive(false);
    stage.beforeRealInput(() -> stage.setActive(true));
    stage.input().beforeSending = () -> pause(PAUSE_MS);

    long began = System.nanoTime();
    Map<String, Object> clicked = driver.perform(arguments("action", "click", "query", CANVAS));
    long tookMs = millisSince(began);

    assertEquals("robot", clicked.get("method"));

    long inView = assertWithin(clicked.get("inViewAfterMs"), 0, tookMs);
    assertWithin(clicked.get("actedAfterMs"), inView + HELD_BACK_MS, tookMs);
  }

  // A drag's far end scrolled into view by the call was not said to have come into view.
  @Test
  void aDragByRealInputWhoseFarEndIsScrolledIntoViewSaysWhenItCameIntoView() throws ToolException {
    stage.input().beforeSending = () -> pause(PAUSE_MS);

    long began = System.nanoTime();
    Map<String, Object> dragged =
        driver.perform(arguments("action", "drag", "query", CANVAS, "to", ROW_40));
    long tookMs = millisSince(began);

    assertEquals("robot", dragged.get("method"));
    assertEquals(1, stage.input().sent.size(), stage.input().sent.toString());

    long inView = assertWithin(dragged.get("inViewAfterMs"), 0, tookMs);
    assertWithin(dragged.get("actedAfterMs"), inView + HELD_BACK_MS, tookMs);
  }

  // A node that loads while the call looks for it is in view only once it came, not when the
  // looking began.
  @Test
  void aNodeThatCameWhileTheCallLookedForItWasInViewOnlyOnceItCame() throws ToolException {
    DefaultTreeModel model = (DefaultTreeModel) stage.get(() -> plant.getModel());
    DefaultMutableTreeNode colors =
        (DefaultMutableTreeNode) ((DefaultMutableTreeNode) model.getRoot()).getChildAt(0);

    Timer arrives =
        new Timer(
            80,
            event ->
                model.insertNodeInto(
                    new DefaultMutableTreeNode("mauve"), colors, colors.getChildCount()));
    arrives.setRepeats(false);

    long began = System.nanoTime();
    stage.run(arrives::start);

    Map<String, Object> selected =
        driver.perform(
            arguments(
                "action", "select", "query", PLANT, "path", List.of("JTree", "colors", "mauve")));
    long tookMs = millisSince(began);

    long inView = assertWithin(selected.get("inViewAfterMs"), 60, tookMs);
    assertWithin(selected.get("actedAfterMs"), inView, tookMs);
  }

  /** Asserts that an answer's number of milliseconds lies within a range, and returns it. */
  private static long assertWithin(Object value, long least, long most) {
    assertTrue(value instanceof Number, "a number of milliseconds: " + value);

    long millis = ((Number) value).longValue();

    assertTrue(
        millis >= least && millis <= most, millis + " ms, which is not in " + least + ".." + most);

    return millis;
  }

  /** Whether a row of the list lies wholly inside what its pane shows. On the event thread. */
  private boolean rowShows(int index) {
    Rectangle row = rows.getCellBounds(index, index);

    return rows.getVisibleRect().contains(row);
  }

  private TreePath path(List<String> texts) {
    DefaultTreeModel model = (DefaultTreeModel) plant.getModel();
    DefaultMutableTreeNode node = (DefaultMutableTreeNode) model.getRoot();

    for (String text : texts.subList(1, texts.size())) {
      for (int i = 0; i < node.getChildCount(); i++) {
        DefaultMutableTreeNode child = (DefaultMutableTreeNode) node.getChildAt(i);

        if (text.equals(child.getUserObject())) {
          node = child;
          break;
        }
      }
    }

    return new TreePath(node.getPath());
  }

  private static long millisSince(long nanos) {
    return (System.nanoTime() - nanos) / 1_000_000 + 1;
  }

  private static void pause(long millis) {
    try {
      Thread.sleep(millis);
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
    }
  }
}
