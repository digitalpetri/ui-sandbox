package com.digitalpetri.swingagent.ui;

import static com.digitalpetri.swingagent.ui.Failures.assertFails;
import static com.digitalpetri.swingagent.ui.Results.object;
import static com.digitalpetri.swingagent.ui.Stage.arguments;
import static com.digitalpetri.swingagent.ui.Stage.map;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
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
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import javax.swing.JButton;
import javax.swing.JComboBox;
import javax.swing.JComponent;
import javax.swing.JList;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTabbedPane;
import javax.swing.JTable;
import javax.swing.JTextField;
import javax.swing.JTree;
import javax.swing.JViewport;
import javax.swing.KeyStroke;
import javax.swing.OverlayLayout;
import javax.swing.SwingUtilities;
import javax.swing.event.TreeExpansionEvent;
import javax.swing.event.TreeExpansionListener;
import javax.swing.event.TreeModelListener;
import javax.swing.table.DefaultTableModel;
import javax.swing.tree.DefaultMutableTreeNode;
import javax.swing.tree.DefaultTreeModel;
import javax.swing.tree.TreeModel;
import javax.swing.tree.TreeNode;
import javax.swing.tree.TreePath;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * What {@code perform} does, and what it refuses to do, against real Swing components on a stage.
 */
class PerformerTest {

  private static final Map<String, Object> SAVE = map("role", "button", "text", "Save");
  private static final Map<String, Object> ITEMS = map("name", "items");
  private static final Map<String, Object> BUSY = map("name", "busy");
  private static final Map<String, Object> NAME = map("name", "name");
  private static final Map<String, Object> CANVAS = map("name", "canvas");

  private Stage stage;
  private SwingDriver driver;
  private Stage.Window window;

  private final AtomicInteger saves = new AtomicInteger();
  private final AtomicInteger accepted = new AtomicInteger();
  private final List<Point> pressedAt = new ArrayList<>();

  private DefaultTableModel rows;
  private JTable items;
  private JTable busyTable;
  private JTextField name;
  private JTree plant;
  private JList<String> log;
  private JTabbedPane tabs;
  private JComboBox<String> type;
  private JComponent canvas;

  @BeforeEach
  void openStage() {
    stage = Stage.open();
    driver = stage.driver();

    window =
        stage.window(
            "Sample",
            content -> {
              JButton save = new JButton("Save");
              save.addActionListener(event -> saves.incrementAndGet());

              JButton delete = new JButton("Delete");
              delete.setEnabled(false);

              name = Stage.textField("old", 10);
              name.setName("name");

              // A key binding of the field's own. Enter would do too in a real window, but a text
              // field acts on it
              // only while it is the focused one, and nothing on a stage can have focus.
              name.registerKeyboardAction(
                  event -> accepted.incrementAndGet(),
                  KeyStroke.getKeyStroke("F2"),
                  JComponent.WHEN_FOCUSED);

              rows = new DefaultTableModel(new Object[] {"Key", "Value"}, 0);

              for (int i = 0; i < 10; i++) {
                rows.addRow(new Object[] {"key-" + i, "value-" + i});
              }

              items = new JTable(rows);
              items.setName("items");

              JScrollPane scrolledItems = new JScrollPane(items);
              scrolledItems.setPreferredSize(new Dimension(300, 100));

              plant = new JTree();
              plant.setName("plant");

              log = new JList<>(new String[] {"Started", "Refreshed", "Stopped"});
              log.setName("log");

              tabs = new JTabbedPane();
              tabs.setName("tabs");
              tabs.addTab("Items", new JPanel());
              tabs.addTab("Log", new JPanel());

              type = new JComboBox<>(new String[] {"Analog", "Digital"});
              type.setName("type");

              canvas = new JComponent() {};
              canvas.setName("canvas");
              canvas.setPreferredSize(new Dimension(80, 40));
              canvas.addMouseListener(
                  new MouseAdapter() {
                    @Override
                    public void mousePressed(MouseEvent event) {
                      pressedAt.add(event.getPoint());
                    }
                  });

              content.setLayout(new FlowLayout());

              for (Component component :
                  List.of(save, delete, name, scrolledItems, plant, log, tabs, type, canvas)) {
                content.add(component);
              }
            });

    // A second table, all of it on show with no scroll pane, for the tests in which rows keep being
    // added: a
    // row that moves down must stay in view to be acted on.
    stage.window(
        "Busy",
        content -> {
          busyTable = new JTable(rows);
          busyTable.setName("busy");
          busyTable.setBounds(0, 0, 300, 580);

          content.setLayout(null);
          content.add(busyTable);
        });
  }

  @AfterEach
  void closeStage() {
    stage.close();
  }

  // The plus sign joins a modifier to a key and is a key too: +, ctrl++ and PLUS must each read as
  // the plus key.
  @Test
  void thePlusKeyIsAKeyLikeAnyOther() throws ToolException {
    stage.run(() -> {
      name.setText("1");
      name.setCaretPosition(1);
    });

    driver.perform(arguments("action", "press_key", "query", NAME, "key", "+", "method", "events"));
    stage.drain();

    assertEquals("1+", stage.get(name::getText));

    // With a modifier, and what is not a key at all.
    driver.perform(
        arguments("action", "press_key", "query", NAME, "key", "ctrl++", "method", "events"));

    for (String notAKey : List.of("", "ctrl+", "hyper+A", "NO_SUCH_KEY")) {
      assertFails(
          Code.INVALID_ARGUMENT,
          () ->
              driver.perform(
                  arguments(
                      "action", "press_key", "query", NAME, "key", notAKey, "method", "events")));
    }
  }

  // An action on an item came back with the whole component's bounds, which a caller then outlined.
  @Test
  void theItemActedOnComesBackWithItsOwnBoundsAndNotTheWholeComponents() throws ToolException {
    Map<String, Object> result =
        driver.perform(
            arguments(
                "action",
                "select",
                "query",
                ITEMS,
                "row",
                map("text", "key-2"),
                "column",
                "Value"));

    Map<String, Object> item = object(result.get("item"));

    assertEquals(2, item.get("row"));
    assertEquals(1, item.get("column"));
    assertEquals("value-2", item.get("text"));

    assertEquals(
        onStage(items, stage.get(() -> items.getCellRect(2, 1, false))), item.get("bounds"));
    assertFalse(item.get("bounds").equals(object(result.get("target")).get("bounds")));

    // A tree node, a list item and a tab have a place of their own too.
    Map<String, Object> node =
        object(
            driver
                .perform(
                    arguments(
                        "action",
                        "select",
                        "query",
                        map("name", "plant"),
                        "path",
                        List.of("JTree", "colors")))
                .get("item"));

    assertEquals(onStage(plant, stage.get(() -> plant.getRowBounds(1))), node.get("bounds"));

    Map<String, Object> entry =
        object(
            driver
                .perform(
                    arguments("action", "select", "query", map("name", "log"), "item", "Stopped"))
                .get("item"));

    assertEquals(onStage(log, stage.get(() -> log.getCellBounds(2, 2))), entry.get("bounds"));

    Map<String, Object> tab =
        object(
            driver
                .perform(arguments("action", "select", "query", map("name", "tabs"), "item", "Log"))
                .get("item"));

    assertEquals(onStage(tabs, stage.get(() -> tabs.getBoundsAt(1))), tab.get("bounds"));

    // An item of a closed combo box has no place on screen, and so no bounds.
    Map<String, Object> choice =
        object(
            driver
                .perform(
                    arguments("action", "select", "query", map("name", "type"), "item", "Digital"))
                .get("item"));

    assertNull(choice.get("bounds"));
  }

  // A row found by its content is found and acted on in one turn, so rows that arrive above it
  // can't move the action.
  @Test
  void aRowFoundByItsContentIsTheRowActedOnWhileRowsKeepBeingAddedAboveIt() throws ToolException {
    try (RowsAddedOnEveryTurn busy = new RowsAddedOnEveryTurn()) {
      Map<String, Object> selected =
          driver.perform(arguments("action", "select", "query", BUSY, "row", map("text", "key-7")));

      assertEquals("key-7", object(selected.get("item")).get("text"));

      busy.stop();

      // The selection moved down with its row as more were added. It is still the row that was
      // asked for.
      assertEquals("key-7", stage.get(() -> busyTable.getValueAt(busyTable.getSelectedRow(), 0)));
    }
  }

  // Real input is sent after the turn that aimed it: a row that arrived in between took the click
  // meant for another.
  @Test
  void realInputIsNotSentWhenTheItemMovedAfterItWasAimedAt() throws ToolException {
    // A click on a table cell has no component call, so it is real input, which can only be sent
    // after the
    // turn that aimed it. In between, a row arrives above the one aimed at.
    stage.beforeRealInput(() -> rows.insertRow(0, new Object[] {"new", ""}));

    Map<?, ?> error =
        assertFails(
            Code.NOT_FOUND,
            () ->
                driver.perform(
                    arguments("action", "click", "query", BUSY, "row", map("text", "key-1"))));

    assertEquals(false, error.get("sent"));
    assertEquals(List.of(), stage.input().sent);

    // Left alone, the same call sends its click to where the row now is.
    Map<String, Object> clicked =
        driver.perform(arguments("action", "click", "query", BUSY, "row", map("text", "key-1")));

    assertEquals(2, object(clicked.get("item")).get("row"));
    assertEquals(1, stage.input().sent.size());
  }

  // Real input goes to whatever is in front: a window that is not the active one would not get it.
  @Test
  void realInputIsNotSentToAWindowThatIsNotTheActiveOne() {
    stage.setActive(false);

    Map<?, ?> error =
        assertFails(
            Code.INPUT_NOT_DELIVERED,
            () -> driver.perform(arguments("action", "click", "query", CANVAS)));

    assertEquals(false, error.get("sent"));
    assertEquals(List.of(), stage.input().sent);
  }

  // A later look that never began was answered edt_timeout with started true, as if it might yet
  // act; it can't.
  @Test
  void aLaterAttemptThatNeverBeganIsCancelledAndTheCallAnswersWhatItLastSaw() throws Exception {
    CountDownLatch release = new CountDownLatch(1);

    // The first attempt looks for a node under "colors" and expands "colors" on the way, which is
    // how a tree
    // loads its nodes. The moment that happens, the event thread gets stuck, so the second attempt,
    // the one
    // that would look again, never starts.
    stage.run(() ->
        plant.addTreeExpansionListener(
            new TreeExpansionListener() {
              @Override
              public void treeExpanded(TreeExpansionEvent event) {
                EventQueue.invokeLater(() -> await(release));
              }

              @Override
              public void treeCollapsed(TreeExpansionEvent event) {}
            }));

    try {
      assertFalse(
          stage.get(() -> plant.isExpanded(1)), "this test needs colors to start collapsed");

      Map<?, ?> error =
          assertFails(
              Code.NOT_FOUND,
              () ->
                  driver.perform(
                      arguments(
                          "action",
                          "select",
                          "query",
                          map("name", "plant"),
                          "path",
                          List.of("JTree", "colors", "mauve"),
                          "timeout_ms",
                          200)));

      // What the attempt that ran found: no such node. The one that was cancelled did nothing, so
      // there
      // is nothing a caller has to fear from it, and the answer is the one it would have had in the
      // end.
      assertEquals("item", error.get("part"));
      assertEquals("mauve", error.get("missing"));
      assertFalse(error.containsKey("started"), error.toString());
      assertTrue(((Number) error.get("waitedMs")).longValue() >= 100, error.toString());

      // And it does not say that nothing happened: it says which node it expanded on the way.
      assertEquals(List.of("JTree", "colors"), error.get("expanded"));
    } finally {
      release.countDown();
    }

    assertTrue(stage.get(() -> plant.isExpanded(1)), "the call was meant to have expanded colors");
  }

  // A last look that straddled the deadline was answered as started, though it had found nothing to
  // act on.
  @Test
  void aLaterAttemptThatHadBegunIsWithheldFromActingAndTheCallAnswersWhatItLastSaw()
      throws Exception {
    CountDownLatch release = new CountDownLatch(1);
    AtomicBoolean stuck = new AtomicBoolean();

    // A tree whose model stops answering once the first attempt is over: the second attempt begins,
    // asks the model for the node's children, and does not come back until the call has answered.
    // By then the node it looks for is there.
    stage.run(() -> {
      TreeModel real = plant.getModel();

      plant.setModel(
          new TreeModel() {
            @Override
            public Object getRoot() {
              return real.getRoot();
            }

            @Override
            public Object getChild(Object parent, int index) {
              return real.getChild(parent, index);
            }

            @Override
            public int getChildCount(Object parent) {
              if (stuck.get()) {
                await(release);
              }

              return real.getChildCount(parent);
            }

            @Override
            public boolean isLeaf(Object node) {
              return real.isLeaf(node);
            }

            @Override
            public void valueForPathChanged(TreePath path, Object newValue) {}

            @Override
            public int getIndexOfChild(Object parent, Object child) {
              return real.getIndexOfChild(parent, child);
            }

            @Override
            public void addTreeModelListener(TreeModelListener listener) {
              real.addTreeModelListener(listener);
            }

            @Override
            public void removeTreeModelListener(TreeModelListener listener) {
              real.removeTreeModelListener(listener);
            }
          });

      plant.addTreeExpansionListener(
          new TreeExpansionListener() {
            @Override
            public void treeExpanded(TreeExpansionEvent event) {
              EventQueue.invokeLater(() -> stuck.set(true));
            }

            @Override
            public void treeCollapsed(TreeExpansionEvent event) {}
          });
    });

    DefaultMutableTreeNode colors =
        stage.get(
            () -> (DefaultMutableTreeNode) ((TreeNode) plant.getModel().getRoot()).getChildAt(0));

    try {
      Map<?, ?> error =
          assertFails(
              Code.NOT_FOUND,
              () ->
                  driver.perform(
                      arguments(
                          "action",
                          "select",
                          "query",
                          map("name", "plant"),
                          "path",
                          List.of("JTree", "colors", "mauve"),
                          "timeout_ms",
                          200)));

      // What the attempt that ran found. The one that had begun is on the event thread still, and
      // whatever it finds there it does nothing with: so the answer is the one it would have had.
      assertEquals("item", error.get("part"));
      assertEquals("mauve", error.get("missing"));
      assertFalse(error.containsKey("started"), error.toString());
      assertTrue(((Number) error.get("waitedMs")).longValue() >= 100, error.toString());

      // The node comes while that attempt is held, which then finds it. The event thread is held
      // in the model, so nothing else reads the node in between.
      colors.add(new DefaultMutableTreeNode("mauve"));
    } finally {
      release.countDown();
    }

    stage.drain();

    assertNull(stage.get(plant::getSelectionPath), "an attempt acted after the call had answered");
  }

  // A look that was already acting when the time ran out may still act, and its answer must say so.
  @Test
  void aLaterAttemptThatWasActingWhenTheTimeRanOutMayYetTakeEffectAndSaysThatItHadStarted()
      throws Exception {
    CountDownLatch release = new CountDownLatch(1);

    // The node appears once the first attempt has expanded its parent, and selecting it holds the
    // event thread until the call has answered: the second attempt finds it, and is acting when
    // the time runs out.
    stage.run(() -> {
      DefaultTreeModel model = (DefaultTreeModel) plant.getModel();
      DefaultMutableTreeNode colors =
          (DefaultMutableTreeNode) ((TreeNode) model.getRoot()).getChildAt(0);

      plant.addTreeExpansionListener(
          new TreeExpansionListener() {
            @Override
            public void treeExpanded(TreeExpansionEvent event) {
              EventQueue.invokeLater(() ->
                  model.insertNodeInto(
                      new DefaultMutableTreeNode("mauve"), colors, colors.getChildCount()));
            }

            @Override
            public void treeCollapsed(TreeExpansionEvent event) {}
          });

      plant.addTreeSelectionListener(event -> {
        if (String.valueOf(event.getPath().getLastPathComponent()).equals("mauve")) {
          await(release);
        }
      });
    });

    try {
      Map<?, ?> error =
          assertFails(
              Code.EDT_TIMEOUT,
              () ->
                  driver.perform(
                      arguments(
                          "action",
                          "select",
                          "query",
                          map("name", "plant"),
                          "path",
                          List.of("JTree", "colors", "mauve"),
                          "timeout_ms",
                          200)));

      // It is on the event thread still, acting, and what it does there it may yet do.
      assertEquals(true, error.get("started"), error.toString());
    } finally {
      release.countDown();
    }

    stage.drain();

    assertEquals(
        "mauve",
        stage.get(() -> String.valueOf(plant.getSelectionPath().getLastPathComponent())),
        "the attempt that was acting did what it was doing");
  }

  // The line that makes this call say it had started was once removed with every test passing: the
  // table had moved.
  @Test
  void aCallThatRunsOutOfTimeBeforeItsRealInputIsSentSaysThatItHadStarted() throws Exception {
    CountDownLatch release = new CountDownLatch(1);

    // A click on a cell goes to real input, in two turns of the event thread: one that scrolls the
    // row into
    // view and aims, and one that looks again before the input is sent. The moment the first has
    // scrolled,
    // the event thread gets stuck, so the second never starts.
    JViewport viewport = stage.get(() -> (JViewport) items.getParent());
    Point before = stage.get(viewport::getViewPosition);

    stage.run(
        () -> viewport.addChangeListener(event -> EventQueue.invokeLater(() -> await(release))));

    try {
      Map<?, ?> error =
          assertFails(
              Code.EDT_TIMEOUT,
              () ->
                  driver.perform(
                      arguments(
                          "action",
                          "click",
                          "query",
                          ITEMS,
                          "row",
                          9,
                          "column",
                          1,
                          "timeout_ms",
                          200)));

      // The turn that was cancelled had not started. The call had: it scrolled the table. A caller
      // told
      // that nothing happened would not look again, and would find the table somewhere else.
      assertEquals(true, error.get("started"), error.toString());
      assertTrue(
          String.valueOf(error.get("message")).contains("earlier attempt"), error.toString());

      // And no input was sent after the call had answered.
      assertEquals(List.of(), stage.input().sent);
    } finally {
      release.countDown();
    }

    stage.drain();

    assertNotEquals(
        before,
        stage.get(viewport::getViewPosition),
        "the call was meant to have scrolled the table");
    assertEquals(List.of(), stage.input().sent);
  }

  // The target's bounds were read before the scrolling, which put the item somewhere it never was.
  @Test
  void theTargetsBoundsAndTheItemsAreOfTheSameMomentAfterTheScrolling() throws ToolException {
    // The last row is out of view, so reaching it scrolls the table, which moves the table on
    // screen.
    Rectangle before = stage.get(() -> onScreen(items));

    Map<String, Object> result =
        driver.perform(arguments("action", "select", "query", ITEMS, "row", 9, "column", 1));

    Rectangle after = stage.get(() -> onScreen(items));
    Rectangle cell = stage.get(() -> items.getCellRect(9, 1, false));

    assertTrue(
        after.y < before.y,
        "this test needs the table to have scrolled: " + before + " then " + after);

    List<?> target = (List<?>) object(result.get("target")).get("bounds");
    List<?> item = (List<?>) object(result.get("item")).get("bounds");

    // The target is where the table is now, not where it was before the scrolling.
    assertEquals(List.of(after.x, after.y, after.width, after.height), target);

    // And the item is the cell at its place within that table. Read before the scrolling, the
    // table's bounds
    // put the cell somewhere it never was.
    assertEquals(List.of(after.x + cell.x, after.y + cell.y, cell.width, cell.height), item);
  }

  // A row addressed without a column came back with one cell's bounds.
  @Test
  void aRowAddressedWithNoColumnHasTheBoundsOfTheWholeRow() throws ToolException {
    Rectangle table = stage.get(() -> onScreen(items));
    Rectangle visible = stage.get(items::getVisibleRect);
    Rectangle firstCell = stage.get(() -> items.getCellRect(2, 0, false));

    List<?> row =
        (List<?>)
            object(
                    driver
                        .perform(arguments("action", "select", "query", ITEMS, "row", 2))
                        .get("item"))
                .get("bounds");

    List<?> cell =
        (List<?>)
            object(
                    driver
                        .perform(
                            arguments("action", "select", "query", ITEMS, "row", 2, "column", 0))
                        .get("item"))
                .get("bounds");

    // The row is as wide as the table shows it, from its first cell to its last.
    assertEquals(table.x + visible.x, row.get(0));
    assertEquals(visible.width, row.get(2));

    // With a column it is that cell, which is narrower.
    assertEquals(firstCell.width, cell.get(2));
    assertTrue((int) row.get(2) > (int) cell.get(2), row + " and " + cell);

    // By its content too: a row is a row however it was found.
    List<?> byContent =
        (List<?>)
            object(
                    driver
                        .perform(
                            arguments(
                                "action", "select", "query", ITEMS, "row", map("text", "key-2")))
                        .get("item"))
                .get("bounds");

    assertEquals(row, byContent);
  }

  // Text that real input could not type in time was begun anyway, and the call ran out partway
  // through it.
  @Test
  void textThatRealInputCouldNotTypeInTheCallsTimeIsRefusedBeforeAKeyIsSent() throws ToolException {
    // The canvas takes no text through a model, so typing into it is real input: key by key, 20 ms
    // each here.
    String text = "x".repeat(100);

    Map<?, ?> error =
        assertFails(
            Code.INVALID_ARGUMENT,
            () ->
                driver.perform(
                    arguments(
                        "action", "type", "query", CANVAS, "text", text, "timeout_ms", 1999)));

    assertEquals(2000L, error.get("neededMs"));
    assertTrue(String.valueOf(error.get("message")).contains("at least 2000 ms"), error.toString());
    assertEquals(List.of(), stage.input().sent, "something was sent");

    // With the time it needs, it is typed.
    driver.perform(arguments("action", "type", "query", CANVAS, "text", text, "timeout_ms", 2000));

    assertEquals(List.of("type " + text), stage.input().sent);

    // The longest text there is: over half an hour at a real keyboard's pace, refused at once.
    assertFails(
        Code.INVALID_ARGUMENT,
        () ->
            driver.perform(
                arguments(
                    "action",
                    "type",
                    "query",
                    CANVAS,
                    "text",
                    "x".repeat(100_000),
                    "timeout_ms",
                    120_000)));
  }

  // Looking for the item first expanded a tree node before the click was refused, so the refusal
  // had changed the application.
  @Test
  void aClickRefusedForItsFormIsRefusedBeforeItsItemIsLookedForSoItChangesNothing() {
    assertFalse(stage.get(() -> plant.isExpanded(1)), "this test needs colors to start collapsed");

    // Looking for a tree node that is not there expands the node it would be under, so that it may
    // appear.
    // A click on an item has no component form, which the action alone says. And an item and a
    // point
    // together are refused whatever the item is.
    Map<String, Object> mauve = map("name", "plant");
    List<String> path = List.of("JTree", "colors", "mauve");

    assertFails(
        Code.UNSUPPORTED,
        () ->
            driver.perform(
                arguments(
                    "action",
                    "click",
                    "query",
                    mauve,
                    "path",
                    path,
                    "method",
                    "component",
                    "timeout_ms",
                    400)));
    assertFails(
        Code.UNSUPPORTED,
        () ->
            driver.perform(
                arguments(
                    "action",
                    "double_click",
                    "query",
                    mauve,
                    "path",
                    path,
                    "method",
                    "component")));
    assertFails(
        Code.INVALID_ARGUMENT,
        () ->
            driver.perform(
                arguments(
                    "action",
                    "click",
                    "query",
                    mauve,
                    "path",
                    path,
                    "at",
                    List.of(1, 1),
                    "method",
                    "events")));

    assertFalse(
        stage.get(() -> plant.isExpanded(1)),
        "a click that was refused for its form expanded a node");

    // Asked in a form the tree has, the same item is looked for, and the looking does expand.
    assertFails(
        Code.NOT_FOUND,
        () ->
            driver.perform(
                arguments(
                    "action",
                    "click",
                    "query",
                    mauve,
                    "path",
                    path,
                    "method",
                    "events",
                    "timeout_ms",
                    150)));

    assertTrue(
        stage.get(() -> plant.isExpanded(1)),
        "looking for a node under colors did not expand colors");
  }

  // An argument that does not apply to an action is refused: ignored, the action could land
  // elsewhere than meant.
  @Test
  void anArgumentThatDoesNotApplyToTheActionIsRefusedAndNotIgnored() {
    List<Map<String, Object>> misfits =
        List.of(
            map("action", "type", "query", NAME, "text", "x", "row", 1),
            map("action", "type", "query", NAME, "text", "x", "item", "Started"),
            map("action", "type", "query", NAME, "text", "x", "index", 0),
            map("action", "type", "query", NAME, "text", "x", "path", List.of("JTree")),
            map("action", "type", "query", NAME, "text", "x", "at", List.of(1, 1)),
            map("action", "type", "query", NAME, "text", "x", "button", "left"),
            map("action", "type", "query", NAME, "text", "x", "key", "ENTER"),
            map("action", "press_key", "query", NAME, "key", "ENTER", "row", 1),
            map("action", "press_key", "query", NAME, "key", "ENTER", "column", 1),
            map("action", "press_key", "query", NAME, "key", "ENTER", "text", "x"),
            map("action", "press_key", "query", NAME, "key", "ENTER", "append", true),
            map("action", "click", "query", SAVE, "text", "x"),
            map("action", "click", "query", SAVE, "key", "ENTER"),
            map("action", "select", "query", ITEMS, "row", 1, "at", List.of(1, 1)),
            map("action", "select", "query", ITEMS, "row", 1, "button", "right"),
            map("action", "click", "query", ITEMS, "column", "Value"),
            map("action", "click", "query", ITEMS, "row", 1, "item", "key-1"),
            map("action", "select", "query", map("name", "log"), "item", "Started", "index", 0));

    for (Map<String, Object> call : misfits) {
      assertFails(Code.INVALID_ARGUMENT, () -> driver.perform(new Arguments(call)));
    }

    assertEquals(0, saves.get());
    assertEquals("old", stage.get(name::getText));
  }

  // A click aimed at a target that something else covers would land on what covers it.
  @Test
  void aTargetCoveredByAnotherComponentThatWouldTakeTheClickIsObscured() {
    stage.window(
        "Covered",
        content -> {
          JPanel cover = new JPanel();
          cover.setOpaque(false);
          cover.addMouseListener(new MouseAdapter() {});

          JButton beneath = new JButton("Beneath");

          JPanel layers = new JPanel();
          layers.setLayout(new OverlayLayout(layers));
          layers.add(cover);
          layers.add(beneath);

          content.add(layers);
        });

    Map<String, Object> beneath = map("role", "button", "text", "Beneath");

    assertFails(
        Code.OBSCURED,
        () -> driver.perform(arguments("action", "click", "query", beneath, "method", "events")));
    assertFails(
        Code.OBSCURED, () -> driver.perform(arguments("action", "double_click", "query", beneath)));

    assertEquals(List.of(), stage.input().sent);
  }

  /**
   * The bounds the agent should report for a rectangle within a component: where it is on the
   * stage's screen.
   */
  private List<Integer> onStage(Component component, Rectangle within) {
    return stage.get(() -> {
      Point onStage = SwingUtilities.convertPoint(component, within.getLocation(), window);

      return List.of(
          onStage.x + window.getX(), onStage.y + window.getY(), within.width, within.height);
    });
  }

  /**
   * Adds a row at the top of the table on every turn of the event thread, the way a busy
   * application's table fills. Between any two turns, every row has moved down by one.
   */
  private final class RowsAddedOnEveryTurn implements AutoCloseable {

    /**
     * Far more than any call takes turns, and few enough to stop a test that hangs from filling
     * memory.
     */
    private static final int MOST_ROWS_ADDED = 200_000;

    private final AtomicBoolean adding = new AtomicBoolean(true);
    private int added;

    RowsAddedOnEveryTurn() {
      EventQueue.invokeLater(this::addOne);
    }

    private void addOne() {
      if (adding.get() && added < MOST_ROWS_ADDED) {
        rows.insertRow(0, new Object[] {"new-" + added++, ""});

        EventQueue.invokeLater(this::addOne);
      }
    }

    /** Stops adding rows, and waits until the last one is in. */
    void stop() {
      adding.set(false);
      stage.drain();
    }

    @Override
    public void close() {
      stop();
    }
  }

  /** Where a component is on the stage's pretend screen. Call on the event thread. */
  private static Rectangle onScreen(Component component) {
    Point origin = new Point(0, 0);
    SwingUtilities.convertPointToScreen(origin, component);

    return new Rectangle(origin, component.getSize());
  }

  private static void await(CountDownLatch latch) {
    try {
      assertTrue(latch.await(10, TimeUnit.SECONDS));
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
    }
  }
}
