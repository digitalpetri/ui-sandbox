package com.digitalpetri.swingagent.ui;

import static com.digitalpetri.swingagent.ui.Failures.assertFails;
import static com.digitalpetri.swingagent.ui.Stage.arguments;
import static com.digitalpetri.swingagent.ui.Stage.map;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.digitalpetri.swingagent.ui.ToolException.Code;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Graphics;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import javax.swing.JButton;
import javax.swing.JComponent;
import javax.swing.JTextField;
import javax.swing.JTree;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * What the tools do in an application whose launcher has not said that the display is the
 * application's own, which is every application that is not in a container: on a developer's
 * desktop the pointer, the keys and everything the screen shows are the developer's.
 */
class APersonsDisplayTest {

  private final AtomicInteger presses = new AtomicInteger();
  private final AtomicInteger clicks = new AtomicInteger();

  private Stage stage;

  /** The tree every JTree is until it is given a model: colors, sports and food, each collapsed. */
  private JTree tree;

  /** As the agent makes it when {@code SWING_AGENT_OWN_DISPLAY} is not yes. */
  private SwingDriver off;

  /** A component that paints itself, for which no call does what a click does. */
  private static final class Canvas extends JComponent {

    private static final long serialVersionUID = 1L;

    Canvas(Runnable pressed) {
      setName("canvas");
      setPreferredSize(new Dimension(120, 60));

      addMouseListener(
          new MouseAdapter() {
            @Override
            public void mousePressed(MouseEvent e) {
              pressed.run();
            }
          });
    }

    @Override
    protected void paintComponent(Graphics g) {
      g.fillRect(0, 0, getWidth(), getHeight());
    }
  }

  @BeforeEach
  void openStage() {
    stage = Stage.open();

    stage.window(
        "Sample",
        content -> {
          JButton button = new JButton("Refresh");
          button.addActionListener(event -> clicks.incrementAndGet());

          JTextField field = Stage.textField("", 12);
          field.setName("field");

          content.setLayout(new FlowLayout());
          content.add(button);
          content.add(field);
          content.add(new Canvas(presses::incrementAndGet));

          tree = new JTree();
          tree.setName("tree");

          content.add(tree);
        });

    off = new SwingDriver(stage, RealInput.WITHHELD);
  }

  @AfterEach
  void closeStage() {
    stage.close();
  }

  // Left to choose, the agent sent real input to a developer's own display; it is refused there and
  // says why.
  @Test
  void whatOnlyRealInputCouldDoIsRefusedAndTheRefusalNamesTheSetting() throws ToolException {
    Map<String, Object> canvas = map("name", "canvas");

    // Left to choose, the agent would click a painted component with the real pointer. It may not.
    Map<?, ?> refused =
        assertFails(
            Code.ROBOT_UNAVAILABLE,
            () -> off.perform(arguments("action", "click", "query", canvas)));

    String message = String.valueOf(refused.get("message"));

    assertTrue(message.startsWith("this display may be a person's own"), message);
    assertTrue(message.contains("SWING_AGENT_OWN_DISPLAY=yes"), message);
    assertTrue(message.contains("With method events"), message);
    assertEquals("SWING_AGENT_OWN_DISPLAY", refused.get("setting"));

    // Asked for by name, it is refused the same way, whatever the target and the action.
    for (Arguments asked :
        List.of(
            arguments("action", "click", "query", canvas, "method", "robot"),
            arguments("action", "click", "query", map("role", "button"), "method", "robot"),
            arguments("action", "double_click", "query", canvas),
            arguments(
                "action", "type", "query", map("name", "field"), "text", "abc", "method", "robot"),
            arguments(
                "action",
                "press_key",
                "query",
                map("name", "field"),
                "key",
                "ENTER",
                "method",
                "robot"))) {

      assertEquals(
          "SWING_AGENT_OWN_DISPLAY",
          assertFails(Code.ROBOT_UNAVAILABLE, () -> off.perform(asked)).get("setting"));
    }

    // Nor was anything looked for on the way to the refusal: a click on a tree node is aimed at by
    // scrolling
    // the node into view, which expands what it is under.
    assertFalse(stage.get(() -> tree.isExpanded(1)), "this test needs colors to start collapsed");

    assertEquals(
        "SWING_AGENT_OWN_DISPLAY",
        assertFails(
                Code.ROBOT_UNAVAILABLE,
                () ->
                    off.perform(
                        arguments(
                            "action",
                            "click",
                            "query",
                            map("name", "tree"),
                            "path",
                            List.of("JTree", "colors", "blue"))))
            .get("setting"));

    assertFalse(
        stage.get(() -> tree.isExpanded(1)), "a click that was refused had expanded a node");

    // Nothing was pressed, nothing was typed, and nothing was sent anywhere.
    assertEquals(0, presses.get());
    assertEquals(0, clicks.get());
    assertEquals("", off.read(arguments("query", map("name", "field"))).get("value"));
    assertEquals(List.of(), stage.input().sent);
  }

  // Withholding real input must not take away what works without it.
  @Test
  void whatNeedsNoRealInputGoesOnAsBefore() throws ToolException {
    // A call on the component, where there is one that does what a user's input would.
    assertEquals(
        "component",
        off.perform(arguments("action", "click", "query", map("role", "button"))).get("method"));
    assertEquals(
        "component",
        off.perform(arguments("action", "type", "query", map("name", "field"), "text", "abc"))
            .get("method"));

    // And AWT events, asked for by name: the same input, sent to this application and no other.
    assertEquals(
        "events",
        off.perform(
                arguments("action", "click", "query", map("name", "canvas"), "method", "events"))
            .get("method"));

    stage.drain();

    assertEquals(1, clicks.get());
    assertEquals(1, presses.get());
    assertEquals("abc", off.read(arguments("query", map("name", "field"))).get("value"));
  }

  // A screenshot with no target captured a person's whole display.
  @Test
  void theScreenIsNotReadEitherAndAComponentStillPaintsItself() throws ToolException {
    // The whole display, and one component as the screen shows it: both are whatever is on the
    // screen.
    for (Arguments asked :
        List.of(arguments(), arguments("query", map("name", "canvas"), "method", "robot"))) {

      Map<?, ?> refused = assertFails(Code.ROBOT_UNAVAILABLE, () -> off.screenshot(asked));

      assertEquals("SWING_AGENT_OWN_DISPLAY", refused.get("setting"));
      assertTrue(
          String.valueOf(refused.get("message")).contains("A component paints itself"),
          refused.toString());
    }

    Screenshot painted = off.screenshot(arguments("query", map("name", "canvas")));

    assertEquals("component", painted.description().get("method"));
    assertFalse(painted.png().length() == 0);
  }
}
