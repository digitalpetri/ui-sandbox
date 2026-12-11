package com.digitalpetri.swingagent.sample;

import java.awt.Color;
import java.awt.Dimension;
import java.awt.Graphics;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.util.function.Consumer;
import javax.swing.JComponent;

/**
 * A component that paints itself and has no Swing structure for an agent to read. It counts the
 * presses it gets.
 */
final class Swatch extends JComponent {

  private static final Color GREEN = new Color(0x2E7D32);

  private int presses;

  /**
   * @param report told each time the swatch is pressed.
   */
  Swatch(Consumer<String> report) {
    setName("swatch");
    setPreferredSize(new Dimension(80, 28));

    addMouseListener(
        new MouseAdapter() {
          @Override
          public void mousePressed(MouseEvent e) {
            report.accept("Swatch clicked " + ++presses);
          }
        });
  }

  @Override
  protected void paintComponent(Graphics g) {
    g.setColor(GREEN);
    g.fillRect(0, 0, getWidth(), getHeight());
  }
}
