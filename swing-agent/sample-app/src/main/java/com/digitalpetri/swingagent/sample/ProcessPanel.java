package com.digitalpetri.swingagent.sample;

import java.awt.Dimension;
import java.awt.GraphicsEnvironment;
import java.awt.Point;
import java.awt.Rectangle;
import java.awt.datatransfer.DataFlavor;
import java.awt.datatransfer.StringSelection;
import java.awt.datatransfer.Transferable;
import java.awt.datatransfer.UnsupportedFlavorException;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.io.IOException;
import java.util.List;
import java.util.function.Supplier;
import javax.swing.BorderFactory;
import javax.swing.DropMode;
import javax.swing.JButton;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JList;
import javax.swing.JPanel;
import javax.swing.JTextField;
import javax.swing.TransferHandler;
import org.jspecify.annotations.Nullable;

/**
 * The Process tab: a painted valve, the setpoint, and the button that starts a viewer. The window
 * has it only when the application is asked for it.
 *
 * <p>Under them, parts that are dragged onto lines: a list that Swing itself drags from, and, where
 * the application is asked for it, a spare part that a listener of the application's own drags. An
 * application can also be told to let the first drags out of each come to nothing, as a busy one
 * does now and then: it has nothing to hand over when the drag begins, and Swing then starts no
 * drag and drop and says nothing.
 *
 * <p>Everything in it is put where it goes once, and stays there whatever room the tab has: no
 * layout moves it. The picture of the valve comes first, in the corner, so that not even the fonts
 * of the machine, which decide how large the other controls are, have a say in where it is.
 */
final class ProcessPanel extends JPanel {

  /** How far the picture of the valve is from the top and from the left of the tab. */
  static final int MIMIC_INSET = 12;

  private static final int GAP = 12;

  private static final int LIST_WIDTH = 96;

  private final Model model;

  private final JTextField setpoint = new JTextField(10);

  /** How far the pointer goes with the button down before the spare part is dragged. */
  private static final int DRAGGED_FROM = 5;

  /**
   * The tab as it always was: no spare part, and every drag taken up.
   *
   * @param model the application.
   * @param openViewer starts a viewer.
   */
  ProcessPanel(Model model, Runnable openViewer) {
    this(model, openViewer, false, 0);
  }

  /**
   * @param model the application.
   * @param openViewer starts a viewer.
   * @param spare whether the tab has its spare part.
   * @param dragsLost how many drags out of each source come to nothing before one is taken up.
   */
  ProcessPanel(Model model, Runnable openViewer, boolean spare, int dragsLost) {
    super(null);

    this.model = model;

    setName("process");

    setpoint.setName("setpoint");
    setpoint.setText(model.plant().setpoint());
    setpoint.addActionListener(event -> writeSetpoint());

    JLabel setpointLabel = new JLabel("Setpoint:");
    setpointLabel.setLabelFor(setpoint);

    JButton set = new JButton("Set");
    set.addActionListener(event -> writeSetpoint());

    JButton viewer = new JButton("Open Viewer");
    viewer.setName("openViewer");
    viewer.setToolTipText("Opens a viewer of the items, in a JVM of its own");
    viewer.addActionListener(event -> openViewer.run());

    // Whoever writes the setpoint, on whichever face, it is shown here.
    model.plant().onChange(() -> setpoint.setText(model.plant().setpoint()));

    ValveMimic mimic = new ValveMimic(model.plant(), model::turnValve);

    // The picture in the corner. Under it the setpoint, in one line. Under that the button.
    int top = MIMIC_INSET;

    mimic.setBounds(MIMIC_INSET, top, ValveMimic.SIZE.width, ValveMimic.SIZE.height);
    add(mimic);

    top += ValveMimic.SIZE.height + GAP;

    int left = MIMIC_INSET;
    int lineHeight = 0;

    for (JComponent inLine : List.of(setpointLabel, setpoint, set)) {
      lineHeight = Math.max(lineHeight, inLine.getPreferredSize().height);
    }

    for (JComponent inLine : List.of(setpointLabel, setpoint, set)) {
      Dimension size = inLine.getPreferredSize();

      inLine.setBounds(left, top + (lineHeight - size.height) / 2, size.width, size.height);
      add(inLine);

      left += size.width + 4;
    }

    top += lineHeight + GAP;

    viewer.setBounds(new Rectangle(new Point(MIMIC_INSET, top), viewer.getPreferredSize()));
    add(viewer);

    top += viewer.getPreferredSize().height + GAP;

    // Parts, which are dragged, and lines, which take them. A part dropped on a line is noted, part
    // and line.
    JList<String> parts = new JList<>(new String[] {"Pump", "Valve", "Tank"});
    parts.setName("parts");

    // A list can be told to start drag and drop only where there is a display to drag across.
    if (!GraphicsEnvironment.isHeadless()) {
      parts.setDragEnabled(true);
    }

    // The list's own handler hands over what is selected. One that sometimes has nothing to hand
    // over takes its place only where drags are to be lost: the list is otherwise as Swing made it.
    if (dragsLost > 0) {
      parts.setTransferHandler(new HandsOver(dragsLost, parts::getSelectedValue));
    }

    JList<String> lines = new JList<>(new String[] {"Line 1", "Line 2", "Line 3"});
    lines.setName("lines");
    lines.setDropMode(DropMode.ON);
    lines.setTransferHandler(new LineDrops(model, lines));

    int listsHeight = Math.max(parts.getPreferredSize().height, lines.getPreferredSize().height);

    parts.setBounds(MIMIC_INSET, top, LIST_WIDTH, listsHeight);
    lines.setBounds(MIMIC_INSET + LIST_WIDTH + GAP, top, LIST_WIDTH, listsHeight);

    add(parts);
    add(lines);

    top += listsHeight + GAP;

    // A spare part, under the lists, where nothing that was there before is moved by it.
    if (spare) {
      JLabel gasket = sparePart(dragsLost);

      gasket.setBounds(MIMIC_INSET, top, LIST_WIDTH, gasket.getPreferredSize().height);
      add(gasket);

      top += gasket.getPreferredSize().height + GAP;
    }

    // As much room as all of it takes, for whoever asks how large the tab would like to be.
    setPreferredSize(
        new Dimension(
            Math.max(
                    Math.max(left, MIMIC_INSET + ValveMimic.SIZE.width),
                    MIMIC_INSET + 2 * LIST_WIDTH + GAP)
                + GAP,
            top));
  }

  /**
   * A spare part that is dragged onto a line as an application drags what Swing does not drag for
   * it: a transfer handler that hands the part over, and a listener of the application's own that
   * exports it as a drag once the pointer has gone a little way with the button down.
   */
  private static JLabel sparePart(int dragsLost) {
    JLabel gasket = new JLabel("Gasket");
    gasket.setName("spare");
    gasket.setOpaque(true);
    gasket.setBorder(BorderFactory.createEtchedBorder());

    gasket.setTransferHandler(new HandsOver(dragsLost, gasket::getText));

    MouseAdapter drags =
        new MouseAdapter() {

          private @Nullable MouseEvent pressed;

          @Override
          public void mousePressed(MouseEvent event) {
            pressed = event;
          }

          @Override
          public void mouseReleased(MouseEvent event) {
            pressed = null;
          }

          @Override
          public void mouseDragged(MouseEvent event) {
            MouseEvent from = pressed;

            if (from == null
                || Math.abs(event.getX() - from.getX()) <= DRAGGED_FROM
                    && Math.abs(event.getY() - from.getY()) <= DRAGGED_FROM) {
              return;
            }

            // Once for a press: a drag that the handler does not take up is not offered again.
            pressed = null;

            gasket.getTransferHandler().exportAsDrag(gasket, from, TransferHandler.COPY);
          }
        };

    gasket.addMouseListener(drags);
    gasket.addMouseMotionListener(drags);

    return gasket;
  }

  /**
   * Hands a part over to whoever it is dragged to, as text. For its first drags it can be told to
   * have nothing to hand over. Swing then starts no drag and drop, and tells nobody.
   */
  static final class HandsOver extends TransferHandler {

    private static final long serialVersionUID = 1L;

    private final transient Supplier<@Nullable String> part;

    private int toLose;

    /**
     * @param toLose how many times there is nothing to hand over before there is.
     * @param part what is handed over, when it is asked for.
     */
    HandsOver(int toLose, Supplier<@Nullable String> part) {
      this.toLose = toLose;
      this.part = part;
    }

    @Override
    public int getSourceActions(JComponent component) {
      return COPY;
    }

    @Override
    protected @Nullable Transferable createTransferable(JComponent component) {
      return handedOver();
    }

    /** What a drag that begins now carries, or null where this one comes to nothing. */
    @Nullable Transferable handedOver() {
      if (toLose > 0) {
        toLose--;

        return null;
      }

      String text = part.get();

      return text == null ? null : new StringSelection(text);
    }
  }

  /**
   * Takes a part that is dropped on a line, or pasted onto the line that is selected, and has the
   * application take note of it: which part, on which line.
   */
  private static final class LineDrops extends TransferHandler {

    private static final long serialVersionUID = 1L;

    private final transient Model model;
    private final JList<String> lines;

    LineDrops(Model model, JList<String> lines) {
      this.model = model;
      this.lines = lines;
    }

    @Override
    public boolean canImport(TransferSupport support) {
      return support.isDataFlavorSupported(DataFlavor.stringFlavor);
    }

    @Override
    public boolean importData(TransferSupport support) {
      int line =
          support.isDrop()
              ? ((JList.DropLocation) support.getDropLocation()).getIndex()
              : lines.getSelectedIndex();

      if (line < 0 || !canImport(support)) {
        return false;
      }

      try {
        String part = (String) support.getTransferable().getTransferData(DataFlavor.stringFlavor);

        model.gesture("drop", part.strip(), lines.getModel().getElementAt(line));

        return true;
      } catch (UnsupportedFlavorException | IOException e) {
        return false;
      }
    }
  }

  /**
   * Writes what the field holds. What is no number is turned down, and the field shows the setpoint
   * again.
   */
  private void writeSetpoint() {
    try {
      model.writeSetpoint(setpoint.getText());
    } catch (IllegalArgumentException e) {
      model.journal().note(e.getMessage());
    }

    setpoint.setText(model.plant().setpoint());
  }
}
