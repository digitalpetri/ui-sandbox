package com.digitalpetri.swingagent.ui;

import static com.digitalpetri.swingagent.ui.Failures.assertFails;
import static com.digitalpetri.swingagent.ui.Results.each;
import static com.digitalpetri.swingagent.ui.Results.flatten;
import static com.digitalpetri.swingagent.ui.Results.named;
import static com.digitalpetri.swingagent.ui.Results.object;
import static com.digitalpetri.swingagent.ui.Stage.arguments;
import static com.digitalpetri.swingagent.ui.Stage.map;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.digitalpetri.swingagent.ui.ToolException.Code;
import java.awt.BorderLayout;
import java.awt.FlowLayout;
import java.util.List;
import java.util.Map;
import javax.swing.JButton;
import javax.swing.JLabel;
import javax.swing.JPasswordField;
import javax.swing.JScrollPane;
import javax.swing.JTable;
import javax.swing.JTextField;
import javax.swing.table.DefaultTableCellRenderer;
import javax.swing.table.DefaultTableModel;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

/**
 * What {@code observe} reports of a UI: what the snapshot keeps, what it drops, and what it never
 * tells.
 */
class SnapshotTest {

  private Stage stage;

  @BeforeEach
  void openStage() {
    stage = Stage.open();
  }

  @AfterEach
  void closeStage() {
    stage.close();
  }

  // A snapshot is bounded in nodes, and one that stops there says so rather than passing for the
  // whole UI.
  @Test
  void stopsAtTheNodeBudgetAndSaysSo() throws ToolException {
    stage.window(
        "Sample",
        content -> {
          content.setLayout(new FlowLayout());

          for (int i = 0; i < 10; i++) {
            content.add(new JButton("Button " + i));
          }
        });

    Map<String, Object> cut = stage.driver().observe(arguments("max_nodes", 4));

    assertEquals(4, cut.get("nodeCount"));
    assertEquals(true, cut.get("truncated"));
    assertEquals(4, flatten(cut.get("windows")).size());

    assertNull(stage.driver().observe(arguments()).get("truncated"));
  }

  // A node reported a tooltip only where it had no text, and so lost what a tooltip says beside a
  // text, such as the detail of a fault. A tooltip names a component only where it has no text
  // (QueryTest), but is reported wherever it says what neither the text nor the accessible name
  // already says.
  @Test
  void aTooltipIsReportedUnlessItRepeatsTheTextOrAccessibleName() throws ToolException {
    stage.window(
        "Sample",
        content -> {
          content.setLayout(new FlowLayout());

          JButton save = new JButton("Save");
          save.setName("save");
          save.setToolTipText("Saves the file");

          JButton open = new JButton("Open");
          open.setName("open");
          open.setToolTipText("Open");

          JButton iconSame = new JButton();
          iconSame.setName("iconSame");
          iconSame.getAccessibleContext().setAccessibleName("Refresh");
          iconSame.setToolTipText("Refresh");

          JButton iconMore = new JButton();
          iconMore.setName("iconMore");
          iconMore.getAccessibleContext().setAccessibleName("Connect");
          iconMore.setToolTipText("Connect to server");

          content.add(save);
          content.add(open);
          content.add(iconSame);
          content.add(iconMore);
        });

    List<Map<String, Object>> nodes = flatten(stage.driver().observe(arguments()).get("windows"));

    assertEquals("Saves the file", named(nodes, "save").get("tooltip"));
    assertFalse(named(nodes, "open").containsKey("tooltip"));
    assertEquals("Refresh", named(nodes, "iconSame").get("accessibleName"));
    assertFalse(named(nodes, "iconSame").containsKey("tooltip"));
    assertEquals("Connect", named(nodes, "iconMore").get("accessibleName"));
    assertEquals("Connect to server", named(nodes, "iconMore").get("tooltip"));
  }

  /** What a component of an application's may throw when it is asked about itself. */
  static List<Throwable> whatAComponentMayThrow() {
    return List.of(new IllegalStateException("it can't say"), new AssertionError("it can't say"));
  }

  // A showing button whose tooltip threw an AssertionError made every tool answer internal, for
  // every other component too.
  @ParameterizedTest
  @MethodSource("whatAComponentMayThrow")
  void whateverAComponentThrowsIsItsOwnFaultAndEveryToolGoesOnForTheRest(Throwable thrown)
      throws ToolException {
    boolean[] broken = {false};

    stage.window(
        "Sample",
        content -> {
          // A button that throws when asked for its tooltip.
          JButton failing =
              new JButton("Failing") {
                private static final long serialVersionUID = 1L;

                @Override
                public String getToolTipText() {
                  if (broken[0]) {
                    throw sneaky(thrown);
                  }

                  return super.getToolTipText();
                }
              };
          failing.setName("failing");

          JLabel shown = new JLabel("shown");
          shown.setName("shown");

          content.setLayout(new FlowLayout());
          content.add(new JButton("Before"));
          content.add(failing);
          content.add(new JButton("After"));
          content.add(shown);
        });

    stage.run(() -> broken[0] = true);

    SwingDriver driver = stage.driver();

    // observe: the rest is there, and the component that failed says what it threw.
    List<Map<String, Object>> nodes = flatten(driver.observe(arguments()).get("windows"));

    assertEquals(
        List.of("Sample", "Before", "Failing", "After", "shown"),
        each(nodes, "text").stream().filter(t -> t != null).toList());

    Map<String, Object> failing = named(nodes, "failing");

    assertEquals("button", failing.get("role"));
    assertEquals("tooltip: " + thrown, failing.get("error"));

    // And each of the other six tools, for the other components and for that one.
    assertEquals(3, driver.locate(arguments("query", map("role", "button"))).get("matchCount"));
    assertEquals(
        "After",
        object(driver.describe(arguments("query", map("text", "After"))).get("node")).get("text"));
    assertEquals(
        "tooltip: " + thrown,
        object(driver.describe(arguments("query", map("name", "failing"))).get("node"))
            .get("error"));
    assertEquals("shown", driver.read(arguments("query", map("name", "shown"))).get("value"));
    assertEquals(
        "component",
        driver.perform(arguments("action", "click", "query", map("text", "After"))).get("method"));
    assertEquals(true, driver.settle(arguments("quiet_ms", 10)).get("settled"));
    assertEquals(
        "component",
        driver.screenshot(arguments("query", map("text", "Before"))).description().get("method"));
  }

  // Catching a component's Error must not swallow the JVM's own distress, such as a stack overflow.
  @Test
  void whatTheJvmItselfThrowsIsNoComponentsFaultAndIsLeftToTheCall() {
    boolean[] broken = {false};

    stage.window(
        "Sample",
        content -> {
          JButton deep =
              new JButton("Deep") {
                private static final long serialVersionUID = 1L;

                @Override
                public String getToolTipText() {
                  if (broken[0]) {
                    // Out of stack, as a component that asks itself for ever would be.
                    throw new StackOverflowError();
                  }

                  return super.getToolTipText();
                }
              };

          content.setLayout(new FlowLayout());
          content.add(deep);
        });

    stage.run(() -> broken[0] = true);

    // Nothing more can be asked of a JVM in distress. The call says so as a whole, and is still
    // answered.
    Map<?, ?> error = assertFails(Code.INTERNAL, () -> stage.driver().observe(arguments()));

    assertTrue(
        String.valueOf(error.get("message")).contains("StackOverflowError"), error.toString());
  }

  /** Throws anything from where nothing is declared. */
  @SuppressWarnings("unchecked")
  private static <T extends Throwable> RuntimeException sneaky(Throwable thrown) throws T {
    throw (T) thrown;
  }

  // What the screen masks, whichever component draws it, is reported as masked and is never the
  // text. Nor is it the tooltip: a field that shows its value on hover gave it away there, in the
  // node and to a query by label.
  @Test
  void whatTheScreenMasksIsReportedAsMaskedAndNeverAsText() throws ToolException {
    stage.window(
        "Sign In",
        content -> {
          JPasswordField password = new JPasswordField("hunter2", 12);
          password.setName("password");
          password.setToolTipText("hunter2");

          JTextField user = new JTextField("operator", 12);
          user.setName("user");

          content.setLayout(new FlowLayout());
          content.add(user);
          content.add(password);
        });

    List<Map<String, Object>> nodes = flatten(stage.driver().observe(arguments()).get("windows"));
    Map<String, Object> password = named(nodes, "password");

    // Where the text would be, the node says that it is masked and how long it is.
    assertEquals("passwordfield", password.get("role"));
    assertEquals(map("masked", true, "length", 7), password.get("text"));

    // read masks the password value the same way.
    Map<String, Object> read = stage.driver().read(arguments("query", map("name", "password")));
    assertEquals(map("masked", true, "length", 7), read.get("value"));
    assertFalse(read.toString().contains("hunter2"));

    assertEquals("operator", named(nodes, "user").get("text"));

    assertFalse(stage.driver().observe(arguments()).toString().contains("hunter2"));
    assertEquals(
        0, stage.driver().locate(arguments("query", map("label", "hunter2"))).get("matchCount"));
  }

  // A table cell drawn by a password field gave its value away through read, a search, or a row
  // found by content.
  @Test
  void aCellDrawnByAPasswordFieldIsMaskedWhereverTheTableIsReported() throws ToolException {
    stage.window(
        "Sign In",
        content -> {
          JTable logins =
              new JTable(
                  new DefaultTableModel(
                      new Object[][] {{"operator", "hunter2"}, {"admin", "s3cret!"}},
                      new Object[] {"User", "Password"}));
          logins.setName("logins");

          JPasswordField masking = new JPasswordField();
          masking.setBorder(null);

          logins
              .getColumnModel()
              .getColumn(1)
              .setCellRenderer((table, value, selected, focused, row, column) -> {
                masking.setText(String.valueOf(value));

                return masking;
              });

          logins.getColumnModel().getColumn(0).setCellRenderer(new DefaultTableCellRenderer());

          content.setLayout(new BorderLayout());
          content.add(new JScrollPane(logins));
        });

    Map<String, Object> masked7 = map("masked", true, "length", 7);

    Map<String, Object> table =
        named(flatten(stage.driver().observe(arguments()).get("windows")), "logins");

    assertEquals(
        List.of(List.of("operator", masked7), List.of("admin", masked7)), table.get("rows"));

    // read: a page, and one cell.
    Map<String, Object> page = stage.driver().read(arguments("query", map("name", "logins")));

    assertEquals(
        List.of(List.of("operator", masked7), List.of("admin", masked7)), page.get("rows"));

    Map<String, Object> cell =
        stage
            .driver()
            .read(arguments("query", map("name", "logins"), "row", 0, "column", "Password"));

    assertEquals(masked7, cell.get("value"));

    // No tool finds anything by what is masked: not an item, and not a row by its content.
    Map<String, Object> logins = map("name", "logins");

    Failures.assertFails(
        ToolException.Code.NOT_FOUND,
        () -> stage.driver().read(arguments("query", logins, "item", "hunter2")));

    Failures.assertFails(
        ToolException.Code.NOT_FOUND,
        () ->
            stage
                .driver()
                .read(
                    arguments(
                        "query", logins, "row", map("column", "Password", "text", "hunter2"))));

    // The row is still found by what is not masked, and the result does not give the masked cell
    // away.
    Map<String, Object> selected =
        stage
            .driver()
            .perform(
                arguments(
                    "action",
                    "select",
                    "query",
                    logins,
                    "row",
                    map("text", "operator"),
                    "column",
                    "Password"));

    assertEquals(masked7, object(selected.get("item")).get("text"));
    assertFalse(selected.toString().contains("hunter2"));
    assertFalse(page.toString().contains("hunter2") || table.toString().contains("s3cret"));
  }

  // Some toolkits make their toolbars of toggle buttons of their own: a button of a class of its
  // own, no JToggleButton, with a model of its own, that says it is a toggle by its accessible
  // role. Its state was not read, so no check could say whether it was on. Here a button made as
  // such a toolkit makes one. Its role stays button, which callers find it by.
  @Test
  void aButtonThatSaysItIsAToggleSaysWhetherItIsOn() throws ToolException {
    stage.window(
        "Editor",
        content -> {
          content.setLayout(new FlowLayout());

          JButton preview = new ToggleOfItsOwn("Preview");
          preview.setName("editor.Toolbar.Preview");
          preview.setSelected(true);

          JButton save = new JButton("Save");
          save.setName("save");

          content.add(preview);
          content.add(save);
        });

    Map<String, Object> preview =
        object(
            stage
                .driver()
                .describe(arguments("query", map("name", "editor.Toolbar.Preview")))
                .get("node"));

    assertEquals("button", preview.get("role"));
    assertEquals(true, preview.get("selected"));

    Map<String, Object> save =
        object(stage.driver().describe(arguments("query", map("name", "save"))).get("node"));

    assertNull(save.get("selected"));
  }

  // Asking a button whether it says it toggles asks for its accessible context, which an
  // application's own button can fail to give. That failure was taken for the button's state, so
  // its enabled() was refused though the button's state had been read before the question was
  // asked. A button that can't say its role is no toggle, and the rest of its state reads.
  @Test
  void aButtonWhoseAccessibleContextFailsIsNoToggleAndItsStateReads() throws ToolException {
    stage.window(
        "Editor",
        content -> {
          content.setLayout(new FlowLayout());

          JButton broken =
              new JButton("Broken") {
                @Override
                public javax.accessibility.AccessibleContext getAccessibleContext() {
                  throw new IllegalStateException("no accessible context today");
                }
              };
          broken.setName("broken");
          broken.setEnabled(false);

          content.add(broken);
        });

    Map<String, Object> broken =
        object(stage.driver().describe(arguments("query", map("name", "broken"))).get("node"));

    assertEquals(false, broken.get("enabled"));
    assertNull(broken.get("selected"));
    assertNull(broken.get("error"));
  }

  // A toolkit's toggle split button says it is a toggle, and is a menu: its isSelected() is whether
  // its menu is open, and its toggle's state is a method of the toolkit's own. Read as a toggle, a
  // split toggle that is on read "not checked". It is given no state, so a check of it is refused.
  @Test
  void aMenuThatSaysItIsAToggleIsGivenNoState() throws ToolException {
    stage.window(
        "Editor",
        content -> {
          content.setLayout(new FlowLayout());

          javax.swing.JMenuBar bar = new javax.swing.JMenuBar();
          javax.swing.JMenu split =
              new javax.swing.JMenu("Split") {
                @Override
                public javax.accessibility.AccessibleContext getAccessibleContext() {
                  if (accessibleContext == null) {
                    accessibleContext =
                        new AccessibleJMenu() {
                          @Override
                          public javax.accessibility.AccessibleRole getAccessibleRole() {
                            return javax.accessibility.AccessibleRole.TOGGLE_BUTTON;
                          }
                        };
                  }

                  return accessibleContext;
                }
              };
          split.setName("split");

          bar.add(split);
          content.add(bar);
        });

    Map<String, Object> split =
        object(stage.driver().describe(arguments("query", map("name", "split"))).get("node"));

    assertNull(split.get("selected"));
  }

  /**
   * A button made as such a toolkit's toggle button is: a model of its own, and a toggle's
   * accessible role.
   */
  private static final class ToggleOfItsOwn extends JButton {

    ToggleOfItsOwn(String text) {
      super(text);

      setModel(new javax.swing.DefaultButtonModel());
    }

    @Override
    public javax.accessibility.AccessibleContext getAccessibleContext() {
      if (accessibleContext == null) {
        accessibleContext =
            new AccessibleJButton() {
              @Override
              public javax.accessibility.AccessibleRole getAccessibleRole() {
                return javax.accessibility.AccessibleRole.TOGGLE_BUTTON;
              }
            };
      }

      return accessibleContext;
    }
  }
}
