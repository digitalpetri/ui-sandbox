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
import java.awt.event.MouseAdapter;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import javax.swing.JButton;
import javax.swing.JCheckBox;
import javax.swing.JLabel;
import javax.swing.JList;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTextArea;
import javax.swing.JTextField;
import javax.swing.JTree;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * What a call says of itself beyond what it did, so that a caller need not ask again to find out:
 * which part was not found, what an unsupported is about, how many fit the query, which component
 * took a click, and where the event thread is when it does not answer.
 */
class WhatACallSaysTest {

  private Stage stage;
  private SwingDriver driver;

  /** A component a test hides. */
  private JLabel hidden;

  /** A list longer than its scroll pane shows. */
  private JList<String> names;

  /** How often a Save button was pressed. */
  private final AtomicInteger presses = new AtomicInteger();

  @BeforeEach
  void openStage() {
    stage = Stage.open();

    stage.window(
        "Sample",
        content -> {
          JPanel listening = new JPanel();
          listening.setName("listening");
          listening.setPreferredSize(new Dimension(80, 40));
          listening.addMouseListener(new MouseAdapter() {});

          JLabel deaf = new JLabel("Nobody listens here");
          deaf.setName("deaf");

          JTree tree = new JTree();
          tree.setName("tree");

          hidden = deaf;

          JTextField brief = new JTextField("brief", 8);
          brief.setName("short");

          JCheckBox off = new JCheckBox("Off");
          off.setName("off");
          off.setEnabled(false);

          String[] fifty = new String[50];

          for (int i = 0; i < fifty.length; i++) {
            fifty[i] = "name " + i;
          }

          names = new JList<>(fifty);
          names.setName("names");
          names.setVisibleRowCount(4);

          JButton save = new JButton("Save");
          save.addActionListener(event -> presses.incrementAndGet());

          JButton saveToo = new JButton("Save");
          saveToo.addActionListener(event -> presses.incrementAndGet());

          content.setLayout(new FlowLayout());
          content.add(save);
          content.add(saveToo);
          content.add(listening);
          content.add(deaf);
          content.add(tree);
          content.add(brief);
          content.add(off);
          content.add(new JScrollPane(names));
        });

    driver = stage.driver();
  }

  @AfterEach
  void closeStage() {
    stage.close();
  }

  // A client reads part to tell a target that is gone from an item that is gone; nothing else holds
  // the agent to it.
  @Test
  void whatWasNotFoundSaysWhichPartOfTheCallItWas() {
    Map<String, Object> list = map("name", "names");

    // The target, an item in it, the far end of a drag, and an item there: all not_found, each its
    // own part.
    assertEquals("target", notFound(arguments("action", "click", "query", map("name", "nowhere"))));
    assertEquals(
        "target", notFound(arguments("action", "click", "query", map("role", "button", "nth", 5))));
    assertEquals(
        "item",
        notFound(arguments("action", "click", "query", list, "item", "nope", "method", "events")));
    assertEquals("item", notFound(arguments("action", "select", "query", list, "item", "nope")));
    assertEquals(
        "to",
        notFound(
            arguments(
                "action",
                "drag",
                "query",
                map("name", "listening"),
                "to",
                map("query", map("name", "nowhere")),
                "method",
                "events")));
    assertEquals(
        "to.item",
        notFound(
            arguments(
                "action",
                "drag",
                "query",
                map("name", "listening"),
                "to",
                map("query", list, "item", "nope"),
                "method",
                "events")));
  }

  // ambiguous did not say which part matched more than one, so a caller asked again to count.
  @Test
  void whatMatchesMoreThanOneSaysWhichPartOfTheCallItWas() {
    // Two buttons fit the target: the caller need not count again to learn that it was the target.
    Map<?, ?> target =
        assertFails(
            Code.AMBIGUOUS,
            () ->
                driver.perform(
                    arguments("action", "click", "query", map("role", "button", "text", "Save"))));

    assertEquals("target", target.get("part"));
    assertEquals(2, target.get("matchCount"));

    // The far end of a drag that fits two.
    Map<?, ?> farEnd =
        assertFails(
            Code.AMBIGUOUS,
            () ->
                driver.perform(
                    arguments(
                        "action",
                        "drag",
                        "query",
                        map("name", "listening"),
                        "to",
                        map("query", map("role", "button", "text", "Save")),
                        "method",
                        "events")));

    assertEquals("to", farEnd.get("part"));

    // A tool that only looks says it too: there the target is all a query can be.
    assertEquals(
        "target",
        assertFails(
                Code.AMBIGUOUS,
                () -> driver.read(arguments("query", map("role", "button", "text", "Save"))))
            .get("part"));
  }

  // What nearly matched is a hint at what changed, and must never be acted on in place of a match.
  @Test
  void aQueryThatMatchesNothingSaysWhatNearlyMatchedAndActsOnNoneOfIt() throws ToolException {
    // The name is right and the role is not: the panel by that name is near, and says what it
    // differs in.
    Map<?, ?> wrongRole =
        assertFails(
            Code.NOT_FOUND,
            () ->
                driver.perform(
                    arguments(
                        "action", "click", "query", map("name", "listening", "role", "button"))));

    List<?> near = (List<?>) wrongRole.get("near");

    assertEquals("another role", ((Map<?, ?>) near.get(0)).get("why"));
    assertEquals("listening", ((Map<?, ?>) near.get(0)).get("name"));

    // And the buttons there are, which have the role and another name. Each says which it is, and
    // none
    // was clicked.
    assertEquals(3, near.size(), String.valueOf(near));
    assertEquals("another name", ((Map<?, ?>) near.get(1)).get("why"));

    // The right thing under the wrong ancestor.
    Map<String, Object> elsewhere =
        driver.locate(arguments("query", map("name", "deaf", "within", "tree")));

    assertEquals(0, elsewhere.get("matchCount"));
    assertEquals(
        "outside the ancestor named",
        ((Map<?, ?>) ((List<?>) elsewhere.get("near")).get(0)).get("why"));

    // A text that no button shows: the buttons there are, and no more of them than a few.
    Map<String, Object> wrongText =
        driver.locate(arguments("query", map("role", "button", "text", "Sav")));

    assertEquals(0, wrongText.get("matchCount"));
    assertEquals(List.of(), wrongText.get("matches"), "a near match was given as a match");
    assertEquals(2, ((List<?>) wrongText.get("near")).size());

    // Something by that name that does not show.
    stage.get(() -> {
      hidden.setVisible(false);
      return null;
    });

    Map<String, Object> notShowing = driver.locate(arguments("query", map("name", "deaf")));

    assertEquals(0, notShowing.get("matchCount"));
    assertEquals("not showing", ((Map<?, ?>) ((List<?>) notShowing.get("near")).get(0)).get("why"));

    // Nothing like it anywhere: nothing is said to be near.
    assertFalse(driver.locate(arguments("query", map("name", "nowhere"))).containsKey("near"));
  }

  // A long text is read by the page from an offset, and showing is read by a client from a read as
  // from an action.
  @Test
  void aLongTextIsReadByThePageAndAReadSaysWhatShowsOfItsTarget() throws ToolException {
    stage.window(
        "Notes",
        content -> {
          JTextArea notes = new JTextArea("x".repeat(249_997) + "end", 3, 20);
          notes.setName("notes");
          content.add(new JScrollPane(notes));
        });

    Map<String, Object> notes = map("name", "notes");

    // A quarter of a million characters, of which an answer holds a hundred thousand.
    Map<String, Object> first = driver.read(arguments("query", notes));

    assertEquals(100_000, String.valueOf(first.get("value")).length());
    assertEquals(true, first.get("truncated"));
    assertEquals(250_000, first.get("length"));
    assertEquals(0, first.get("offset"));

    // On from where a page ended, to the end, which says that nothing follows.
    Map<String, Object> last = driver.read(arguments("query", notes, "offset", 200_000));

    assertEquals(50_000, String.valueOf(last.get("value")).length());
    assertFalse(last.containsKey("truncated"));
    assertEquals(200_000, last.get("offset"));
    assertTrue(String.valueOf(last.get("value")).endsWith("end"));

    // A short text is what it was: its value and nothing about pages.
    assertFalse(driver.read(arguments("query", map("name", "short"))).containsKey("offset"));

    assertFails(
        Code.INVALID_ARGUMENT, () -> driver.read(arguments("query", notes, "offset", 250_001)));
    assertFails(Code.INVALID_ARGUMENT, () -> driver.read(arguments("query", notes, "limit", 10)));

    // What shows of the target is in a read as it is in an action's result.
    Object shownToAnAction =
        ((Map<?, ?>)
                driver
                    .perform(
                        arguments(
                            "action", "hover", "query", map("name", "short"), "method", "events"))
                    .get("target"))
            .get("showing");

    assertEquals(
        shownToAnAction,
        ((Map<?, ?>) driver.read(arguments("query", map("name", "short"))).get("target"))
            .get("showing"));
  }

  // A read changes nothing: an item out of view stays out of view and has no place.
  @Test
  void aReadOfOneItemSaysWhereItLiesAndScrollsNothingToFindOut() throws ToolException {
    Map<String, Object> list = map("name", "names");

    // An item that shows: its own rectangle, inside what shows of the list.
    Map<String, Object> second = driver.read(arguments("query", list, "index", 1));

    List<?> item = (List<?>) ((Map<?, ?>) second.get("item")).get("bounds");
    List<?> showing = (List<?>) ((Map<?, ?>) second.get("target")).get("showing");

    assertEquals("name 1", second.get("text"));
    assertTrue(inside(item, showing), item + " is not inside " + showing);
    assertTrue(
        (int) item.get(3) < (int) showing.get(3),
        "an item is as tall as all that shows of its list");

    // The same rectangle an action on the item reports, which had nothing to scroll for it.
    assertEquals(
        item,
        ((Map<?, ?>)
                driver
                    .perform(
                        arguments("action", "hover", "query", list, "index", 1, "method", "events"))
                    .get("item"))
            .get("bounds"));

    // An item out of view has none, and stays out of view: a read changes nothing.
    Object before = stage.get(() -> names.getVisibleRect());

    Map<String, Object> far = driver.read(arguments("query", list, "index", 40));

    assertEquals("name 40", far.get("text"));
    assertFalse(far.containsKey("item"));
    assertEquals(before, stage.get(() -> names.getVisibleRect()));

    // A tree node that shows has a place, and one under a collapsed node has none.
    Map<String, Object> tree = map("name", "tree");

    assertTrue(
        driver
            .read(arguments("query", tree, "path", List.of("JTree", "colors")))
            .containsKey("item"));
    assertFalse(
        driver
            .read(arguments("query", tree, "path", List.of("JTree", "colors", "blue")))
            .containsKey("item"));
    assertEquals(
        false,
        driver.read(arguments("query", tree, "path", List.of("JTree", "colors"))).get("expanded"),
        "reading a node under it expanded a node");

    // A read of the whole of something names no item.
    assertFalse(driver.read(arguments("query", list)).containsKey("item"));
  }

  // A failure carries the target it was aimed at, as a result would, which a client draws.
  @Test
  void aFailedActionSaysWhatItWasAimedAtOnceItHasFoundIt() {
    // Found, and refused: the failure carries the target as a result would, with what shows of it.
    Map<?, ?> disabled =
        assertFails(
            Code.DISABLED,
            () -> driver.perform(arguments("action", "click", "query", map("name", "off"))));

    assertEquals("off", ((Map<?, ?>) disabled.get("target")).get("name"));
    assertTrue(((Map<?, ?>) disabled.get("target")).containsKey("showing"));

    // Found, and the item in it was not.
    Map<?, ?> noItem =
        assertFails(
            Code.NOT_FOUND,
            () ->
                driver.perform(
                    arguments("action", "select", "query", map("name", "names"), "item", "nope")));

    assertEquals("item", noItem.get("part"));
    assertEquals("names", ((Map<?, ?>) noItem.get("target")).get("name"));

    // Found, and it has no such action.
    Map<?, ?> noAction =
        assertFails(
            Code.UNSUPPORTED,
            () -> driver.perform(arguments("action", "close", "query", map("name", "deaf"))));

    assertEquals("deaf", ((Map<?, ?>) noAction.get("target")).get("name"));

    // A drag whose far end is missing was aimed at what it was to pick up.
    Map<?, ?> noDrop =
        assertFails(
            Code.NOT_FOUND,
            () ->
                driver.perform(
                    arguments(
                        "action",
                        "drag",
                        "query",
                        map("name", "listening"),
                        "to",
                        map("query", map("name", "nowhere")),
                        "method",
                        "events")));

    assertEquals("to", noDrop.get("part"));
    assertEquals("listening", ((Map<?, ?>) noDrop.get("target")).get("name"));

    // Never found: there is nothing it was aimed at.
    Map<?, ?> noTarget =
        assertFails(
            Code.NOT_FOUND,
            () -> driver.perform(arguments("action", "click", "query", map("name", "nowhere"))));

    assertEquals("target", noTarget.get("part"));
    assertFalse(noTarget.containsKey("target"));
  }

  /** Whether one rectangle, as a result gives it, lies inside another. */
  private static boolean inside(List<?> inner, List<?> outer) {
    int x = (int) inner.get(0);
    int y = (int) inner.get(1);
    int ox = (int) outer.get(0);
    int oy = (int) outer.get(1);

    return x >= ox
        && y >= oy
        && x + (int) inner.get(2) <= ox + (int) outer.get(2)
        && y + (int) inner.get(3) <= oy + (int) outer.get(3);
  }

  // A client reads about to decide whether asking another way can work.
  @Test
  void unsupportedSaysWhetherAnotherMethodCouldHelp() {
    // Asked another way, a click on a panel can be made, and a key can be pressed.
    assertEquals(
        "method",
        assertFails(
                Code.UNSUPPORTED,
                () ->
                    driver.perform(
                        arguments(
                            "action",
                            "click",
                            "query",
                            map("name", "listening"),
                            "method",
                            "component")))
            .get("about"));
    assertEquals(
        "method",
        assertFails(
                Code.UNSUPPORTED,
                () ->
                    driver.perform(
                        arguments(
                            "action",
                            "press_key",
                            "query",
                            map("name", "tree"),
                            "key",
                            "ENTER",
                            "method",
                            "component")))
            .get("about"));

    // However it is asked, a label is no window to close and is in nothing that scrolls.
    assertEquals(
        "action",
        assertFails(
                Code.UNSUPPORTED,
                () -> driver.perform(arguments("action", "close", "query", map("name", "deaf"))))
            .get("about"));
    assertEquals(
        "action",
        assertFails(
                Code.UNSUPPORTED,
                () ->
                    driver.perform(
                        arguments(
                            "action", "scroll", "query", map("name", "deaf"), "direction", "down")))
            .get("about"));
  }

  // A caller holds nth to the count it took before: with another number nth may mean another
  // button, and none is pressed.
  @Test
  void aCallerThatCountedBeforeSaysHowManyAndWithAnotherNumberNothingIsDone() throws ToolException {
    Map<String, Object> secondSave = map("role", "button", "text", "Save", "nth", 1);

    // As many as the caller counted: the action is carried out, in the one call.
    Map<String, Object> pressed =
        driver.perform(arguments("action", "click", "query", secondSave, "matches", 2));

    assertEquals(2, pressed.get("matchCount"));
    assertEquals(1, presses.get());

    // Another number: nth may mean another button than it meant, and none is pressed.
    Map<?, ?> another =
        assertFails(
            Code.AMBIGUOUS,
            () -> driver.perform(arguments("action", "click", "query", secondSave, "matches", 3)));

    assertEquals(2, another.get("matchCount"));
    assertEquals(3, another.get("expected"));
    assertEquals(2, ((List<?>) another.get("candidates")).size());
    assertEquals("target", another.get("part"));
    assertFalse(
        another.containsKey("target"),
        "a component that may be the wrong one was said to be aimed at");
    assertEquals(1, presses.get(), "a button was pressed");

    // The far end of a drag has a count of its own, and says that it is the far end.
    Map<?, ?> farEnd =
        assertFails(
            Code.AMBIGUOUS,
            () ->
                driver.perform(
                    arguments(
                        "action",
                        "drag",
                        "query",
                        map("name", "listening"),
                        "to",
                        map("query", map("name", "deaf"), "matches", 2),
                        "method",
                        "events")));

    assertEquals("to", farEnd.get("part"));
    assertEquals(1, farEnd.get("matchCount"));

    // A ref is one component: there is nothing to count, and saying how many is a fault in the
    // call.
    String ref = String.valueOf(((Map<?, ?>) pressed.get("target")).get("ref"));

    assertFails(
        Code.INVALID_ARGUMENT,
        () -> driver.perform(arguments("action", "click", "ref", ref, "matches", 1)));
  }

  // With a row added above, the third row is another row: a position is held to the item count its
  // caller read.
  @Test
  void aPositionIsHeldToTheNumberOfItemsItsCallerCounted() throws ToolException {
    Map<String, Object> list = map("name", "names");

    // Among as many as the caller counted: the item is selected, and the result says among how
    // many.
    Map<String, Object> selected =
        driver.perform(arguments("action", "select", "query", list, "index", 3, "itemCount", 50));

    assertEquals(50, selected.get("itemCount"));
    assertEquals(3, stage.get(() -> names.getSelectedIndex()));

    // Among another number, a position may mean another item, and none is selected.
    Map<?, ?> another =
        assertFails(
            Code.AMBIGUOUS,
            () ->
                driver.perform(
                    arguments("action", "select", "query", list, "index", 7, "itemCount", 49)));

    assertEquals(50, another.get("itemCount"));
    assertEquals(49, another.get("expected"));
    assertEquals("item", another.get("part"));
    assertEquals("names", ((Map<?, ?>) another.get("target")).get("name"));
    assertEquals(3, stage.get(() -> names.getSelectedIndex()), "an item was selected");

    // Where a drag is dropped has a count of its own.
    Map<?, ?> farEnd =
        assertFails(
            Code.AMBIGUOUS,
            () ->
                driver.perform(
                    arguments(
                        "action",
                        "drag",
                        "query",
                        map("name", "listening"),
                        "to",
                        map("query", list, "index", 2, "itemCount", 51),
                        "method",
                        "events")));

    assertEquals("to.item", farEnd.get("part"));

    // A button has no rows and no items to count. Whoever counted, counted something else: the call
    // is not
    // at fault, and what it meant is not what is there.
    Map<?, ?> nothingToCount =
        assertFails(
            Code.AMBIGUOUS,
            () ->
                driver.perform(
                    arguments(
                        "action", "click", "query", map("name", "listening"), "itemCount", 1)));

    assertEquals(1, nothingToCount.get("expected"));
    assertEquals("item", nothingToCount.get("part"));
    assertFalse(nothingToCount.containsKey("itemCount"), "nothing was counted");
    assertEquals("listening", ((Map<?, ?>) nothingToCount.get("target")).get("name"));
  }

  private Object notFound(Arguments call) {
    return assertFails(Code.NOT_FOUND, () -> driver.perform(call)).get("part");
  }
}
