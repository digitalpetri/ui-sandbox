package com.digitalpetri.swingagent.ui;

import static com.digitalpetri.swingagent.ui.Results.object;
import static com.digitalpetri.swingagent.ui.Stage.arguments;
import static com.digitalpetri.swingagent.ui.Stage.map;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.Component;
import java.awt.Container;
import java.awt.Dimension;
import java.awt.Point;
import java.awt.Rectangle;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import javax.swing.JButton;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTable;
import javax.swing.JViewport;
import javax.swing.SwingUtilities;
import javax.swing.table.DefaultTableModel;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * What {@code perform} says of the part of its target that shows.
 *
 * <p>A component's bounds are all of it, and a component in a scroll pane is larger than what
 * anyone sees. An outline drawn from the bounds alone took in a whole table, down past the bottom
 * of the display, for a click on one cell. Whoever draws where an action landed needs the part that
 * is on screen.
 */
class ShowingTest {

  private final AtomicInteger presses = new AtomicInteger();

  private Stage stage;
  private SwingDriver driver;

  private Container content;
  private JViewport tallViewport;
  private JViewport hiddenViewport;
  private JViewport tableViewport;
  private JTable rows;

  @BeforeEach
  void openStage() {
    stage = Stage.open();
    driver = stage.driver();

    stage.window(
        "Sample",
        pane -> {
          content = pane;

          // Taller than its scroll pane by far, as a text area of many lines is.
          JPanel tall = new JPanel();
          tall.setName("tall");
          tall.setPreferredSize(new Dimension(280, 2000));

          JScrollPane scrolledTall = new JScrollPane(tall);
          scrolledTall.setBounds(10, 10, 300, 150);
          tallViewport = scrolledTall.getViewport();

          // Wider than the window has room for, with nothing to scroll it: it hangs over the right
          // edge.
          JButton hanging = new JButton("Hanging");
          hanging.setBounds(600, 200, 900, 30);
          hanging.addActionListener(event -> presses.incrementAndGet());

          // In a scroll pane, below what the scroll pane shows.
          JButton below = new JButton("Below");
          below.setBounds(10, 300, 100, 30);
          below.addActionListener(event -> presses.incrementAndGet());

          JPanel long1 = new JPanel(null);
          long1.setPreferredSize(new Dimension(180, 400));
          long1.add(below);

          JScrollPane scrolledBelow = new JScrollPane(long1);
          scrolledBelow.setBounds(10, 250, 200, 60);
          hiddenViewport = scrolledBelow.getViewport();

          JButton plain = new JButton("Plain");
          plain.setBounds(10, 330, 100, 30);
          plain.addActionListener(event -> presses.incrementAndGet());

          DefaultTableModel model = new DefaultTableModel(new Object[] {"Key", "Value"}, 0);

          for (int i = 0; i < 40; i++) {
            model.addRow(new Object[] {"key-" + i, "value-" + i});
          }

          rows = new JTable(model);
          rows.setName("rows");

          JScrollPane scrolledRows = new JScrollPane(rows);
          scrolledRows.setBounds(330, 10, 250, 120);
          tableViewport = scrolledRows.getViewport();

          pane.setLayout(null);

          for (Component component :
              List.of(scrolledTall, hanging, scrolledBelow, plain, scrolledRows)) {
            pane.add(component);
          }
        });
  }

  @AfterEach
  void closeStage() {
    stage.close();
  }

  // An outline drawn from the bounds alone took in a whole table, down past the bottom of the
  // display, for one cell.
  @Test
  void aTargetInAScrollPaneThatIsScrolledPartWayShowsWhatItsViewportShows() throws ToolException {
    stage.run(() -> tallViewport.setViewPosition(new Point(0, 700)));

    // A click at a point that is on show, so that nothing has to be scrolled to reach it.
    Map<String, Object> target =
        target(
            driver.perform(
                arguments(
                    "action",
                    "click",
                    "query",
                    map("name", "tall"),
                    "at",
                    List.of(20, 750),
                    "method",
                    "events")));

    Rectangle viewport = onScreen(tallViewport);

    // Its bounds are all of it: two thousand pixels, most of them above and below what shows.
    Rectangle bounds = rectangle(target.get("bounds"));

    assertEquals(2000, bounds.height);
    assertEquals(viewport.y - 700, bounds.y);

    // What shows is what the scroll pane shows of it.
    assertEquals(viewport, rectangle(target.get("showing")));
    assertTrue(viewport.height < 150, "the viewport is " + viewport);
  }

  // What shows of a target ends where its window does.
  @Test
  void aTargetThatHangsOverTheEdgeOfItsWindowShowsWhatIsInsideIt() throws ToolException {
    int before = presses.get();

    Map<String, Object> target =
        target(driver.perform(arguments("action", "click", "query", map("text", "Hanging"))));

    assertEquals(before + 1, presses.get());

    Rectangle bounds = rectangle(target.get("bounds"));
    Rectangle showing = rectangle(target.get("showing"));
    Rectangle inside = onScreen(content);

    // All nine hundred pixels of it, of which the window has room for some.
    assertEquals(900, bounds.width);
    assertTrue(bounds.x + bounds.width > inside.x + inside.width, bounds + " is inside " + inside);

    assertEquals(bounds.x, showing.x);
    assertEquals(
        inside.x + inside.width, showing.x + showing.width, "it shows as far as the window's edge");
    assertEquals(
        new Rectangle(bounds.x, bounds.y, inside.x + inside.width - bounds.x, 30), showing);
  }

  // The clip to the display was once removed with every test passing, since the tests had no
  // display.
  @Test
  void aTargetThatHangsOverTheEdgeOfTheDisplayShowsWhatIsOnTheDisplay() throws ToolException {
    Rectangle plain = onScreen(plainButton());

    // A display that ends in the middle of the button, across and down: the window reaches beyond
    // it, as a
    // window dragged half off the screen does.
    Rectangle display = new Rectangle(0, 0, plain.x + 40, plain.y + 12);

    stage.setDisplay(display);

    Map<String, Object> target =
        target(driver.perform(arguments("action", "click", "query", map("text", "Plain"))));

    assertEquals(plain, rectangle(target.get("bounds")));
    assertEquals(new Rectangle(plain.x, plain.y, 40, 12), rectangle(target.get("showing")));

    // An item's bounds are cut the same way: the first row of the table, which the display ends
    // across.
    Rectangle table = onScreen(rows);

    stage.setDisplay(new Rectangle(0, 0, table.x + 100, 2000));

    Rectangle row =
        rectangle(
            object(
                    driver
                        .perform(
                            arguments("action", "select", "query", map("name", "rows"), "row", 0))
                        .get("item"))
                .get("bounds"));

    assertEquals(table.x + 100, row.x + row.width, "the row is cut where the display ends: " + row);

    // And a target that is wholly beyond the display shows nothing.
    stage.setDisplay(new Rectangle(0, 0, 50, 40));

    assertFalse(
        target(driver.perform(arguments("action", "click", "query", map("text", "Plain"))))
            .containsKey("showing"));
  }

  private Component plainButton() {
    return stage.get(() -> {
      for (Component component : content.getComponents()) {
        if (component instanceof JButton button && button.getText().equals("Plain")) {
          return component;
        }
      }

      throw new AssertionError("there is no Plain button on stage");
    });
  }

  // A target of which nothing shows has no rectangle to outline.
  @Test
  void aTargetOfWhichNothingShowsHasNone() throws ToolException {
    stage.run(() -> hiddenViewport.setViewPosition(new Point(0, 0)));

    int before = presses.get();

    // The button is three hundred pixels down a panel of which sixty show. It can be pressed all
    // the same.
    Map<String, Object> target =
        target(driver.perform(arguments("action", "click", "query", map("text", "Below"))));

    assertEquals(before + 1, presses.get());
    assertEquals(4, ((List<?>) target.get("bounds")).size());
    assertFalse(target.containsKey("showing"), target.toString());

    // Scrolled to, it shows, as much of it as the scroll pane has room for.
    stage.run(() -> hiddenViewport.setViewPosition(new Point(0, 290)));

    Map<String, Object> scrolledTo =
        target(driver.perform(arguments("action", "click", "query", map("text", "Below"))));

    Rectangle showing = rectangle(scrolledTo.get("showing"));
    Rectangle bounds = rectangle(scrolledTo.get("bounds"));

    assertEquals(bounds.intersection(onScreen(hiddenViewport)), showing);
    assertTrue(showing.height > 0 && showing.height <= 30, showing.toString());
  }

  private static Map<String, Object> target(Map<String, Object> result) {
    return object(result.get("target"));
  }

  private static Rectangle rectangle(Object bounds) {
    List<?> numbers = (List<?>) bounds;

    return new Rectangle(
        (int) numbers.get(0), (int) numbers.get(1), (int) numbers.get(2), (int) numbers.get(3));
  }

  /** Where a component is on the stage's screen, asked on the event thread. */
  private Rectangle onScreen(Component component) {
    return stage.get(() -> {
      Point origin = new Point(0, 0);

      SwingUtilities.convertPointToScreen(origin, component);

      return new Rectangle(origin, component.getSize());
    });
  }
}
