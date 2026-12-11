package com.digitalpetri.swingagent.sample;

import java.awt.Color;
import java.awt.Component;
import java.awt.Graphics;
import javax.swing.Icon;

/** A small painted icon, for the controls that show a picture and no words. */
enum Glyph implements Icon {

  /** A filled square. */
  SQUARE {
    @Override
    void paint(Graphics g, int x, int y) {
      g.fillRect(x + 2, y + 2, SIZE - 4, SIZE - 4);
    }
  },

  /** A plus sign: add something. */
  PLUS {
    @Override
    void paint(Graphics g, int x, int y) {
      g.fillRect(x + 7, y + 2, 2, SIZE - 4);
      g.fillRect(x + 2, y + 7, SIZE - 4, 2);
    }
  },

  /** Three bars: options. */
  BARS {
    @Override
    void paint(Graphics g, int x, int y) {
      for (int bar = 0; bar < 3; bar++) {
        g.fillRect(x + 2, y + 3 + bar * 4, SIZE - 4, 2);
      }
    }
  };

  private static final int SIZE = 16;

  abstract void paint(Graphics g, int x, int y);

  @Override
  public void paintIcon(Component c, Graphics g, int x, int y) {
    g.setColor(Color.DARK_GRAY);

    paint(g, x, y);
  }

  @Override
  public int getIconWidth() {
    return SIZE;
  }

  @Override
  public int getIconHeight() {
    return SIZE;
  }
}
