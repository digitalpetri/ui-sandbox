package com.digitalpetri.swingagent.sample;

import java.awt.Color;
import java.awt.Dimension;
import java.awt.Graphics;
import java.awt.Rectangle;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import javax.swing.JComponent;
import javax.swing.SwingUtilities;

/**
 * A picture of a pipe with a valve in it, which the application paints itself. A click on the valve
 * turns it, and the picture shows it: the valve changes colour, and the pipe beyond it fills or
 * empties.
 *
 * <p>There is no component here for an agent to find, no text and no accessible state: only pixels.
 * Whoever turns the valve has to know it by where it is and what it looks like. So its place and
 * its size never change, it is painted without smoothing, and nothing in the picture is drawn from
 * a font.
 */
public final class ValveMimic extends JComponent {

  /** The size of the picture, whatever the window does. */
  static final Dimension SIZE = new Dimension(200, 96);

  /** Where in the picture the valve is. Only a click in here turns it. */
  static final Rectangle VALVE = new Rectangle(76, 28, 48, 40);

  static final Color OPEN = new Color(0x2E7D32);
  static final Color CLOSED = new Color(0xC62828);

  static final Color FLOWING = new Color(0x1565C0);
  static final Color EMPTY = new Color(0x9E9E9E);

  private static final Color BACKGROUND = new Color(0xECEFF1);
  private static final Color OUTLINE = new Color(0x263238);

  private static final int PIPE_TOP = 42;
  private static final int PIPE_HEIGHT = 12;

  private final Plant plant;
  private final Runnable turn;

  private boolean wasOpen;
  private int turns;

  /**
   * @param plant whose valve the picture shows.
   * @param turn turns the valve.
   */
  ValveMimic(Plant plant, Runnable turn) {
    this.plant = plant;
    this.turn = turn;
    this.wasOpen = plant.isValveOpen();

    setName("mimic");

    setPreferredSize(SIZE);
    setMinimumSize(SIZE);
    setMaximumSize(SIZE);

    addMouseListener(
        new MouseAdapter() {
          @Override
          public void mousePressed(MouseEvent e) {
            if (SwingUtilities.isLeftMouseButton(e) && VALVE.contains(e.getPoint())) {
              turn.run();
            }
          }
        });

    plant.onChange(() -> {
      if (plant.isValveOpen() != wasOpen) {
        wasOpen = plant.isValveOpen();
        turns++;
      }

      repaint();
    });
  }

  /** Whether the valve is open. The picture shows it by a colour and says it nowhere. */
  public boolean isOpen() {
    return plant.isValveOpen();
  }

  /**
   * How often the valve has been turned since the application started. Nothing in the window shows
   * it.
   */
  public int turns() {
    return turns;
  }

  /**
   * Turns the valve, as a click on it does: it opens if it is closed, and closes if it is open. On
   * the event dispatch thread, like a click.
   */
  public void turn() {
    turn.run();
  }

  /** Where in the picture the valve is: the part a click turns it by. */
  public Rectangle valve() {
    return new Rectangle(VALVE);
  }

  @Override
  protected void paintComponent(Graphics g) {
    boolean open = plant.isValveOpen();

    int middle = VALVE.x + VALVE.width / 2;
    int centre = VALVE.y + VALVE.height / 2;

    g.setColor(BACKGROUND);
    g.fillRect(0, 0, SIZE.width, SIZE.height);

    g.setColor(OUTLINE);
    g.drawRect(0, 0, SIZE.width - 1, SIZE.height - 1);

    // The pipe is full as far as the valve, and beyond it only while the valve is open.
    g.setColor(FLOWING);
    g.fillRect(1, PIPE_TOP, VALVE.x - 1, PIPE_HEIGHT);

    g.setColor(open ? FLOWING : EMPTY);
    g.fillRect(
        VALVE.x + VALVE.width, PIPE_TOP, SIZE.width - VALVE.x - VALVE.width - 1, PIPE_HEIGHT);

    // The valve: two triangles that meet at their points, with a stem and a handle above them.
    int[] left = {VALVE.x, VALVE.x, middle};
    int[] right = {VALVE.x + VALVE.width, VALVE.x + VALVE.width, middle};
    int[] heights = {VALVE.y, VALVE.y + VALVE.height, centre};

    g.setColor(open ? OPEN : CLOSED);
    g.fillPolygon(left, heights, 3);
    g.fillPolygon(right, heights, 3);

    g.setColor(OUTLINE);
    g.drawPolygon(left, heights, 3);
    g.drawPolygon(right, heights, 3);

    g.fillRect(middle - 1, VALVE.y - 12, 3, centre - VALVE.y + 12);
    g.fillRect(middle - 12, VALVE.y - 15, 25, 4);
  }
}
