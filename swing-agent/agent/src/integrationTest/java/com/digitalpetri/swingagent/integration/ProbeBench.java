package com.digitalpetri.swingagent.integration;

import java.awt.AWTEvent;
import java.awt.Color;
import java.awt.EventQueue;
import java.awt.Graphics;
import java.awt.Point;
import java.awt.Rectangle;
import java.awt.Toolkit;
import java.awt.datatransfer.DataFlavor;
import java.awt.datatransfer.StringSelection;
import java.awt.datatransfer.Transferable;
import java.awt.datatransfer.UnsupportedFlavorException;
import java.awt.dnd.DnDConstants;
import java.awt.dnd.DragGestureRecognizer;
import java.awt.dnd.DragSource;
import java.awt.dnd.DragSourceAdapter;
import java.awt.dnd.DragSourceDropEvent;
import java.awt.dnd.DropTarget;
import java.awt.dnd.DropTargetAdapter;
import java.awt.dnd.DropTargetDropEvent;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.TooManyListenersException;
import javax.swing.DefaultListModel;
import javax.swing.JComponent;
import javax.swing.JFrame;
import javax.swing.JLabel;
import javax.swing.JList;
import javax.swing.JPanel;
import javax.swing.SwingUtilities;
import javax.swing.Timer;
import javax.swing.TransferHandler;
import org.jspecify.annotations.Nullable;

/**
 * A window of the probe's for what a real drag must never do twice.
 *
 * <p>Most of its components do something with a drag by themselves, with listeners of their own,
 * and look to the agent like components that drag and drop stands ready for: one has a drag gesture
 * recognizer, the others a transfer handler for their clipboard and a neighbour that takes drops. A
 * second gesture sent to any of them does its work a second time. One starts drag and drop through
 * a drag source the agent can't hear, and one is a list of Swing's whose drag and drop is slow to
 * begin, or does not begin. The application can be told to be busy most of the time, and to take
 * long over a release.
 *
 * <p>What a drag did to each is asked for with {@code bench}, and answered a fact a line.
 */
final class ProbeBench {

  private ProbeBench() {}

  private static @Nullable Shapes shapes;

  private static final DefaultListModel<String> rows = new DefaultListModel<>();
  private static final DefaultListModel<String> taken = new DefaultListModel<>();

  private static int strokes;

  private static @Nullable JLabel piece;
  private static int pieceMoves;
  private static int boardPresses;

  private static int courierEnds;
  private static boolean courierHearsItsEnd;

  /** How long the crate's handler takes to say what it hands over. */
  private static volatile int crateTakesMs;

  /** For how many of its next drags the crate's handler has nothing to hand over. */
  private static volatile int crateLoses;

  /**
   * How long the application takes over the next release it is sent, before anyone else hears of
   * it: once, and then no time again.
   */
  private static volatile int nextReleaseTakesMs;

  /** How long a stroke takes to appear once the sketch's drag is let go. */
  private static final int STROKE_APPEARS_AFTER_MS = 500;

  /** Shows the window. Call on the event thread. */
  static void show() {
    JList<String> takes = new JList<>(taken);
    takes.setName("taken");
    takes.setTransferHandler(new TakesText());
    takes.setBounds(310, 10, 100, 100);

    Shapes canvas = new Shapes();
    canvas.setBounds(10, 10, 160, 100);
    shapes = canvas;

    JPanel bench = new JPanel(null);
    bench.add(canvas);
    bench.add(place(rowsThatAreMovedAcross(takes), 190, 10, 100, 100));
    bench.add(takes);
    bench.add(place(sketch(), 430, 10, 120, 100));
    bench.add(place(crate(), 570, 10, 100, 40));
    bench.add(place(board(), 10, 130, 300, 120));
    bench.add(place(courier(), 330, 130, 120, 40));

    // Before any listener of the agent's that is added for one drag: the toolkit tells its
    // listeners in the order they came.
    Toolkit.getDefaultToolkit()
        .addAWTEventListener(
            event -> {
              int millis = nextReleaseTakesMs;

              if (event.getID() == MouseEvent.MOUSE_RELEASED && millis > 0) {
                nextReleaseTakesMs = 0;

                keepTheEventThread(millis);
              }
            },
            AWTEvent.MOUSE_EVENT_MASK);

    JFrame frame = new JFrame("Bench");
    frame.setContentPane(bench);
    frame.setBounds(120, 400, 720, 310);
    frame.setDefaultCloseOperation(JFrame.DISPOSE_ON_CLOSE);
    frame.setVisible(true);
  }

  /**
   * Answers a question of the bench's.
   *
   * @return whether the question was one.
   */
  static boolean answer(String question) throws Exception {
    switch (question) {
      case "courier-hears-its-end" -> courierHearsItsEnd = true;
      case "crate-is-slow" -> crateTakesMs = 600;
      case "crate-loses-one-slowly" -> {
        crateTakesMs = 1300;
        crateLoses = 1;
      }
      case "crate-loses-every-drag" -> crateLoses = Integer.MAX_VALUE;
      case "release-taken-after-4s" -> nextReleaseTakesMs = 4000;
      case "release-taken-after-6s" -> nextReleaseTakesMs = 6000;
      case "busy-600-of-700" ->
          // An application that is busy most of the time: its event thread is kept for 600 ms of
          // every 700.
          EventQueue.invokeAndWait(() -> new Timer(700, tick -> keepTheEventThread(600)).start());
      case "bench" -> EventQueue.invokeAndWait(ProbeBench::sayWhatWasDone);
      default -> {
        return false;
      }
    }

    return true;
  }

  private static void sayWhatWasDone() {
    Shapes canvas = shapes;
    JLabel moved = piece;

    if (canvas == null || moved == null) {
      System.out.println("bench|not shown");

      return;
    }

    System.out.println("box|" + canvas.box.x + "," + canvas.box.y);
    System.out.println("boxMoves|" + canvas.moves);
    System.out.println("shapesCleared|" + canvas.cleared);
    System.out.println("shapesRecognized|" + canvas.recognized);
    System.out.println("rows|" + elements(rows));
    System.out.println("taken|" + elements(taken));
    System.out.println("strokes|" + strokes);
    System.out.println("piece|" + moved.getX() + "," + moved.getY());
    System.out.println("pieceMoves|" + pieceMoves);
    System.out.println("boardPresses|" + boardPresses);
    System.out.println("courierEnds|" + courierEnds);
  }

  private static void keepTheEventThread(int millis) {
    try {
      Thread.sleep(millis);
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
    }
  }

  private static List<String> elements(DefaultListModel<String> model) {
    List<String> elements = new ArrayList<>();

    for (int index = 0; index < model.size(); index++) {
      elements.add(model.get(index));
    }

    return elements;
  }

  private static <C extends JComponent> C place(C component, int x, int y, int width, int height) {
    component.setBounds(x, y, width, height);

    return component;
  }

  // ---- what follows a drag by itself

  /**
   * A canvas that moves a painted box with listeners of its own, and that has a drag gesture
   * recognizer whose listener starts nothing for a plain drag: the agent takes it for one that drag
   * and drop stands ready for. A press beside the box clears what the canvas has selected.
   */
  private static final class Shapes extends JComponent {

    private static final long serialVersionUID = 1L;

    final Rectangle box = new Rectangle(20, 20, 30, 30);

    int moves;
    int cleared;
    int recognized;

    /** Where in the box it was grabbed, while it is. */
    private transient @Nullable Point grabbedAt;

    Shapes() {
      setName("shapes");
      setOpaque(true);

      MouseAdapter follows =
          new MouseAdapter() {
            @Override
            public void mousePressed(MouseEvent event) {
              if (box.contains(event.getPoint())) {
                grabbedAt = new Point(event.getX() - box.x, event.getY() - box.y);
              } else {
                grabbedAt = null;
                cleared++;
              }
            }

            @Override
            public void mouseDragged(MouseEvent event) {
              Point grabbed = grabbedAt;

              if (grabbed != null) {
                box.setLocation(event.getX() - grabbed.x, event.getY() - grabbed.y);

                repaint();
              }
            }

            @Override
            public void mouseReleased(MouseEvent event) {
              if (grabbedAt != null) {
                moves++;
                grabbedAt = null;
              }
            }
          };

      addMouseListener(follows);
      addMouseMotionListener(follows);

      DragSource.getDefaultDragSource()
          .createDefaultDragGestureRecognizer(
              this, DnDConstants.ACTION_COPY, gesture -> recognized++);
    }

    @Override
    protected void paintComponent(Graphics g) {
      g.setColor(Color.WHITE);
      g.fillRect(0, 0, getWidth(), getHeight());

      g.setColor(Color.BLUE);
      g.fillRect(box.x, box.y, box.width, box.height);
    }
  }

  /**
   * A list whose own listener moves the row that was pressed to another list, where the drag is let
   * go over that one. It has a transfer handler for its clipboard, and the other list takes drops.
   * Addressed by a point, the row after the one that was moved is at that point next.
   */
  private static JList<String> rowsThatAreMovedAcross(JList<String> onto) {
    for (String row : List.of("R1", "R2", "R3", "R4")) {
      rows.addElement(row);
    }

    JList<String> list = new JList<>(rows);
    list.setName("rows");
    list.setTransferHandler(new HandsOver("row"));

    list.addMouseListener(
        new MouseAdapter() {
          private int pressed = -1;

          @Override
          public void mousePressed(MouseEvent event) {
            pressed = list.locationToIndex(event.getPoint());
          }

          @Override
          public void mouseReleased(MouseEvent event) {
            Point there = SwingUtilities.convertPoint(list, event.getPoint(), onto);

            if (pressed >= 0 && pressed < rows.size() && onto.contains(there)) {
              taken.addElement(rows.remove(pressed));
            }

            pressed = -1;
          }
        });

    return list;
  }

  /**
   * A canvas that draws a stroke for every drag, a while after the drag is let go. It has a
   * transfer handler for its clipboard. An application that is looked at right after the first
   * gesture shows nothing of it yet.
   */
  private static JComponent sketch() {
    JPanel sketch = new JPanel();
    sketch.setName("sketch");
    sketch.setBackground(Color.LIGHT_GRAY);
    sketch.setTransferHandler(new HandsOver("sketch"));

    sketch.addMouseListener(
        new MouseAdapter() {
          @Override
          public void mouseReleased(MouseEvent event) {
            Timer later = new Timer(STROKE_APPEARS_AFTER_MS, drawn -> strokes++);

            later.setRepeats(false);
            later.start();
          }
        });

    return sketch;
  }

  /**
   * A board that takes drops, with a piece on it that follows a drag with listeners of its own and
   * has a transfer handler for its clipboard. A point of the board where the piece lies is a press
   * on the piece, and on the bare board once the piece has been moved away.
   */
  private static JPanel board() {
    JPanel board = new JPanel(null);
    board.setName("board");
    board.setBackground(new Color(0xE8E0C8));

    new DropTarget(
        board,
        new DropTargetAdapter() {
          @Override
          public void drop(DropTargetDropEvent event) {
            event.rejectDrop();
          }
        });

    board.addMouseListener(
        new MouseAdapter() {
          @Override
          public void mousePressed(MouseEvent event) {
            boardPresses++;
          }
        });

    JLabel onIt = new JLabel("piece");
    onIt.setName("piece");
    onIt.setOpaque(true);
    onIt.setBackground(Color.ORANGE);
    onIt.setBounds(20, 20, 60, 30);
    onIt.setTransferHandler(new HandsOver("piece"));

    MouseAdapter follows =
        new MouseAdapter() {
          private @Nullable Point grabbedAt;

          @Override
          public void mousePressed(MouseEvent event) {
            grabbedAt = event.getPoint();
          }

          @Override
          public void mouseDragged(MouseEvent event) {
            Point grabbed = grabbedAt;

            if (grabbed != null) {
              onIt.setLocation(
                  onIt.getX() + event.getX() - grabbed.x, onIt.getY() + event.getY() - grabbed.y);
            }
          }

          @Override
          public void mouseReleased(MouseEvent event) {
            if (grabbedAt != null) {
              pieceMoves++;
              grabbedAt = null;
            }
          }
        };

    onIt.addMouseListener(follows);
    onIt.addMouseMotionListener(follows);

    board.add(onIt);
    piece = onIt;

    return board;
  }

  // ---- what drag and drop carries, and the agent can't hear or has to wait for

  /**
   * A label whose own listener starts drag and drop through a drag source of its own making, with a
   * recognizer that is on no component: nothing about the label says which drag source to listen
   * to. Armed by a question, the application sends the label a release when the drag has ended, as
   * applications do because Swing sends none after a drag and drop.
   */
  private static JLabel courier() {
    JLabel courier = new JLabel("courier");
    courier.setName("courier");
    courier.setOpaque(true);
    courier.setBackground(Color.PINK);
    courier.setTransferHandler(new HandsOver("courier"));

    DragSource ofItsOwn = new DragSource();

    ofItsOwn.addDragSourceListener(
        new DragSourceAdapter() {
          @Override
          public void dragDropEnd(DragSourceDropEvent ended) {
            courierEnds++;

            if (courierHearsItsEnd) {
              courier.dispatchEvent(
                  new MouseEvent(
                      courier,
                      MouseEvent.MOUSE_RELEASED,
                      System.currentTimeMillis(),
                      0,
                      1,
                      1,
                      1,
                      false,
                      MouseEvent.BUTTON1));
            }
          }
        });

    // A recognizer that listens to no component: the label's own listener tells it of a gesture.
    final class Told extends DragGestureRecognizer {

      private static final long serialVersionUID = 1L;

      Told() {
        super(ofItsOwn, null, DnDConstants.ACTION_COPY, null);
      }

      void of(MouseEvent pressed, MouseEvent dragged) {
        setComponent(courier);
        resetRecognizer();
        appendEvent(pressed);
        appendEvent(dragged);

        fireDragGestureRecognized(DnDConstants.ACTION_COPY, pressed.getPoint());
      }

      @Override
      protected void registerListeners() {}

      @Override
      protected void unregisterListeners() {}
    }

    Told told = new Told();

    try {
      told.addDragGestureListener(
          gesture -> gesture.startDrag(null, new StringSelection("courier")));
    } catch (TooManyListenersException e) {
      throw new IllegalStateException(e);
    }

    MouseAdapter starts =
        new MouseAdapter() {
          private @Nullable MouseEvent pressed;

          @Override
          public void mousePressed(MouseEvent event) {
            pressed = event;
          }

          @Override
          public void mouseDragged(MouseEvent event) {
            MouseEvent from = pressed;

            if (from != null && Math.abs(event.getX() - from.getX()) > 5) {
              pressed = null;

              told.of(from, event);
            }
          }
        };

    courier.addMouseListener(starts);
    courier.addMouseMotionListener(starts);

    return courier;
  }

  /**
   * A list of Swing's that is set to drag. Armed by a question, its handler takes its time to say
   * what it hands over, on the event thread, as one does that reads what it carries from somewhere;
   * or has nothing to hand over for a drag, and Swing then starts no drag and drop and tells
   * nobody.
   */
  private static JList<String> crate() {
    JList<String> crate = new JList<>(new String[] {"Crate"});
    crate.setName("crate");
    crate.setDragEnabled(true);

    crate.setTransferHandler(
        new HandsOver("Crate") {
          private static final long serialVersionUID = 1L;

          @Override
          protected @Nullable Transferable createTransferable(JComponent component) {
            keepTheEventThread(crateTakesMs);

            if (crateLoses > 0) {
              crateLoses--;

              return null;
            }

            return super.createTransferable(component);
          }
        });

    return crate;
  }

  /** A transfer handler that hands a text over, to the clipboard or to a drag. */
  private static class HandsOver extends TransferHandler {

    private static final long serialVersionUID = 1L;

    private final String text;

    HandsOver(String text) {
      this.text = text;
    }

    @Override
    public int getSourceActions(JComponent component) {
      return COPY;
    }

    @Override
    protected @Nullable Transferable createTransferable(JComponent component) {
      return new StringSelection(text);
    }
  }

  /** A transfer handler that takes a text that is dropped, and hands nothing over. */
  private static final class TakesText extends TransferHandler {

    private static final long serialVersionUID = 1L;

    @Override
    public boolean canImport(TransferSupport support) {
      return support.isDataFlavorSupported(DataFlavor.stringFlavor);
    }

    @Override
    public boolean importData(TransferSupport support) {
      try {
        taken.addElement(
            (String) support.getTransferable().getTransferData(DataFlavor.stringFlavor));

        return true;
      } catch (UnsupportedFlavorException | IOException e) {
        return false;
      }
    }
  }
}
