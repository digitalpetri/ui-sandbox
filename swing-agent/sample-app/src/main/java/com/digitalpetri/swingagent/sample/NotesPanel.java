package com.digitalpetri.swingagent.sample;

import java.awt.BorderLayout;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.util.function.Consumer;
import javax.swing.JButton;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTextArea;

/**
 * Two components that are larger than what shows of them, as real applications have.
 *
 * <p>The notes are a text area of more lines than its scroll pane shows at once, so its bounds
 * reach far above and below what anyone sees. The timeline is a strip wider than any window, and
 * nothing scrolls it: it hangs over the right edge of the window, and of the display.
 */
final class NotesPanel extends JPanel {

  private static final int LINES = 200;

  /** Wider than any window, and than most displays. */
  private static final int TIMELINE_WIDTH = 4000;

  /**
   * @param report told when the timeline is pressed.
   */
  NotesPanel(Consumer<String> report) {
    super(new BorderLayout());

    JTextArea notes = new JTextArea(lines());
    notes.setName("notes");
    notes.setCaretPosition(0);

    JButton timeline = new JButton("Timeline");
    timeline.setName("timeline");
    timeline.setPreferredSize(new Dimension(TIMELINE_WIDTH, 28));
    timeline.addActionListener(event -> report.accept("Timeline pressed"));

    // A flow layout gives the strip the width it asks for, whatever the window has room for.
    JPanel strip = new JPanel(new FlowLayout(FlowLayout.LEFT, 0, 0));
    strip.add(timeline);

    add(new JScrollPane(notes), BorderLayout.CENTER);
    add(strip, BorderLayout.SOUTH);
  }

  private static String lines() {
    StringBuilder lines = new StringBuilder();

    for (int line = 1; line <= LINES; line++) {
      lines.append("Note ").append(line).append('\n');
    }

    return lines.toString();
  }
}
