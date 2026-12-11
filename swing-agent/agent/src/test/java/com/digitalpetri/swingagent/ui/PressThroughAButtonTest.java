package com.digitalpetri.swingagent.ui;

import static com.digitalpetri.swingagent.ui.Stage.arguments;
import static com.digitalpetri.swingagent.ui.Stage.map;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import java.awt.FlowLayout;
import java.awt.event.ActionEvent;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import javax.swing.DefaultButtonModel;
import javax.swing.JButton;
import javax.swing.JCheckBox;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * A plain click on a button, with the method left to the agent. It is a press through the button
 * where something hears one: {@code doClick()} fires an action and sends no mouse event. A button
 * that works in a mouse listener, as the keys of an on-screen keyboard do, hears nothing of that,
 * so the agent sends it a real click where it may, and elsewhere presses it as asked and says that
 * nothing took the press.
 */
class PressThroughAButtonTest {

  /** A button that says for itself what its action does, with no listener for anyone to see. */
  private static final class OwnWay extends JButton {

    private static final long serialVersionUID = 1L;

    final AtomicInteger fired = new AtomicInteger();

    OwnWay(String text) {
      super(text);
    }

    @Override
    protected void fireActionPerformed(ActionEvent event) {
      fired.incrementAndGet();
    }
  }

  private Stage stage;
  private SwingDriver driver;

  private final AtomicInteger saved = new AtomicInteger();
  private final AtomicInteger typed = new AtomicInteger();
  private final AtomicInteger heardByTheModel = new AtomicInteger();
  private final AtomicInteger changes = new AtomicInteger();

  private JCheckBox loud;
  private OwnWay ownWay;

  @BeforeEach
  void openStage() {
    stage = Stage.open();

    stage.window(
        "Keyboard",
        content -> {
          JButton save = new JButton("Save");
          save.setName("save");
          save.addActionListener(event -> saved.incrementAndGet());

          // A key: it types on the mouse's press, and has no listener for an action.
          JButton key = new JButton("Q");
          key.setName("key");
          key.addMouseListener(
              new MouseAdapter() {
                @Override
                public void mousePressed(MouseEvent e) {
                  typed.incrementAndGet();
                }
              });

          // One whose listener is on its model, where a few applications put it.
          JButton modelled = new JButton("Apply");
          modelled.setName("modelled");
          ((DefaultButtonModel) modelled.getModel())
              .addActionListener(event -> heardByTheModel.incrementAndGet());

          // A check box nobody listens to: its press changes what it holds, which is read later.
          loud = new JCheckBox("Loud");
          loud.setName("loud");

          // Two the agent can't see into: one fires its action in its own way, one is heard for its
          // state.
          ownWay = new OwnWay("Go");
          ownWay.setName("ownWay");

          JButton watched = new JButton("Hold");
          watched.setName("watched");
          watched.addChangeListener(event -> changes.incrementAndGet());

          content.setLayout(new FlowLayout());
          content.add(save);
          content.add(key);
          content.add(modelled);
          content.add(loud);
          content.add(ownWay);
          content.add(watched);
        });

    driver = stage.driver();
  }

  @AfterEach
  void closeStage() {
    stage.close();
  }

  // taken was true for every press through a button, though a button that works in a mouse listener
  // heard nothing.
  @Test
  void aPressThroughAButtonIsTakenWhereSomethingListensForItsActionOrTheButtonHoldsState()
      throws ToolException {
    Map<String, Object> pressed = click(driver, "save");

    assertEquals("component", pressed.get("method"));
    assertEquals(true, pressed.get("taken"));
    assertEquals("save", ((Map<?, ?>) pressed.get("took")).get("name"));
    assertEquals(1, saved.get());

    Map<String, Object> onItsModel = click(driver, "modelled");

    assertEquals("component", onItsModel.get("method"));
    assertEquals(true, onItsModel.get("taken"));
    assertEquals(1, heardByTheModel.get());

    Map<String, Object> checked = click(driver, "loud");

    assertEquals("component", checked.get("method"));
    assertEquals(true, checked.get("taken"));
    assertEquals(true, stage.get(() -> loud.isSelected()));

    assertEquals(
        List.of(), stage.input().sent, "real input was sent to a button that hears a press");
  }

  // The keys of an on-screen keyboard type only on a mouse press, which a press through the button
  // never sends.
  @Test
  void aButtonThatWorksInAMouseListenerIsSentARealClickWhereTheDisplayIsTheApplicationsOwn()
      throws ToolException {
    Map<String, Object> pressed = click(driver, "key");

    // Left to choose, the agent sent what the key's listener hears, and says how it was sent.
    assertEquals("robot", pressed.get("method"));
    assertEquals("Robot.mousePress() and mouseRelease()", pressed.get("via"));
    assertEquals(true, pressed.get("taken"));
    assertEquals("key", ((Map<?, ?>) pressed.get("took")).get("name"));

    assertEquals(1, stage.input().sent.size(), stage.input().sent.toString());
    assertEquals(
        true,
        stage.input().sent.get(0).startsWith("click 1x button 1 at "),
        stage.input().sent.get(0));

    // Asked for by name, the press through the button is made as asked, and nothing takes it.
    Map<String, Object> asAsked =
        driver.perform(
            arguments("action", "click", "query", map("name", "key"), "method", "component"));

    assertEquals("component", asAsked.get("method"));
    assertEquals(false, asAsked.get("taken"));
    assertFalse(asAsked.containsKey("took"));
    assertEquals(0, typed.get());

    // Sent as mouse events, the key's own listener takes it.
    Map<String, Object> asEvents =
        driver.perform(
            arguments("action", "click", "query", map("name", "key"), "method", "events"));

    assertEquals(true, asEvents.get("taken"));
    assertEquals(1, typed.get());
  }

  // Where the display may be a person's no real click is sent, and the answer must not claim the
  // press was taken.
  @Test
  void onADisplayThatMayBeAPersonsThePressIsMadeAsItAlwaysWasAndTheAnswerSaysThatNothingTookIt()
      throws ToolException {

    SwingDriver persons = new SwingDriver(stage, RealInput.WITHHELD);

    // No real input, and no failure for want of it: a press works here as it did before.
    Map<String, Object> pressed = click(persons, "key");

    assertEquals("component", pressed.get("method"));
    assertEquals(false, pressed.get("taken"));
    assertFalse(pressed.containsKey("took"));
    assertEquals(0, typed.get());

    // And a button that hears a press is pressed there as anywhere.
    assertEquals(true, click(persons, "save").get("taken"));
    assertEquals(1, saved.get());
  }

  // Where nothing says how a button works, it is pressed as it always was: no real click on a
  // guess.
  @Test
  void whereTheAgentCanNotTellThePressIsMadeThroughTheButtonAsItWas() throws ToolException {
    // A class that fires its action in its own way has no listener to show for it.
    Map<String, Object> inItsOwnWay = click(driver, "ownWay");

    assertEquals("component", inItsOwnWay.get("method"));
    assertEquals(true, inItsOwnWay.get("taken"));
    assertEquals(1, ownWay.fired.get());

    // One that is listened to for a change of its state hears a press through it as it hears a
    // click.
    int before = changes.get();

    Map<String, Object> forItsState = click(driver, "watched");

    assertEquals("component", forItsState.get("method"));
    assertEquals(true, forItsState.get("taken"));
    assertEquals(true, changes.get() > before, "the listener for a change of state heard nothing");

    assertEquals(List.of(), stage.input().sent);
  }

  private static Map<String, Object> click(SwingDriver driver, String name) throws ToolException {
    return driver.perform(arguments("action", "click", "query", map("name", name)));
  }
}
