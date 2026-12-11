package com.digitalpetri.swingagent.ui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.Component;
import java.awt.Point;
import java.awt.event.MouseEvent;
import java.util.List;
import javax.swing.JCheckBox;
import javax.swing.JPanel;
import javax.swing.SwingUtilities;
import org.junit.jupiter.api.Test;

/**
 * Which of the presses dispatched at a click's point are the display's, read in the order they were
 * dispatched, as a component that sends a press on would have them.
 */
class ArrivalsTest {

  private static final Point SCREEN = new Point(300, 200);

  private final JPanel table = new JPanel();
  private final JCheckBox editor = new JCheckBox();

  // A press a component sends on carries its original's time and count, and was read as the
  // display's next press.
  @Test
  void aPressSentOnInsideItsOwnHandlingIsNoSecondPressOfTheDisplays() {
    Arrivals arrivals = new Arrivals(SCREEN, MouseEvent.BUTTON1);

    // A table's one-click editor: the table hears the press and sends it on to the editor, with
    // the same time, count and point, before the display releases the button.
    MouseEvent press = mouse(table, MouseEvent.MOUSE_PRESSED, 1, 1_000);

    arrivals.heard(press);
    arrivals.heard(SwingUtilities.convertMouseEvent(table, press, editor));
    arrivals.heard(mouse(table, MouseEvent.MOUSE_RELEASED, 1, 1_040));
    arrivals.heard(mouse(table, MouseEvent.MOUSE_CLICKED, 1, 1_040));
    arrivals.heard(mouse(table, MouseEvent.MOUSE_PRESSED, 2, 1_080));

    List<RealInput.Apart.Press> presses = arrivals.presses();

    assertEquals(2, arrivals.pressCount());
    assertEquals(List.of(1, 2), presses.stream().map(RealInput.Apart.Press::clickCount).toList());
    assertEquals(List.<Component>of(editor), presses.get(0).passedTo());
    assertEquals(table, presses.get(0).taker());
  }

  // A click sent on has its original's time: the last click is told by order, not by time.
  @Test
  void theLastClickIsTheOneDispatchedAfterTheLastPressesReleaseAndNotOneOfTheSameTime() {
    Arrivals arrivals = new Arrivals(SCREEN, MouseEvent.BUTTON1);

    // The toolkit took the first click and the second press in one millisecond.
    arrivals.heard(mouse(table, MouseEvent.MOUSE_PRESSED, 1, 1_000));
    arrivals.heard(mouse(table, MouseEvent.MOUSE_RELEASED, 1, 1_600));
    arrivals.heard(mouse(table, MouseEvent.MOUSE_CLICKED, 1, 1_600));
    arrivals.heard(mouse(table, MouseEvent.MOUSE_PRESSED, 1, 1_600));

    assertFalse(arrivals.released());
    assertFalse(arrivals.clicked(), "the first press's click was taken for the last one's");

    arrivals.heard(mouse(table, MouseEvent.MOUSE_RELEASED, 1, 1_640));

    assertTrue(arrivals.released());
    assertFalse(arrivals.clicked());

    arrivals.heard(mouse(table, MouseEvent.MOUSE_CLICKED, 1, 1_640));

    assertTrue(arrivals.clicked());
  }

  private static MouseEvent mouse(Component on, int id, int clickCount, long when) {
    return new MouseEvent(
        on, id, when, 0, 5, 5, SCREEN.x, SCREEN.y, clickCount, false, MouseEvent.BUTTON1);
  }
}
