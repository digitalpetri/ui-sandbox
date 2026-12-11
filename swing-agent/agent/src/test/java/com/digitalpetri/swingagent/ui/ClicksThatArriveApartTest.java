package com.digitalpetri.swingagent.ui;

import static com.digitalpetri.swingagent.ui.Failures.assertFails;
import static com.digitalpetri.swingagent.ui.Stage.arguments;
import static com.digitalpetri.swingagent.ui.Stage.map;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.digitalpetri.swingagent.ui.ToolException.Code;
import java.awt.Component;
import java.awt.Dimension;
import java.awt.EventQueue;
import java.awt.FlowLayout;
import java.awt.Point;
import java.awt.Rectangle;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import javax.swing.DefaultListModel;
import javax.swing.JButton;
import javax.swing.JCheckBox;
import javax.swing.JList;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTable;
import javax.swing.JTextField;
import javax.swing.SwingUtilities;
import javax.swing.table.DefaultTableModel;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * A double click by real input whose presses the display counted apart, as it does on a busy
 * machine, and what the agent does about it. On a stage the display is pretend: the test says what
 * the presses arrived as, and what the agent then sends is real Swing on the real event thread. The
 * same against a real display is {@link ADoubleClickHeldApartTest}.
 */
class ClicksThatArriveApartTest {

  private static final Map<String, Object> PAD = map("name", "pad");

  /** Further apart than the display's double-click time: a busy machine's gap. */
  private static final long APART_IN_TIME_MS = 612;

  /** Closer together than the display's time: the display started again for another reason. */
  private static final long APART_FOR_ANOTHER_REASON_MS = 80;

  private Stage stage;
  private SwingDriver driver;

  private JPanel pad;
  private JPanel other;
  private JPanel heavy;
  private JButton add;
  private DefaultListModel<String> items;
  private JList<String> list;
  private JTable table;

  private final AtomicInteger added = new AtomicInteger();

  /** Every press and click the components heard: which, its click count and its button. */
  private final List<String> heard = new CopyOnWriteArrayList<>();

  /** Where the pad heard each press, and whether on the event thread. */
  private final List<String> padHeard = new CopyOnWriteArrayList<>();

  @BeforeEach
  void openStage() {
    stage = Stage.open();
    driver = stage.driver();

    stage.window(
        "Apart",
        content -> {
          content.setLayout(new FlowLayout());

          pad = listening("pad", new JPanel());
          pad.addMouseListener(
              new MouseAdapter() {
                @Override
                public void mousePressed(MouseEvent e) {
                  padHeard.add(
                      e.getX() + "," + e.getY() + (EventQueue.isDispatchThread() ? "" : " off"));
                }
              });

          other = listening("other", new JPanel());

          // Stands for a component of AWT's own, which a stage can't make: one with a native peer.
          heavy =
              listening(
                  "heavy",
                  new JPanel() {
                    @Override
                    public boolean isLightweight() {
                      return false;
                    }
                  });

          add = new JButton("Add");
          add.setName("add");
          add.addActionListener(event -> added.incrementAndGet());

          items = new DefaultListModel<>();

          for (String item : List.of("A", "B", "C", "D", "E", "F")) {
            items.addElement(item);
          }

          list = new JList<>(items);
          list.setName("list");
          list.addMouseListener(new Listening("list"));

          table =
              new JTable(
                  new DefaultTableModel(new Object[][] {{"b"}, {"a"}}, new Object[] {"Name"}));
          table.setAutoCreateRowSorter(true);
          table.getTableHeader().addMouseListener(new Listening("header"));

          JScrollPane scrolledTable = new JScrollPane(table);
          scrolledTable.setName("scrolledTable");
          scrolledTable.setPreferredSize(new Dimension(200, 80));

          content.add(pad);
          content.add(other);
          content.add(heavy);
          content.add(add);
          content.add(list);
          content.add(scrolledTable);
        });
  }

  @AfterEach
  void closeStage() {
    stage.close();
  }

  // On a busy machine the display counted a double click's presses apart: the application had two
  // single clicks.
  @Test
  void aDoubleClickWhosePressesWereCountedApartIsCompletedWithTheClickTheDisplayLeftOut()
      throws ToolException {
    stage.input().nextClickApart = apart(true, APART_IN_TIME_MS, pad, pad);

    Map<String, Object> result = driver.perform(arguments("action", "double_click", "query", PAD));

    stage.drain();

    assertEquals("robot", result.get("method"));
    assertEquals(
        Map.of(
            "clickCounts", List.of(1, 1),
            "gapsMs", List.of(APART_IN_TIME_MS),
            "multiClickMs", 500,
            "reason", "time",
            "completed", List.of(2)),
        result.get("apart"));

    // The two single clicks were the display's. The one that makes them a double click is the
    // agent's, sent where they went, at the same point, on the event thread.
    assertEquals(List.of("pad press 2 of button 1", "pad click 2 of button 1"), heard);
    assertEquals(List.of(at(middle(pad))), padHeard);
  }

  // Where the display started its count again for something other than the time, completing it
  // would be a guess.
  @Test
  void aCountStartedAgainForAnotherReasonThanTheTimeIsSaidSoAndNothingMoreIsSent()
      throws ToolException {
    // As where the first press brings a popup up and its window takes the pointer: the display
    // starts again within its double-click time, and a hand's double click has the same.
    for (Component second : List.of(pad, other)) {
      heard.clear();

      stage.input().nextClickApart = apart(true, APART_FOR_ANOTHER_REASON_MS, pad, second);

      Map<?, ?> apart =
          (Map<?, ?>)
              driver.perform(arguments("action", "double_click", "query", PAD)).get("apart");

      stage.drain();

      assertEquals("other", apart.get("reason"), apart.toString());
      assertEquals("not_the_time", apart.get("notCompleted"), apart.toString());
      assertNull(apart.get("completed"));
      assertEquals(List.of(), heard);
    }
  }

  // A text cell whose editor starts at one click is completed as a text field is.
  @Test
  void aTextEditorTheFirstPressStartedIsCompletedAsATextFieldIs() throws ToolException {
    JTextField editor = stage.get(() -> Stage.textField("alpha beta", 10));

    stage.run(() -> {
      editor.setName("editor");
      editor.addMouseListener(new Listening("editor"));
      editor.setBounds(0, 0, pad.getWidth(), pad.getHeight());
    });

    // As a table starts a cell's editor inside itself at the first press, and sends the press on.
    stage.input().beforeSending =
        () ->
            stage.run(() -> {
              pad.setLayout(null);
              pad.add(editor);
              pad.validate();
            });

    stage.input().nextClickApart =
        new RealInput.Apart(
            List.of(
                new RealInput.Apart.Press(1, 1_000, pad, middle(pad), List.of(editor)),
                new RealInput.Apart.Press(
                    1, 1_000 + APART_IN_TIME_MS, editor, middle(editor), List.of())),
            true,
            500);

    Map<?, ?> apart =
        (Map<?, ?>) driver.perform(arguments("action", "double_click", "query", PAD)).get("apart");

    stage.drain();

    // The completion goes where the second press went: to the editor.
    assertEquals(List.of(2), apart.get("completed"), apart.toString());
    assertEquals(List.of("editor press 2 of button 1", "editor click 2 of button 1"), heard);
  }

  // A button reads no click count: completing its double click would press it a third time.
  @Test
  void aButtonActsAtEachPressSoTwoClicksAreItsDoubleClickAndNothingMoreIsSent()
      throws ToolException {
    stage.input().nextClickApart = apart(true, APART_IN_TIME_MS, add, add);

    Map<?, ?> apart =
        (Map<?, ?>)
            driver
                .perform(arguments("action", "double_click", "query", map("name", "add")))
                .get("apart");

    stage.drain();

    assertEquals("reads_no_click_count", apart.get("notCompleted"), apart.toString());
    assertNull(apart.get("completed"));
    assertEquals(0, added.get(), "the agent pressed the button itself");
  }

  // A press a table sends on to a cell's editor carries its original's count; a whole double click
  // there was refused.
  @Test
  void whatAPressWasSentOnToCountsAsWhatTookItAsATablesCheckBoxEditorDoes() throws ToolException {
    JCheckBox editor = stage.get(JCheckBox::new);

    stage.input().nextClickApart = apart(true, APART_IN_TIME_MS, List.of(editor), pad, pad);

    Map<?, ?> apart =
        (Map<?, ?>) driver.perform(arguments("action", "double_click", "query", PAD)).get("apart");

    stage.drain();

    assertEquals("reads_no_click_count", apart.get("notCompleted"), apart.toString());
    assertEquals(List.of(), heard);
  }

  // A header that sorts at each click: a third click would sort again.
  @Test
  void aTableHeaderThatSortedAtEachClickIsRefusedAndNothingMoreIsSent() {
    Point overTheColumn = new Point(20, 5);
    Component header = stage.get(table::getTableHeader);
    Point inTheScrollPane =
        stage.get(() ->
            SwingUtilities.convertPoint(header, overTheColumn, header.getParent().getParent()));

    stage.input().nextClickApart = apart(true, APART_IN_TIME_MS, List.of(), header, overTheColumn);

    Map<?, ?> error =
        assertFails(
            Code.INPUT_NOT_DELIVERED,
            () ->
                driver.perform(
                    arguments(
                        "action",
                        "double_click",
                        "query",
                        map("name", "scrolledTable"),
                        "at",
                        List.of(inTheScrollPane.x, inTheScrollPane.y))));

    stage.drain();

    assertEquals("second_click_acted", error.get("why"), error.toString());
    assertEquals(List.of(), heard);
  }

  // The completion is planned again and held to where the item was: one that moved is refused.
  @Test
  void anItemThatMovedBeforeTheCompletionIsLookedForAgainAndTheCallIsRefused() {
    Point overC = stage.get(() -> middleOf(list.getCellBounds(2, 2)));

    stage.input().nextClickApart = apart(true, APART_IN_TIME_MS, List.of(), list, overC);

    // After the presses and before the agent completes them, a row comes in above.
    stage.input().beforeSending = () -> stage.run(() -> items.add(0, "NEW"));

    Map<?, ?> error =
        assertFails(
            Code.INPUT_NOT_DELIVERED,
            () ->
                driver.perform(
                    arguments(
                        "action", "double_click", "query", map("name", "list"), "item", "C")));

    stage.drain();

    assertEquals("changed_under_the_point", error.get("why"), error.toString());
    assertEquals(List.of(), heard);
  }

  // A node whose first click brought up a window, 988 ms apart, was left as two clicks and answered
  // OK.
  @Test
  void aWindowThatCameUpIsNoReasonWhereThePressesWereAsFarApartAsTheDisplaysTime() {
    // The display counted them apart for the time, whatever came up: the window is looked at as
    // anything over the point is, and here it lies over the pad.
    stage.input().nextClickApart = apart(true, APART_IN_TIME_MS, pad, pad);
    stage.input().beforeSending = () -> stage.window("Over", content -> {});

    Map<?, ?> error = refused("changed_under_the_point");

    assertEquals("time", ((Map<?, ?>) error.get("apart")).get("reason"), error.toString());
  }

  // Under the display's time a window that came up is the reason, not the clock.
  @Test
  void aWindowThatCameUpIsAnotherReasonWhereThePressesWereNearerThanTheDisplaysTime()
      throws ToolException {
    // Between half the display's time and all of it, this JVM's clock is too near the display's to
    // tell; what came up since the action was planned says the count started again for it.
    stage.input().nextClickApart = apart(true, 300, pad, pad);
    stage.input().beforeSending = () -> stage.window("Over", content -> {});

    Map<?, ?> apart =
        (Map<?, ?>) driver.perform(arguments("action", "double_click", "query", PAD)).get("apart");

    stage.drain();

    assertEquals("other", apart.get("reason"), apart.toString());
    assertEquals("not_the_time", apart.get("notCompleted"), apart.toString());
    assertEquals(List.of(), heard);
  }

  // Between half the display's time and all of it, with nothing else to blame, the gap is the time.
  @Test
  void aGapNearTheDisplaysTimeIsReadAsTheTimeAndCompleted() throws ToolException {
    // This JVM's clock is near the display's and not it: 300 ms here may be 520 there.
    stage.input().nextClickApart = apart(true, 300, pad, pad);

    Map<?, ?> apart =
        (Map<?, ?>) driver.perform(arguments("action", "double_click", "query", PAD)).get("apart");

    stage.drain();

    assertEquals("time", apart.get("reason"), apart.toString());
    assertEquals(List.of(2), apart.get("completed"), apart.toString());
  }

  // Completing a click whose last press has not arrived would send one press too many when it does.
  @Test
  void aDoubleClickWhoseLastClickHadNotArrivedIsRefusedAndNothingMoreIsSent() {
    stage.input().nextClickApart = apart(false, APART_IN_TIME_MS, pad, pad);

    Map<?, ?> error = refused("not_finished");

    assertTrue(
        String.valueOf(error.get("message")).contains("had not been released"), error.toString());
  }

  // Presses taken by two components are no double click of either.
  @Test
  void aDoubleClickWhosePressesWentToDifferentComponentsInTimeIsRefusedAndNothingMoreIsSent() {
    stage.input().nextClickApart = apart(true, APART_IN_TIME_MS, pad, other);

    refused("different_components");
  }

  // A native peer reads the display's own presses: events the agent sends never reach it.
  @Test
  void aDoubleClickOnAComponentWithANativePeerIsRefusedAndNothingMoreIsSent() {
    stage.input().nextClickApart = apart(true, APART_IN_TIME_MS, heavy, heavy);

    Map<?, ?> error =
        assertFails(
            Code.INPUT_NOT_DELIVERED,
            () ->
                driver.perform(arguments("action", "double_click", "query", map("name", "heavy"))));

    assertEquals("native_peer", error.get("why"), error.toString());
  }

  /**
   * Asserts that a double click on the pad is refused for a reason, says what arrived and what it
   * was aimed at, and that nothing more was sent to anything.
   */
  private Map<?, ?> refused(String why) {
    Map<?, ?> error =
        assertFails(
            Code.INPUT_NOT_DELIVERED,
            () -> driver.perform(arguments("action", "double_click", "query", PAD)));

    stage.drain();

    assertEquals(why, error.get("why"), error.toString());
    assertEquals(true, error.get("started"), "the presses were sent: " + error);

    Map<?, ?> apart = (Map<?, ?>) error.get("apart");

    assertEquals(List.of(1, 1), apart.get("clickCounts"));
    assertEquals(List.of(APART_IN_TIME_MS), apart.get("gapsMs"));
    assertEquals(500, apart.get("multiClickMs"));
    assertNull(apart.get("completed"), error.toString());
    assertNotNull(error.get("target"), "a failure after the target was found names it");

    String message = String.valueOf(error.get("message"));

    assertTrue(message.contains("[1, 1]") && message.contains("612"), message);
    assertTrue(message.contains("500 ms"), message);
    assertTrue(message.contains("nothing more was sent"), message);

    assertEquals(List.of(), heard);

    return error;
  }

  /**
   * Two presses, each with a click count of one, in the middles of the components that took them.
   */
  private RealInput.Apart apart(boolean finished, long gapMs, Component first, Component second) {
    return new RealInput.Apart(
        List.of(
            new RealInput.Apart.Press(1, 1_000, first, middle(first), List.of()),
            new RealInput.Apart.Press(1, 1_000 + gapMs, second, middle(second), List.of())),
        finished,
        500);
  }

  /**
   * Two presses that one component took at one point, each sent on to the components given, as a
   * table sends a press on to a cell's editor.
   */
  private static RealInput.Apart apart(
      boolean finished, long gapMs, List<Component> passedTo, Component taker, Point at) {
    return new RealInput.Apart(
        List.of(
            new RealInput.Apart.Press(1, 1_000, taker, at, passedTo),
            new RealInput.Apart.Press(1, 1_000 + gapMs, taker, at, passedTo)),
        finished,
        500);
  }

  private RealInput.Apart apart(
      boolean finished, long gapMs, List<Component> passedTo, Component first, Component second) {
    return apart(finished, gapMs, passedTo, first, middle(second));
  }

  private static Point middle(Component component) {
    return new Point(component.getWidth() / 2, component.getHeight() / 2);
  }

  private static Point middleOf(Rectangle area) {
    return new Point(area.x + area.width / 2, area.y + area.height / 2);
  }

  private static String at(Point point) {
    return point.x + "," + point.y;
  }

  /** A component with a size, which writes down every press and click it hears. */
  private JPanel listening(String name, JPanel panel) {
    panel.setName(name);
    panel.setPreferredSize(new Dimension(80, 40));
    panel.addMouseListener(new Listening(name));

    return panel;
  }

  /** Writes down every press and click a component hears. */
  private final class Listening extends MouseAdapter {

    private final String name;

    Listening(String name) {
      this.name = name;
    }

    @Override
    public void mousePressed(MouseEvent e) {
      heard.add(name + " press " + e.getClickCount() + " of button " + e.getButton());
    }

    @Override
    public void mouseClicked(MouseEvent e) {
      heard.add(name + " click " + e.getClickCount() + " of button " + e.getButton());
    }
  }
}
