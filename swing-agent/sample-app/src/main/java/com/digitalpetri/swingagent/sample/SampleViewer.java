package com.digitalpetri.swingagent.sample;

import java.awt.BorderLayout;
import java.io.BufferedInputStream;
import java.io.DataInputStream;
import java.io.EOFException;
import java.io.IOException;
import java.lang.reflect.InvocationTargetException;
import java.util.List;
import java.util.StringJoiner;
import javax.swing.BorderFactory;
import javax.swing.JFrame;
import javax.swing.JLabel;
import javax.swing.JScrollPane;
import javax.swing.JTable;
import javax.swing.SwingUtilities;
import javax.swing.UIManager;
import javax.swing.table.DefaultTableModel;

/**
 * The viewer: a second application, in a JVM of its own, that the sample application starts. Its
 * window shows the sample application's items and lets nobody change them.
 *
 * <p>It is told the items through its standard input, as {@link ViewerFeed} has them, and says on
 * its standard output what its table shows each time it has been told. When its input ends, it
 * closes.
 */
public final class SampleViewer {

  private final JFrame frame = new JFrame("Sample Viewer");

  private final DefaultTableModel items =
      new DefaultTableModel(ViewerFeed.COLUMNS.toArray(), 0) {
        @Override
        public boolean isCellEditable(int row, int column) {
          return false;
        }
      };

  private final JLabel status = new JLabel("No items");

  private SampleViewer() {}

  /**
   * Starts the viewer.
   *
   * @param args ignored.
   * @throws InterruptedException if the viewer is interrupted before its window is up.
   * @throws InvocationTargetException if the window can't be made.
   */
  public static void main(String[] args) throws InterruptedException, InvocationTargetException {
    SampleViewer[] viewer = new SampleViewer[1];

    SwingUtilities.invokeAndWait(() -> {
      // The look and feel of the application that started it, set before the first component is
      // made.
      try {
        UIManager.setLookAndFeel(UIManager.getCrossPlatformLookAndFeelClassName());
      } catch (Exception e) {
        throw new IllegalStateException(e);
      }

      viewer[0] = new SampleViewer();
      viewer[0].show();
    });

    int exit = 0;

    try (DataInputStream feed = new DataInputStream(new BufferedInputStream(System.in))) {
      for (List<List<String>> rows = ViewerFeed.receive(feed);
          rows != null;
          rows = ViewerFeed.receive(feed)) {
        List<List<String>> told = rows;

        SwingUtilities.invokeLater(() -> viewer[0].show(told));
      }
    } catch (EOFException e) {
      // The application went away in the middle of telling. That ends the viewer like any other
      // end.
    } catch (IOException e) {
      System.err.println("[sample-viewer] " + e.getMessage());

      exit = 2;
    }

    System.exit(exit);
  }

  private void show() {
    JTable table = new JTable(items);
    table.setName("viewerItems");

    status.setName("viewerStatus");
    status.setBorder(BorderFactory.createEmptyBorder(4, 8, 4, 8));

    frame.setName("viewerWindow");
    frame.setDefaultCloseOperation(JFrame.EXIT_ON_CLOSE);

    frame.add(new JScrollPane(table), BorderLayout.CENTER);
    frame.add(status, BorderLayout.SOUTH);

    // Over the lower right of the application's window, clear of its menus, its tool bar and its
    // tabs.
    frame.setSize(480, 320);
    frame.setLocation(560, 400);
    frame.setVisible(true);
  }

  /** Shows the rows it was told, and says on standard output what the table now shows. */
  private void show(List<List<String>> rows) {
    items.setRowCount(0);

    for (List<String> row : rows) {
      items.addRow(row.toArray());
    }

    status.setText(rows.size() == 1 ? "1 item" : rows.size() + " items");

    StringJoiner names = new StringJoiner(", ", "[", "]");

    for (int row = 0; row < items.getRowCount(); row++) {
      names.add(InventoryFile.quote(String.valueOf(items.getValueAt(row, 0))));
    }

    System.out.println("[sample-viewer] showing " + names);
    System.out.flush();
  }
}
