package com.digitalpetri.swingagent.ui;

import static com.digitalpetri.swingagent.ui.Failures.assertFails;
import static com.digitalpetri.swingagent.ui.Stage.arguments;
import static com.digitalpetri.swingagent.ui.Stage.map;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.digitalpetri.swingagent.ui.ToolException.Code;
import java.awt.Dimension;
import java.awt.EventQueue;
import java.awt.FlowLayout;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import javax.swing.JButton;
import javax.swing.JComponent;
import javax.swing.JList;
import javax.swing.JScrollPane;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * A drag and a close: what each sends through a component, through synthesized events and through
 * real input, and what an action says of the windows it opened and closed.
 *
 * <p>There is no display here. What needs one, a drag that drag and drop carries, is held where
 * there is one.
 */
class GesturesTest {

  private static final Map<String, Object> HOVERED = map("name", "hovered");
  private static final Map<String, Object> ROWS = map("name", "rows");
  private static final Map<String, Object> CANVAS = map("name", "canvas");
  private static final Map<String, Object> PAD = map("name", "pad");
  private static final Map<String, Object> SOURCE = map("name", "source");

  /** A component that follows the mouse by itself and writes down what it is sent. */
  private static final class Follower extends JComponent {

    private static final long serialVersionUID = 1L;

    private final transient List<String> seen;

    Follower(String name, List<String> seen) {
      this.seen = seen;

      setName(name);
      setPreferredSize(new Dimension(120, 60));

      MouseAdapter writer =
          new MouseAdapter() {
            @Override
            public void mouseEntered(MouseEvent e) {
              write("entered", e);
            }

            @Override
            public void mouseMoved(MouseEvent e) {
              write("moved", e);
            }

            @Override
            public void mousePressed(MouseEvent e) {
              write("pressed", e);
            }

            @Override
            public void mouseDragged(MouseEvent e) {
              write("dragged", e);
            }

            @Override
            public void mouseReleased(MouseEvent e) {
              write("released", e);
            }
          };

      addMouseListener(writer);
      addMouseMotionListener(writer);
    }

    private void write(String what, MouseEvent e) {
      seen.add(what + " " + e.getX() + "," + e.getY());
    }
  }

  /**
   * A list that starts drag and drop when it is dragged. It says so itself: where there is no
   * display a list can't be told to, though one that says so is asked the same way.
   */
  private static final class DragSourceList extends JList<String> {

    private static final long serialVersionUID = 1L;

    DragSourceList() {
      super(new String[] {"Pump", "Valve", "Tank"});
    }

    @Override
    public boolean getDragEnabled() {
      return true;
    }
  }

  private final List<String> onCanvas = new ArrayList<>();
  private final List<String> onPad = new ArrayList<>();
  private final List<String> onButton = new ArrayList<>();

  private Stage stage;
  private SwingDriver driver;

  private JScrollPane scroller;
  private Stage.Window other;

  @BeforeEach
  void openStage() {
    stage = Stage.open();

    stage.window(
        "Sample",
        content -> {
          JButton hovered = new JButton("Open");
          hovered.setName("hovered");
          hovered.setToolTipText("Opens the valve");
          hovered.addMouseListener(
              new MouseAdapter() {
                @Override
                public void mouseEntered(MouseEvent e) {
                  onButton.add("entered");
                }
              });
          hovered.addMouseMotionListener(
              new MouseAdapter() {
                @Override
                public void mouseMoved(MouseEvent e) {
                  onButton.add("moved");
                }
              });

          String[] hundred = new String[100];

          for (int i = 0; i < hundred.length; i++) {
            hundred[i] = "Row " + i;
          }

          JList<String> rows = new JList<>(hundred);
          rows.setName("rows");

          scroller = new JScrollPane(rows);
          scroller.setPreferredSize(new Dimension(160, 100));

          JList<String> source = new DragSourceList();
          source.setName("source");

          JButton reopen = new JButton("Reopen");
          reopen.setName("reopen");
          reopen.addActionListener(event -> other.setVisible(true));

          JButton closeLater = new JButton("Close later");
          closeLater.setName("closeLater");
          closeLater.addActionListener(
              event -> EventQueue.invokeLater(() -> other.setVisible(false)));

          content.setLayout(new FlowLayout());
          content.add(reopen);
          content.add(closeLater);
          content.add(hovered);
          content.add(scroller);
          content.add(new Follower("canvas", onCanvas));
          content.add(new Follower("pad", onPad));
          content.add(source);
        });

    other = stage.window("Other", content -> content.add(new JButton("Inside")));
    stage.get(() -> {
      other.setName("other");
      return null;
    });

    driver = stage.driver();
  }

  @AfterEach
  void closeStage() {
    stage.close();
  }

  // AWT sends a whole drag to the component that was pressed, in its own units: synthesized events
  // must do the same.
  @Test
  void aDragByEventsIsAPressTheWayAndTheReleaseAllSentToWhatWasPressed() throws ToolException {
    Map<String, Object> dragged =
        driver.perform(
            arguments(
                "action",
                "drag",
                "query",
                CANVAS,
                "at",
                List.of(10, 20),
                "to",
                map("query", PAD),
                "method",
                "events"));

    assertEquals("events", dragged.get("method"));

    // It arrived, it pressed where it was told, it went in steps, and it let go over the middle of
    // the pad:
    // all in the canvas's own coordinates, as AWT sends a drag to the component that was pressed.
    assertEquals("entered 10,20", onCanvas.get(0));
    assertEquals("pressed 10,20", onCanvas.get(2));
    assertTrue(onCanvas.get(3).startsWith("dragged "), onCanvas.toString());
    assertTrue(onCanvas.get(onCanvas.size() - 1).startsWith("released "), onCanvas.toString());
    assertEquals(List.of(), onPad, "the pad was sent something");

    // Where it was dropped: the component, the point in that component's own units, and what is
    // under it.
    Map<?, ?> dropped = (Map<?, ?>) dragged.get("dropped");

    assertEquals("pad", ((Map<?, ?>) dropped.get("target")).get("name"));
    assertEquals(List.of(60, 30), dropped.get("at"));
    assertEquals("pad", ((Map<?, ?>) dropped.get("on")).get("name"));
    assertNull(dropped.get("accepted"), "nobody was asked whether the drop was taken");

    // A point in the component it is dropped on, from that component's corner.
    Map<String, Object> atAPoint =
        driver.perform(
            arguments(
                "action",
                "drag",
                "query",
                CANVAS,
                "to",
                map("query", PAD, "at", List.of(5, 7)),
                "method",
                "events"));

    assertEquals(List.of(5, 7), ((Map<?, ?>) atAPoint.get("dropped")).get("at"));
  }

  // Synthesized events can't begin Swing's drag and drop, so such a drag by events is refused, not
  // sent and lost.
  @Test
  void aDragThatDragAndDropCarriesTakesRealInput() throws ToolException {
    // A list that starts drag and drop when it is dragged: synthesized events can't begin that.
    Map<?, ?> refused =
        assertFails(
            Code.UNSUPPORTED,
            () ->
                driver.perform(
                    arguments(
                        "action",
                        "drag",
                        "query",
                        SOURCE,
                        "item",
                        "Valve",
                        "to",
                        map("query", ROWS),
                        "method",
                        "events")));

    assertTrue(String.valueOf(refused.get("message")).contains("real input"), refused.toString());

    // Real input presses on the item and lets go on the item it is dropped on.
    Map<String, Object> real =
        driver.perform(
            arguments(
                "action",
                "drag",
                "query",
                SOURCE,
                "item",
                "Valve",
                "to",
                map("query", ROWS, "index", 2)));

    assertEquals("robot", real.get("method"));
    assertEquals(1, stage.input().sent.size(), stage.input().sent.toString());
    assertTrue(
        stage.input().sent.get(0).matches("drag from \\d+,\\d+ to \\d+,\\d+"),
        stage.input().sent.toString());

    Map<?, ?> dropped = (Map<?, ?>) real.get("dropped");

    assertEquals("rows", ((Map<?, ?>) dropped.get("target")).get("name"));
    assertFalse(((Map<?, ?>) dropped.get("item")).isEmpty(), dropped.toString());

    // What a drag can't be, and what it needs.
    assertFails(
        Code.UNSUPPORTED,
        () ->
            driver.perform(
                arguments(
                    "action",
                    "drag",
                    "query",
                    CANVAS,
                    "to",
                    map("query", PAD),
                    "method",
                    "component")));
    assertFails(
        Code.INVALID_ARGUMENT, () -> driver.perform(arguments("action", "drag", "query", CANVAS)));
    assertFails(
        Code.INVALID_ARGUMENT,
        () ->
            driver.perform(
                arguments(
                    "action",
                    "drag",
                    "query",
                    CANVAS,
                    "to",
                    map("query", PAD, "index", 1, "at", List.of(1, 1)))));
    assertFails(
        Code.INVALID_ARGUMENT,
        () ->
            driver.perform(
                arguments(
                    "action", "drag", "query", CANVAS, "to", map("query", PAD, "text", "x"))));
  }

  // A close goes through the window's own closing event, so the application's handler runs as for a
  // person's click.
  @Test
  void closeSendsAWindowWhatItsCloseButtonSends() throws ToolException {
    assertFalse(stage.get(() -> other.isClosed()));

    Map<String, Object> closed =
        driver.perform(arguments("action", "close", "query", map("name", "other")));

    assertEquals("component", closed.get("method"));

    stage.drain();

    assertTrue(stage.get(() -> other.isClosed()), "the window is still open");

    // It acts on a window, and through the window: no input is aimed at a close button.
    assertFails(
        Code.UNSUPPORTED, () -> driver.perform(arguments("action", "close", "query", HOVERED)));

    for (String method : List.of("events", "robot")) {
      assertFails(
          Code.UNSUPPORTED,
          () ->
              driver.perform(
                  arguments("action", "close", "query", map("name", "other"), "method", method)));
    }
  }

  // A window work queued behind the click shows later: pending says that nothing opened is nothing
  // yet.
  @Test
  void anActionSaysWhichWindowsItOpenedAndClosedAndWhetherMoreMayCome() throws ToolException {
    // Closing a window: it is among what went, and nothing came.
    Map<String, Object> closed =
        driver.perform(arguments("action", "close", "query", map("name", "other")));

    assertEquals(List.of(), closed.get("opened"));
    assertEquals(List.of("other"), names(closed.get("closed")));

    // A button that shows it again at once: the click brought it, in the turn that acted.
    Map<String, Object> opened =
        driver.perform(arguments("action", "click", "query", map("name", "reopen")));

    assertEquals(List.of("other"), names(opened.get("opened")));
    assertEquals(List.of(), opened.get("closed"));
    assertEquals("Other", ((Map<?, ?>) ((List<?>) opened.get("opened")).get(0)).get("text"));

    // An action that opens nothing says so with two empty lists, and that nothing is waiting.
    // Suspend Stage's headless keep-alive thread so its periodic no-op InvocationEvent cannot land
    // on the event queue mid-hover and flip pending to true.
    Map<String, Object> nothing;
    try (var suspended = stage.suspendKeepAlive()) {
      nothing = driver.perform(arguments("action", "hover", "query", CANVAS, "method", "events"));
    }

    assertEquals(List.of(), nothing.get("opened"));
    assertEquals(List.of(), nothing.get("closed"));
    assertEquals(false, nothing.get("pending"));

    // A button that only asks for the window to be closed, a moment later: nothing has gone yet,
    // and the
    // result says that work is still waiting, so "nothing" here is "nothing yet".
    Map<String, Object> later =
        driver.perform(arguments("action", "click", "query", map("name", "closeLater")));

    assertEquals(List.of(), later.get("closed"));
    assertEquals(true, later.get("pending"));

    stage.drain();

    assertTrue(
        stage.get(() -> !other.isVisible()),
        "the window was to be gone once the event thread got to it");
  }

  private static List<Object> names(Object nodes) {
    List<Object> names = new ArrayList<>();

    for (Object node : (List<?>) nodes) {
      names.add(((Map<?, ?>) node).get("name"));
    }

    return names;
  }

  @SuppressWarnings("unchecked")
  private static List<Integer> shows(Map<String, Object> result) {
    return (List<Integer>) ((Map<String, Object>) result.get("view")).get("shows");
  }
}
