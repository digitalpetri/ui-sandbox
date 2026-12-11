package com.digitalpetri.swingagent.sample;

import java.awt.BorderLayout;
import java.awt.EventQueue;
import java.awt.FlowLayout;
import java.awt.event.MouseAdapter;
import java.util.function.Consumer;
import javax.swing.BorderFactory;
import javax.swing.JButton;
import javax.swing.JCheckBoxMenuItem;
import javax.swing.JDialog;
import javax.swing.JFrame;
import javax.swing.JLabel;
import javax.swing.JMenu;
import javax.swing.JMenuItem;
import javax.swing.JPanel;
import javax.swing.Timer;

/**
 * The Reports menu: a summary of the inventory, in a window that comes a moment after it was asked
 * for.
 *
 * <p>Applications do this all the time. A click starts some work, and the window shows when the
 * work is done, so the click's return is not the window. Whoever drives an application has to tell
 * "nothing came of it" from "nothing has come of it yet". The menu has both ways a window comes
 * late: one item shows it from work it queues behind the click, the other from a timer, as work off
 * the event thread does when it finishes.
 *
 * <p>Two more items are for what an action can meet. One holds the event thread for a while before
 * its window shows, as a listener that does its work in place does. The other lays a pane over the
 * whole window that takes every click, as a busy application's glass pane does.
 *
 * <p>The menu is there only where the application is told to have it, so that the window it always
 * was has the menus it always had.
 */
final class Reports {

  /** How long after the click the slow summary shows. */
  static final int SLOW_MS = 400;

  /** How long the busy summary keeps the event thread before it shows. */
  static final int BUSY_MS = 1500;

  static final String SUMMARY = "Summary…";
  static final String SLOW_SUMMARY = "Slow Summary…";
  static final String BUSY_SUMMARY = "Busy Summary…";
  static final String COVER = "Cover the Window";

  private Reports() {}

  /**
   * @param owner the window the summary belongs to. The summary does not block it.
   * @param inventory what the summary is of.
   * @param report told when a summary shows.
   */
  static JMenu menu(JFrame owner, Inventory inventory, Consumer<String> report) {
    // Queued behind the click: the window shows in the event thread's next turn.
    JMenuItem summary = new JMenuItem(SUMMARY);
    summary.addActionListener(
        event -> EventQueue.invokeLater(() -> show(owner, inventory, report)));

    // From a timer: when the click returns nothing is waiting, and the window shows all the same.
    JMenuItem slow = new JMenuItem(SLOW_SUMMARY);
    slow.addActionListener(event -> {
      SampleApp.workStarted();
      Timer later =
          new Timer(
              SLOW_MS,
              done -> {
                try {
                  show(owner, inventory, report);
                } finally {
                  SampleApp.workFinished();
                }
              });
      later.setRepeats(false);
      later.start();
    });

    // Done in place: the event thread is kept until the work is over, and the click does not return
    // before.
    JMenuItem busy = new JMenuItem(BUSY_SUMMARY);
    busy.addActionListener(event -> {
      keepTheEventThread(BUSY_MS);
      show(owner, inventory, report);
    });

    // A pane over everything the window holds. It shows nothing and takes every click.
    JPanel pane = new JPanel();
    pane.setName("cover");
    pane.setOpaque(false);
    pane.addMouseListener(new MouseAdapter() {});

    owner.setGlassPane(pane);

    JCheckBoxMenuItem cover = new JCheckBoxMenuItem(COVER);
    cover.addActionListener(event -> pane.setVisible(cover.isSelected()));

    JMenu reports = new JMenu("Reports");
    reports.add(summary);
    reports.add(slow);
    reports.add(busy);
    reports.addSeparator();
    reports.add(cover);

    return reports;
  }

  private static void keepTheEventThread(int millis) {
    try {
      Thread.sleep(millis);
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
    }
  }

  private static void show(JFrame owner, Inventory inventory, Consumer<String> report) {
    int items = inventory.getRowCount();

    JLabel text = new JLabel(items == 1 ? "1 item" : items + " items");
    text.setName("summaryText");
    text.setBorder(BorderFactory.createEmptyBorder(16, 24, 8, 24));

    JDialog dialog = new JDialog(owner, "Summary", false);
    dialog.setName("summary");

    JButton close = new JButton("Close");
    close.addActionListener(event -> dialog.dispose());

    JPanel buttons = new JPanel(new FlowLayout(FlowLayout.RIGHT));
    buttons.add(close);

    dialog.add(text, BorderLayout.CENTER);
    dialog.add(buttons, BorderLayout.SOUTH);

    dialog.setDefaultCloseOperation(JDialog.DISPOSE_ON_CLOSE);
    dialog.pack();
    dialog.setLocationRelativeTo(owner);
    dialog.setVisible(true);

    report.accept("Opened the summary");
  }
}
