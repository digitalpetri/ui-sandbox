package com.digitalpetri.swingagent.integration;

import java.awt.Color;
import java.awt.Dimension;
import java.awt.EventQueue;
import java.awt.FlowLayout;
import java.awt.Graphics;
import java.awt.GraphicsConfiguration;
import java.awt.GraphicsEnvironment;
import java.awt.Point;
import java.awt.Rectangle;
import java.awt.Window;
import java.awt.datatransfer.DataFlavor;
import java.awt.datatransfer.StringSelection;
import java.awt.datatransfer.UnsupportedFlavorException;
import java.awt.dnd.DnDConstants;
import java.awt.dnd.DragSource;
import java.awt.dnd.DropTarget;
import java.awt.dnd.DropTargetAdapter;
import java.awt.dnd.DropTargetDragEvent;
import java.awt.dnd.DropTargetDropEvent;
import java.awt.dnd.DropTargetEvent;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.awt.image.BufferedImage;
import java.awt.image.DataBufferInt;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.SplittableRandom;
import java.util.TimeZone;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.logging.LogManager;
import java.util.logging.Logger;
import javax.swing.DefaultListModel;
import javax.swing.DropMode;
import javax.swing.JButton;
import javax.swing.JComponent;
import javax.swing.JDialog;
import javax.swing.JFrame;
import javax.swing.JLabel;
import javax.swing.JList;
import javax.swing.JPanel;
import javax.swing.JPasswordField;
import javax.swing.JScrollPane;
import javax.swing.JTable;
import javax.swing.TransferHandler;
import org.jspecify.annotations.Nullable;

/**
 * An application that reports on itself, for tests of what the agent does to the JVM it is a guest
 * in.
 *
 * <p>It starts the way an application does: for a while it touches nothing of AWT, then it sets
 * what applications set in {@code main}, the time zone and where its logging is configured, and
 * only then starts its UI. After that it answers questions on standard input, one a line, until the
 * input ends. Then its {@code main} returns.
 *
 * <ul>
 *   <li>{@code event-thread}: whether the event thread carries the agent's class loader, and
 *       whether it can load a class of the application's by name.
 *   <li>{@code threads}: every live thread, whether it is a daemon, and whether it carries the
 *       agent's class loader.
 *   <li>{@code settings}: the time zone, the root logger's level, and any logger that is there
 *       because of the agent.
 *   <li>{@code dispose}: disposes every window.
 *   <li>{@code make-settings}: for a probe started with {@code --settings-on-request}. Says what
 *       has been settled for the JVM behind the application's back so far, then makes the
 *       application's settings, the time zone and the logging configuration, and says what came of
 *       them.
 * </ul>
 */
public final class Probe {

  /**
   * A class only the agent's own class loader can find. A thread whose loader finds it carries that
   * loader.
   */
  private static final String ONLY_THE_AGENT_HAS = "com.digitalpetri.swingagent.server.AgentServer";

  /**
   * The loggers that are there because of the agent. It has none of its own. The JDK's HTTP server,
   * which the agent's server is built on, asks the JDK for one by this name.
   */
  private static final List<String> SERVER_LOGGERS =
      List.of("com.sun.net.httpserver", "sun.net.httpserver", "jdk.httpserver", "com.digitalpetri");

  /** The system properties as they were when {@code main} began. */
  private static Map<String, String> propertiesAtStart = Map.of();

  private static String lateTimeZone = "";
  private static String lateLoggingConfig = "";

  private Probe() {}

  /**
   * What is known of who initialized logging. Kept apart from {@link RecordingLogManager}: touching
   * a class that extends the log manager initializes logging, which is the very thing being watched
   * for.
   */
  static final class Traps {

    /**
     * The thread that created the log manager, and the stack it did it from; null while nobody has.
     */
    static volatile @Nullable String loggingInitializedBy;

    private Traps() {}
  }

  /**
   * A log manager that records who created it. An application names it with {@code
   * -Djava.util.logging.manager}, and the JVM creates it the first time anything initializes
   * logging.
   */
  public static final class RecordingLogManager extends LogManager {

    /** Called by the JVM, once, by whoever initializes logging first. */
    public RecordingLogManager() {
      StringBuilder by = new StringBuilder(Thread.currentThread().getName());

      for (StackTraceElement frame : new Throwable().getStackTrace()) {
        by.append(" < ").append(frame.getClassName()).append('.').append(frame.getMethodName());
      }

      Traps.loggingInitializedBy = by.toString();
    }
  }

  /**
   * Given {@code --awt-when-told}, it says {@code waiting} and touches nothing of AWT until a line
   * comes on standard input: an application that is up and has no UI yet for as long as a test
   * needs, however slow the machine.
   *
   * @param args {@code --awt-when-told}, {@code --timezone <id>}, {@code --logging-config <file>},
   *     {@code --settings-on-request}, {@code --window}, {@code --noise <side>}, {@code --log
   *     <rows>}, {@code --mark}, {@code --gestures}, {@code --key}, {@code --canvas} and {@code
   *     --bench}, each optional.
   * @throws Exception if the UI can't be started or standard input can't be read.
   */
  public static void main(String[] args) throws Exception {
    propertiesAtStart = properties();

    List<String> options = List.of(args);

    BufferedReader questions =
        new BufferedReader(new InputStreamReader(System.in, StandardCharsets.UTF_8));

    if (options.contains("--awt-when-told")) {
      System.out.println("waiting");
      questions.readLine();
    }

    // What an application's main sets before it shows anything. Each is read once, by whoever asks
    // first.
    String timeZone = option(options, "--timezone", "");
    String loggingConfig = option(options, "--logging-config", "");

    if (options.contains("--settings-on-request")) {
      // An application that makes its settings behind a splash screen: after its first window, when
      // asked.
      lateTimeZone = timeZone;
      lateLoggingConfig = loggingConfig;
    } else {
      if (!timeZone.isEmpty()) {
        System.setProperty("user.timezone", timeZone);
      }

      if (!loggingConfig.isEmpty()) {
        System.setProperty("java.util.logging.config.file", loggingConfig);
      }
    }

    if (options.contains("--plugin")) {
      // As an application's own code does it, and before the agent has started: the agent waits for
      // the
      // event thread, which does not exist yet.
      ProbePlugin.register("early");
    }

    boolean window = options.contains("--window");
    int noise = Integer.parseInt(option(options, "--noise", "0"));
    int log = Integer.parseInt(option(options, "--log", "0"));

    EventQueue.invokeAndWait(() -> {
      if (window) {
        show(
            noise,
            log,
            options.contains("--mark"),
            options.contains("--gestures"),
            options.contains("--key"));

        if (options.contains("--canvas")) {
          showACanvas();
        }

        if (options.contains("--bench")) {
          ProbeBench.show();
        }
      }
    });

    // Without a displayable window, AWT's event thread terminates itself after about a second of
    // idleness. When --keep-event-thread is given, keep it alive while the probe accepts questions
    // and let it shut down normally once stdin closes.
    AtomicBoolean keepingEventThread = new AtomicBoolean(options.contains("--keep-event-thread"));
    Thread keeper = null;

    if (keepingEventThread.get()) {
      keeper =
          new Thread(
              () -> {
                while (keepingEventThread.get()) {
                  EventQueue.invokeLater(() -> {});

                  try {
                    Thread.sleep(100);
                  } catch (InterruptedException e) {
                    return;
                  }
                }
              },
              "probe-event-thread-keeper");
      keeper.setDaemon(true);
      keeper.start();
    }

    System.out.println("ready");

    try {
      for (String question = questions.readLine();
          question != null;
          question = questions.readLine()) {
        answer(question.trim());
      }
    } finally {
      keepingEventThread.set(false);
      if (keeper != null) {
        keeper.interrupt();
        keeper.join(5_000);
      }
    }

    System.out.println("finished");
  }

  /**
   * A canvas of random pixels, which is the worst picture there is: none of it compresses. The
   * pixels are made as they are painted, a tile at a time, so the application itself holds next to
   * nothing and whatever memory a screenshot of the canvas takes is the agent's doing.
   */
  private static final class Noise extends JComponent {

    private static final long serialVersionUID = 1L;

    private static final int TILE = 256;

    private final transient BufferedImage tile =
        new BufferedImage(TILE, TILE, BufferedImage.TYPE_INT_RGB);
    private final transient SplittableRandom random = new SplittableRandom(1);

    Noise(int side) {
      setName("noise");
      setPreferredSize(new Dimension(side, side));
    }

    @Override
    protected void paintComponent(Graphics g) {
      Rectangle clip = g.getClipBounds().intersection(new Rectangle(getSize()));
      int[] pixels = ((DataBufferInt) tile.getRaster().getDataBuffer()).getData();

      for (int y = clip.y - clip.y % TILE; y < clip.y + clip.height; y += TILE) {
        for (int x = clip.x - clip.x % TILE; x < clip.x + clip.width; x += TILE) {
          for (int i = 0; i < pixels.length; i++) {
            pixels[i] = random.nextInt();
          }

          g.drawImage(tile, x, y, null);
        }
      }
    }
  }

  /** How long each row of the log is: fifty thousand characters. */
  private static final int LOG_LINE_LENGTH = 50_000;

  /**
   * A table of long lines, as a log viewer has: one column, each cell a text of fifty thousand
   * characters. The application holds them all, as one would, which here is 50 MB of a small heap.
   */
  private static JTable log(int rows) {
    String[][] lines = new String[rows][1];

    for (int row = 0; row < rows; row++) {
      String start = "line " + row + " ";

      lines[row][0] = start + "x".repeat(LOG_LINE_LENGTH - start.length());
    }

    JTable table = new JTable(lines, new String[] {"Line"});
    table.setName("log");

    return table;
  }

  /**
   * A rectangle of one colour inside a frame of another, one pixel wide. Where it is in a picture
   * of the display is known to the pixel, and it paints the same every time, which noise does not.
   */
  static final class Mark extends JComponent {

    private static final long serialVersionUID = 1L;

    static final int FRAME = 0x1E903C;
    static final int FILL = 0xC8285A;

    Mark() {
      setName("mark");
      setPreferredSize(new Dimension(40, 24));
    }

    @Override
    protected void paintComponent(Graphics g) {
      g.setColor(new Color(FILL));
      g.fillRect(0, 0, getWidth(), getHeight());

      g.setColor(new Color(FRAME));
      g.drawRect(0, 0, getWidth() - 1, getHeight() - 1);
    }
  }

  /**
   * What a drag is made on, and a dialog to close. A label named {@code dropped} says what was last
   * dropped where, as the component that took the drop saw it, and one named {@code followed} what
   * the canvas that follows the mouse by itself was last sent.
   */
  private static void addGestures(JFrame frame) {
    JLabel dropped = new JLabel("nothing dropped");
    dropped.setName("dropped");

    JLabel followed = new JLabel("nothing followed");
    followed.setName("followed");

    // A list that starts drag and drop when one of its items is dragged.
    JList<String> from = new JList<>(new String[] {"Pump", "Valve", "Tank"});
    from.setName("from");
    from.setDragEnabled(true);

    // A list that takes a drop on one of its items, and says which.
    DefaultListModel<String> slots = new DefaultListModel<>();
    slots.addAll(List.of("Slot A", "Slot B", "Slot C"));

    JList<String> onto = new JList<>(slots);
    onto.setName("onto");
    onto.setDropMode(DropMode.ON);
    onto.setTransferHandler(
        new TransferHandler() {

          private static final long serialVersionUID = 1L;

          @Override
          public boolean canImport(TransferSupport support) {
            return support.isDataFlavorSupported(DataFlavor.stringFlavor);
          }

          @Override
          public boolean importData(TransferSupport support) {
            try {
              int index = ((JList.DropLocation) support.getDropLocation()).getIndex();
              Object what = support.getTransferable().getTransferData(DataFlavor.stringFlavor);

              dropped.setText(what + " on " + slots.get(index) + " at index " + index);

              return true;
            } catch (UnsupportedFlavorException | IOException | RuntimeException e) {
              dropped.setText("a drop failed: " + e);

              return false;
            }
          }
        });

    // A component nobody can see into, which takes a drop anywhere and says at which of its points.
    JPanel page = new JPanel();
    page.setName("page");
    page.setPreferredSize(new Dimension(120, 60));
    page.setBackground(new Color(0xE8E8F0));
    page.setTransferHandler(
        new TransferHandler() {

          private static final long serialVersionUID = 1L;

          @Override
          public boolean canImport(TransferSupport support) {
            return support.isDataFlavorSupported(DataFlavor.stringFlavor);
          }

          @Override
          public boolean importData(TransferSupport support) {
            try {
              Point at = support.getDropLocation().getDropPoint();
              Object what = support.getTransferable().getTransferData(DataFlavor.stringFlavor);

              dropped.setText(what + " on the page at " + at.x + "," + at.y);

              return true;
            } catch (UnsupportedFlavorException | IOException | RuntimeException e) {
              dropped.setText("a drop failed: " + e);

              return false;
            }
          }
        });

    // A component that follows a drag with mouse listeners of its own, as a canvas or a slider
    // does.
    JPanel canvas = new JPanel();
    canvas.setName("canvas");
    canvas.setPreferredSize(new Dimension(120, 60));
    canvas.setBackground(new Color(0xF0E8E8));

    MouseAdapter follower =
        new MouseAdapter() {

          private String pressedAt = "";

          @Override
          public void mousePressed(MouseEvent e) {
            pressedAt = e.getX() + "," + e.getY();
          }

          @Override
          public void mouseReleased(MouseEvent e) {
            followed.setText("pressed " + pressedAt + " released " + e.getX() + "," + e.getY());
          }
        };

    canvas.addMouseListener(follower);

    // A dialog with no button of its own.
    JButton notice = new JButton("Notice");
    notice.addActionListener(event -> {
      JDialog dialog = new JDialog(frame, "Notice", false);
      dialog.setName("notice");
      dialog.add(new JLabel("Nothing to press here"));
      dialog.setDefaultCloseOperation(JDialog.DISPOSE_ON_CLOSE);
      dialog.setSize(200, 80);
      dialog.setLocation(700, 120);
      dialog.setVisible(true);
    });

    frame.add(from);
    frame.add(onto);
    frame.add(page);
    frame.add(canvas);
    frame.add(notice);
    frame.add(dropped);
    frame.add(followed);
  }

  /**
   * @param noise the side of a square canvas of random pixels to show in a scroll pane; 0 for none.
   * @param log how many rows a table of long lines has, shown in a scroll pane; 0 for no such
   *     table.
   * @param mark whether to show a mark whose pixels are known.
   * @param gestures whether to show what a hover, a drag and a close are made on.
   * @param key whether to show a key as an on-screen keyboard has them: a button that types when
   *     the mouse is pressed on it, and listens for no action.
   */
  private static void show(int noise, int log, boolean mark, boolean gestures, boolean key) {
    JButton count = new JButton("Count");
    JLabel counted = new JLabel("0");

    count.addActionListener(
        event -> counted.setText(String.valueOf(Integer.parseInt(counted.getText()) + 1)));
    counted.setName("counted");

    JFrame frame = new JFrame("Probe");
    frame.setLayout(new FlowLayout());
    frame.add(count);
    frame.add(counted);

    int width = 240;
    int height = 90;

    if (noise > 0) {
      JScrollPane scrolled = new JScrollPane(new Noise(noise));
      scrolled.setPreferredSize(new Dimension(220, 120));

      frame.add(scrolled);
      width = Math.max(width, 260);
      height = Math.max(height, 240);
    }

    if (mark) {
      frame.add(new Mark());
      width = Math.max(width, 260);
      height = Math.max(height, 140);
    }

    if (gestures) {
      count.setToolTipText("Counts by one");

      addGestures(frame);
      width = Math.max(width, 520);
      height = Math.max(height, 440);
    }

    if (key) {
      JButton q = new JButton("Q");
      JLabel typed = new JLabel("typed:");

      q.setName("key");
      typed.setName("typed");

      q.addMouseListener(
          new MouseAdapter() {
            @Override
            public void mousePressed(MouseEvent e) {
              typed.setText(typed.getText() + "Q");
            }
          });

      frame.add(q);
      frame.add(typed);
      width = Math.max(width, 320);
      height = Math.max(height, 140);
    }

    if (log > 0) {
      JScrollPane scrolled = new JScrollPane(log(log));
      scrolled.setPreferredSize(new Dimension(220, 80));

      frame.add(scrolled);
      width = Math.max(width, 260);
      height = gestures ? Math.max(height, 540) : Math.max(height, 340);
    }

    frame.setSize(width, height);
    frame.setLocation(120, 120);
    frame.setDefaultCloseOperation(JFrame.DISPOSE_ON_CLOSE);
    frame.setVisible(true);
  }

  /**
   * A second window with what a drop at a point and a picture of a region are tried on: a component
   * that paints what it shows, with one component of Swing's inside it; a component the operating
   * system draws; and a field that masks what it holds.
   */
  private static volatile int canvasShade;

  private static volatile JFrame cover;

  private static volatile boolean canvasAnimates;
  private static volatile boolean recolorsUnderADrag;
  private static volatile boolean showsADragOverIt;

  private static final AtomicInteger canvasDrops = new AtomicInteger();
  private static final List<String> starterHeard = new CopyOnWriteArrayList<>();

  /** For how many of its next gestures the starter's listener starts nothing. */
  private static final AtomicInteger starterDeclines = new AtomicInteger();

  /** Whether a press on the chips is followed by work that keeps the event thread. */
  private static volatile boolean busyUnderADrag;

  /** How long that work keeps it: longer than a drag is on its way. */
  private static final int BUSY_UNDER_A_DRAG_MS = 900;

  private static void showACanvas() {
    JComponent canvas =
        new JComponent() {
          private static final long serialVersionUID = 1L;

          @Override
          protected void paintComponent(Graphics g) {
            for (int y = 0; y < getHeight(); y += 4) {
              for (int x = 0; x < getWidth(); x += 4) {
                g.setColor(new Color((x + canvasShade) % 256, y % 256, (x * 7 + y * 13) % 256));
                g.fillRect(x, y, 4, 4);
              }
            }

            // A canvas that never holds still: each time it has painted, it asks to be painted
            // again.
            if (canvasAnimates) {
              repaint();
            }
          }
        };

    canvas.setName("canvas");
    canvas.setLayout(null);
    canvas.setPreferredSize(new Dimension(200, 120));

    JLabel pin = new JLabel("pin");
    pin.setName("pin");
    pin.setOpaque(true);
    pin.setBounds(100, 10, 40, 20);

    canvas.add(pin);

    JButton grip = new JButton("Grip");
    grip.setName("grip");

    // Armed by a question: the canvas repaints as something else once a drag from the grip is under
    // way.
    grip.addMouseMotionListener(
        new MouseAdapter() {
          @Override
          public void mouseDragged(MouseEvent e) {
            if (recolorsUnderADrag) {
              canvasShade = 97;
              canvas.repaint();
            }
          }
        });

    // Something that drag and drop carries, and a canvas that takes it. Armed by a question, the
    // canvas
    // shows a drag over it, as a drop target does that says where the drop would go.
    JList<String> chips = new JList<>(new String[] {"Chip"});
    chips.setName("chips");
    chips.setDragEnabled(true);

    // Armed by a question: the press sets work going that keeps the event thread while the drag is
    // on its way, as a listener does that does its work in place.
    chips.addMouseListener(
        new MouseAdapter() {
          @Override
          public void mousePressed(MouseEvent e) {
            if (busyUnderADrag) {
              EventQueue.invokeLater(() -> {
                try {
                  Thread.sleep(BUSY_UNDER_A_DRAG_MS);
                } catch (InterruptedException interrupted) {
                  Thread.currentThread().interrupt();
                }
              });
            }
          }
        });

    new DropTarget(
        canvas,
        new DropTargetAdapter() {
          @Override
          public void dragEnter(DropTargetDragEvent event) {
            shade(showsADragOverIt ? 97 : canvasShade);
          }

          @Override
          public void dragExit(DropTargetEvent event) {
            shade(showsADragOverIt ? 0 : canvasShade);
          }

          @Override
          public void drop(DropTargetDropEvent event) {
            event.acceptDrop(DnDConstants.ACTION_COPY);
            canvasDrops.incrementAndGet();
            shade(showsADragOverIt ? 0 : canvasShade);
            event.dropComplete(true);
          }

          private void shade(int next) {
            canvasShade = next;
            canvas.repaint();
          }
        });

    // A source of its own making: a recognizer that answers a drag gesture by starting drag and
    // drop.
    JPanel starter = new JPanel();
    starter.setName("starter");
    starter.setPreferredSize(new Dimension(40, 30));

    DragSource.getDefaultDragSource()
        .createDefaultDragGestureRecognizer(
            starter,
            DnDConstants.ACTION_COPY,
            event -> {
              starterHeard.add("recognized");

              // Armed by a question: a listener that was sent a gesture and starts nothing for it,
              // and tells nobody.
              if (starterDeclines.getAndUpdate(left -> Math.max(0, left - 1)) > 0) {
                starterHeard.add("declined");

                return;
              }

              try {
                event.startDrag(null, new StringSelection("part"));
                starterHeard.add("started");
              } catch (RuntimeException e) {
                starterHeard.add("threw " + e);

                throw e;
              }
            });

    // A source that begins drag and drop on the press itself, as the simplest of an application's
    // own listeners does: the system has the drag before the pointer has moved.
    JLabel presser = new JLabel("Presser");
    presser.setName("presser");
    presser.setTransferHandler(
        new TransferHandler() {
          private static final long serialVersionUID = 1L;

          @Override
          public int getSourceActions(JComponent component) {
            return COPY;
          }

          @Override
          protected java.awt.datatransfer.Transferable createTransferable(JComponent component) {
            return new StringSelection("part");
          }
        });
    presser.addMouseListener(
        new MouseAdapter() {
          @Override
          public void mousePressed(MouseEvent e) {
            presser.getTransferHandler().exportAsDrag(presser, e, TransferHandler.COPY);
          }
        });

    java.awt.Canvas drawnElsewhere = new java.awt.Canvas();
    drawnElsewhere.setName("native");
    drawnElsewhere.setPreferredSize(new Dimension(60, 40));

    JPasswordField password = new JPasswordField("hunter2", 8);
    password.setName("password");

    JFrame editor = new JFrame("Editor");
    editor.setLayout(new FlowLayout());
    editor.add(grip);
    editor.add(chips);
    editor.add(starter);
    editor.add(canvas);
    editor.add(drawnElsewhere);
    editor.add(password);

    // Last, so that nothing that was there before is moved by it.
    editor.add(presser);
    editor.setBounds(420, 120, 520, 260);
    editor.setDefaultCloseOperation(JFrame.DISPOSE_ON_CLOSE);
    editor.setVisible(true);
  }

  private static void answer(String question) throws Exception {
    switch (question) {
      case "recolor-under-drag" -> recolorsUnderADrag = true;
      case "feedback" -> showsADragOverIt = true;
      case "animate" ->
          EventQueue.invokeAndWait(() -> {
            canvasAnimates = true;

            for (java.awt.Window window : java.awt.Window.getWindows()) {
              window.repaint();
            }
          });
      case "busy-under-drag" -> busyUnderADrag = true;
      case "starter-declines-once" -> starterDeclines.set(1);
      case "starter-declines-twice" -> starterDeclines.set(2);
      case "drops" -> System.out.println("drops|" + canvasDrops.get());
      case "starter" -> System.out.println("starter|" + starterHeard);
      case "recolor" ->
          // The canvas shows something else from now on, as one does that repaints.
          EventQueue.invokeAndWait(() -> {
            canvasShade = 97;

            for (java.awt.Window window : java.awt.Window.getWindows()) {
              window.repaint();
            }
          });
      case "iconify-cover" ->
          // Still showing, as an iconified frame says it is, and showing nothing.
          EventQueue.invokeAndWait(() -> cover.setExtendedState(JFrame.ICONIFIED));
      case "cover" ->
          // Another window of this JVM, where the editor is: over it or under it, which AWT does
          // not say.
          EventQueue.invokeAndWait(() -> {
            cover = new JFrame("Cover");
            cover.add(new JLabel("In the way"));
            cover.setBounds(420, 120, 420, 240);
            cover.setDefaultCloseOperation(JFrame.DISPOSE_ON_CLOSE);
            cover.setVisible(true);
          });
      case "register-plugin" -> ProbePlugin.register("late");
      case "event-thread" ->
          EventQueue.invokeAndWait(() -> {
            ClassLoader loader = Thread.currentThread().getContextClassLoader();

            System.out.println(
                "event-thread|"
                    + (carriesAgentLoader(Thread.currentThread()) ? "agent" : "application")
                    + "|"
                    + (finds(loader, Probe.class.getName())
                        ? "finds-application-classes"
                        : "cannot-find-application-classes"));
          });
      case "display" -> {
        // What AWT takes the display to be: its place and size in AWT's units, and how many of the
        // display's pixels one of those units is.
        GraphicsConfiguration display =
            GraphicsEnvironment.getLocalGraphicsEnvironment()
                .getDefaultScreenDevice()
                .getDefaultConfiguration();

        Rectangle bounds = display.getBounds();

        System.out.println(
            "display|"
                + bounds.x
                + "|"
                + bounds.y
                + "|"
                + bounds.width
                + "|"
                + bounds.height
                + "|"
                + display.getDefaultTransform().getScaleX());
      }
      case "threads" -> {
        for (Thread thread : new ArrayList<>(Thread.getAllStackTraces().keySet())) {
          System.out.println(
              "thread|"
                  + thread.getName()
                  + "|"
                  + (thread.isDaemon() ? "daemon" : "user")
                  + "|"
                  + (carriesAgentLoader(thread) ? "agent" : "application"));
        }
      }
      case "settings" -> {
        TreeSet<String> libraryLoggers = new TreeSet<>();

        for (String name : Collections.list(LogManager.getLogManager().getLoggerNames())) {
          if (SERVER_LOGGERS.stream().anyMatch(name::startsWith)) {
            libraryLoggers.add(name);
          }
        }

        System.out.println(
            "settings|"
                + TimeZone.getDefault().getID()
                + "|"
                + Logger.getLogger("").getLevel()
                + "|"
                + libraryLoggers);
      }
      case "make-settings" -> {
        // Whoever reads the JVM's record of the classes it loaded finds this one there, and knows
        // that
        // every class before it was in use before the application made its settings.
        SettingsBegin.mark();

        // What was settled before the application got to it. Asked in this order: the question
        // about MBean
        // servers loads classes of its own, so it comes after the answer about logging has been
        // taken.
        String logging = Traps.loggingInitializedBy;
        String timeZoneProperty = System.getProperty("user.timezone");

        System.out.println("before|logging|" + (logging != null ? logging : "untouched"));
        System.out.println(
            "before|user.timezone|" + (timeZoneProperty != null ? timeZoneProperty : "unset"));
        System.out.println("before|properties-set|" + propertiesSetSinceStart());
        System.out.println(
            "before|mbean-servers|"
                + javax.management.MBeanServerFactory.findMBeanServer(null).size());

        System.setProperty("user.timezone", lateTimeZone);
        System.setProperty("java.util.logging.config.file", lateLoggingConfig);

        System.out.println(
            "after|" + TimeZone.getDefault().getID() + "|" + Logger.getLogger("").getLevel());
      }
      case "dispose" ->
          EventQueue.invokeAndWait(() -> {
            for (Window window : Window.getWindows()) {
              window.dispose();
            }
          });
      default -> {
        if (!ProbeBench.answer(question)) {
          System.out.println("unknown|" + question);
        }
      }
    }

    System.out.println("end|" + question);
  }

  /** Loaded at the moment the application begins to make its settings, and for nothing else. */
  static final class SettingsBegin {

    private SettingsBegin() {}

    static void mark() {}
  }

  private static Map<String, String> properties() {
    Map<String, String> properties = new TreeMap<>();

    for (String name : System.getProperties().stringPropertyNames()) {
      properties.put(name, System.getProperty(name));
    }

    return properties;
  }

  /**
   * The names of the system properties that were set or changed since {@code main} began, by
   * anyone.
   */
  private static List<String> propertiesSetSinceStart() {
    List<String> set = new ArrayList<>();

    properties()
        .forEach((name, value) -> {
          if (!value.equals(propertiesAtStart.get(name))) {
            set.add(name);
          }
        });

    return set;
  }

  private static boolean carriesAgentLoader(Thread thread) {
    return finds(thread.getContextClassLoader(), ONLY_THE_AGENT_HAS);
  }

  private static boolean finds(ClassLoader loader, String className) {
    try {
      Class.forName(className, false, loader);

      return true;
    } catch (ClassNotFoundException | LinkageError e) {
      return false;
    }
  }

  private static String option(List<String> options, String name, String otherwise)
      throws IOException {
    int at = options.indexOf(name);

    return at >= 0 && at + 1 < options.size() ? options.get(at + 1) : otherwise;
  }
}
