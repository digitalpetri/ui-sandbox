package com.digitalpetri.swingagent.server;

import static com.digitalpetri.swingagent.ui.Stage.arguments;
import static com.digitalpetri.swingagent.ui.Stage.map;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.digitalpetri.swingagent.plugin.AgentContext;
import com.digitalpetri.swingagent.plugin.AgentPlugin;
import com.digitalpetri.swingagent.plugin.AgentTool;
import com.digitalpetri.swingagent.plugin.AgentToolException;
import com.digitalpetri.swingagent.plugin.ComponentDescriber;
import com.digitalpetri.swingagent.plugin.Description;
import com.digitalpetri.swingagent.server.plugin.PluginHost;
import com.digitalpetri.swingagent.ui.Arguments;
import com.digitalpetri.swingagent.ui.Stage;
import com.digitalpetri.swingagent.ui.SwingDriver;
import com.digitalpetri.swingagent.ui.ToolException;
import com.digitalpetri.swingagent.ui.ToolException.Code;
import java.awt.Dimension;
import java.awt.EventQueue;
import java.awt.FlowLayout;
import java.awt.Rectangle;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;
import javax.swing.JButton;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JList;
import javax.swing.JPanel;
import javax.swing.JPasswordField;
import javax.swing.JScrollPane;
import javax.swing.JTable;
import javax.swing.JTextField;
import javax.swing.Timer;
import javax.swing.table.DefaultTableCellRenderer;
import javax.swing.table.DefaultTableModel;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * The plugin point, with plugins made here: what is taken in and what is refused, a plugin's tool
 * and its bounds, and what a describer says of a component, from the node it becomes to the click
 * on one of its items.
 */
class PluginHostTest {

  /** A component that paints what it shows: to the agent a rectangle, with the role custom. */
  static class Gauge extends JComponent {

    private static final long serialVersionUID = 1L;

    String reading = "42 bar";

    final List<String> pressedAt = new ArrayList<>();

    Gauge() {
      setPreferredSize(new Dimension(120, 40));

      addMouseListener(
          new MouseAdapter() {
            @Override
            public void mousePressed(MouseEvent e) {
              pressedAt.add(e.getX() + "," + e.getY());
            }
          });
    }
  }

  /** A gauge of a kind of its own, for a describer that is more specific. */
  static final class FineGauge extends Gauge {

    private static final long serialVersionUID = 1L;
  }

  /** A text field that draws dots for what it holds, which no part of Swing knows. */
  static final class DotsField extends JTextField {

    private static final long serialVersionUID = 1L;

    DotsField(String text) {
      super(text, 8);
    }
  }

  /** A renderer that paints a mask of its own for the cells of one column. */
  static final class DotsRenderer extends DefaultTableCellRenderer {

    private static final long serialVersionUID = 1L;
  }

  private Stage stage;
  private SwingDriver driver;
  private PluginHost host;

  private Gauge gauge;
  private FineGauge fine;
  private DotsField dots;

  @BeforeEach
  void openStage() {
    stage = Stage.open();

    stage.window(
        "Sample",
        content -> {
          gauge = new Gauge();
          gauge.setName("gauge");

          fine = new FineGauge();
          fine.setName("fine");
          fine.reading = "7 bar";

          dots = new DotsField("hunter2");
          dots.setName("dots");
          dots.setToolTipText("hunter2");

          JPasswordField password = new JPasswordField("hunter2", 8);
          password.setName("password");

          JTable logins =
              new JTable(
                  new DefaultTableModel(
                      new Object[][] {{"ada", "s3cret"}, {"bob", "pa55"}},
                      new Object[] {"User", "Password"}));
          logins.setName("logins");
          logins.getColumnModel().getColumn(1).setCellRenderer(new DotsRenderer());

          JList<String> names = new JList<>(new String[] {"one", "two"});
          names.setName("names");

          content.setLayout(new FlowLayout());
          content.add(gauge);
          content.add(fine);
          content.add(dots);
          content.add(password);
          content.add(new JScrollPane(logins));
          content.add(names);
          content.add(new JButton("Save"));
        });

    driver = stage.driver();
    host = new PluginHost(driver, null, SwingTools.BUILT_IN);
  }

  @AfterEach
  void closeStage() {
    host.close();
    stage.close();
  }

  // A plugin's tool is served under its plugin's id, beside the agent's own and never in place of
  // one.
  @Test
  void aPluginsToolIsServedUnderItsPluginsNameAndTheListSaysThatItChanged() throws ToolException {
    assertEquals(1, host.revision());

    host.takeIn(
        plugin("sample", tool("reading", arguments -> Map.of("reading", gauge.reading))),
        "registered");

    // The list has changed, and says so by its number.
    assertEquals(2, host.revision());
    assertEquals(
        List.of("sample_reading"), host.tools().stream().map(SwingTools.Tool::name).toList());

    SwingTools tools = new SwingTools(driver, host);

    assertEquals(
        List.of(
            "observe",
            "locate",
            "describe",
            "perform",
            "settle",
            "read",
            "screenshot",
            "sample_reading"),
        tools.all().stream().map(SwingTools.Tool::name).toList());

    // It answers what the UI does not show as text anywhere.
    SwingTools.Outcome outcome = tools.call(tools.named("sample_reading"), Map.of());

    assertFalse(outcome.isError(), outcome.text());
    assertEquals("{\"reading\":\"42 bar\"}", outcome.text());

    // Discovery says which plugin it is from.
    Map<?, ?> loaded = (Map<?, ?>) ((List<?>) host.described().get("loaded")).get(0);

    assertEquals("sample", loaded.get("id"));
    assertEquals("1.2", loaded.get("version"));
    assertEquals("registered", loaded.get("from"));
    assertEquals(List.of("sample_reading"), loaded.get("tools"));
  }

  // A plugin that breaks a rule is refused whole: half a plugin served is worse than none.
  @Test
  void aPluginCanNotTakeTheNameOfAToolThatIsServedAndOneThatBreaksARuleIsRefusedWhole()
      throws ToolException {
    SwingTools tools = new SwingTools(driver, host);

    // A tool named as a built-in one is: it is served under its plugin's name, and observe is still
    // observe.
    host.takeIn(plugin("sample", tool("observe", arguments -> Map.of("mine", true))), "registered");

    assertEquals("sample_observe", host.tools().get(0).name());
    assertTrue(tools.call(tools.named("observe"), Map.of()).text().contains("\"windows\""));

    // The same id again, an id that is no id, a tool that is no name, two tools of one name, and a
    // name that
    // two plugins would both come to: each plugin is refused whole.
    host.takeIn(plugin("sample", tool("other", arguments -> Map.of())), "registered");
    host.takeIn(plugin("Observe", tool("x", arguments -> Map.of())), "registered");
    host.takeIn(plugin("", tool("observe", arguments -> Map.of())), "registered");
    host.takeIn(plugin("second", tool("Bad Name", arguments -> Map.of())), "registered");
    host.takeIn(
        plugin("third", tool("twice", arguments -> Map.of()), tool("twice", arguments -> Map.of())),
        "registered");
    host.takeIn(plugin("sample_observe", tool("x", arguments -> Map.of())), "registered");
    host.takeIn(
        plugin("fourth", tool("good", arguments -> Map.of()), new SchemaOfNoObject()),
        "registered");

    // Nothing of any of them is served: not the good tool of a plugin whose other tool was bad.
    assertEquals(
        List.of("sample_observe", "sample_observe_x"),
        host.tools().stream().map(SwingTools.Tool::name).toList());
    assertEquals(
        6, ((List<?>) host.described().get("refused")).size(), host.described().toString());
    assertEquals(2, ((List<?>) host.described().get("loaded")).size());
    assertNull(tools.named("fourth_good"));
  }

  // A plugin's tool answers in the agent's own codes, and whatever else it throws is said to be the
  // plugin's.
  @Test
  void aToolsFailureIsTheCallersInTheAgentsOwnCodesAndWhateverElseItThrowsIsThePluginsFault() {
    host.takeIn(
        plugin(
            "sample",
            tool(
                "refuses",
                arguments -> {
                  throw new AgentToolException("not_found", "no such gauge");
                }),
            tool(
                "invents",
                arguments -> {
                  throw new AgentToolException("exploded", "a code of its own");
                }),
            tool(
                "breaks",
                arguments -> {
                  throw new IllegalStateException("oops");
                }),
            tool("nothing", arguments -> null),
            tool("unwritable", arguments -> Map.of("thread", Thread.currentThread())),
            tool("nan", arguments -> Map.of("value", Double.NaN)),
            tool("huge", arguments -> Map.of("text", "x".repeat(2_100_000)))),
        "registered");

    SwingTools tools = new SwingTools(driver, host);

    assertTrue(
        tools
            .call(tools.named("sample_refuses"), Map.of())
            .text()
            .contains("\"code\":\"not_found\""));
    assertTrue(
        tools
            .call(tools.named("sample_invents"), Map.of())
            .text()
            .contains("\"code\":\"internal\""));
    assertTrue(
        tools
            .call(tools.named("sample_breaks"), Map.of())
            .text()
            .contains("\"code\":\"internal\""));
    assertTrue(tools.call(tools.named("sample_nothing"), Map.of()).isError());

    SwingTools.Outcome unwritable = tools.call(tools.named("sample_unwritable"), Map.of());
    assertTrue(
        unwritable.isError() && unwritable.text().contains("\"code\":\"internal\""),
        unwritable.text());

    SwingTools.Outcome nan = tools.call(tools.named("sample_nan"), Map.of());
    assertTrue(nan.isError() && nan.text().contains("\"code\":\"internal\""), nan.text());

    SwingTools.Outcome huge = tools.call(tools.named("sample_huge"), Map.of());

    assertTrue(
        huge.isError() && huge.text().length() < 2000, "a plugin's answer of any size was sent");

    // And the agent's own tools answer as ever.
    assertFalse(tools.call(tools.named("observe"), Map.of()).isError());
  }

  // A tool that does not return is answered in its time, and nothing runs beside it until it does.
  @Test
  void aToolThatDoesNotReturnIsAnsweredWhenItsTimeIsUpAndKeepsItsTurnUntilItReturns()
      throws Exception {
    CountDownLatch release = new CountDownLatch(1);

    host.takeIn(
        plugin(
            "sample",
            new Tool(
                "hangs",
                100,
                arguments -> {
                  release.await(20, TimeUnit.SECONDS);

                  return Map.of("done", true);
                })),
        "registered");

    SwingTools tools = new SwingTools(driver, host);

    try {
      long began = System.nanoTime();

      SwingTools.Outcome hung = tools.call(tools.named("sample_hangs"), Map.of());

      long tookMs = (System.nanoTime() - began) / 1_000_000;

      // Answered, and no later than its time: with where the tool is, and that it is still there.
      assertTrue(tookMs >= 80 && tookMs < 5000, "the call took " + tookMs + " ms");
      assertTrue(hung.text().contains("\"code\":\"timeout\""), hung.text());
      assertTrue(hung.text().contains("\"started\":true"), hung.text());
      assertTrue(
          hung.text().contains("PluginHostTest"), "stuckAt does not show the tool: " + hung.text());

      // Nothing says what it is in the middle of, so no other tool runs beside it.
      SwingTools.Outcome behind = tools.call(tools.named("observe"), Map.of("timeout_ms", 100));

      assertTrue(behind.text().contains("\"code\":\"edt_timeout\""), behind.text());
      assertTrue(behind.text().contains("never started"), behind.text());
    } finally {
      release.countDown();
    }

    // Once it has returned, the others have their turn again.
    long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);

    while (tools.call(tools.named("observe"), Map.of("timeout_ms", 100)).isError()) {
      assertTrue(System.nanoTime() < deadline, "the turn was never given back");

      Thread.sleep(20);
    }
  }

  // A plugin's work on the event thread is held to the call's time, as the agent's own is.
  @Test
  void aToolGoesToTheEventThreadByTheAgentsOwnBoundedHop() throws Exception {
    AtomicInteger ran = new AtomicInteger();

    Holder<AgentContext> given = new Holder<>();

    host.takeIn(
        new AgentPlugin() {
          @Override
          public String id() {
            return "sample";
          }

          @Override
          public List<AgentTool> tools(AgentContext context) {
            given.value = context;

            return List.of(
                tool(
                    "ref",
                    arguments ->
                        Map.of("ref", context.onEventThread(() -> context.refOf(gauge), 2000))),
                tool(
                    "name",
                    arguments ->
                        Map.of(
                            "name",
                            context.onEventThread(
                                () ->
                                    String.valueOf(
                                        context
                                            .resolve(String.valueOf(arguments.get("ref")))
                                            .getName()),
                                2000))),
                tool(
                    "late",
                    arguments -> Map.of("ran", context.onEventThread(ran::incrementAndGet, 100))));
          }
        },
        "registered");

    SwingTools tools = new SwingTools(driver, host);

    // A component's ref, as the agent's own tools take it, and the component behind a ref.
    String ref =
        tools
            .call(tools.named("sample_ref"), Map.of())
            .text()
            .replaceAll(".*\"ref\":\"(c\\d+)\".*", "$1");

    assertTrue(ref.matches("c\\d+"), ref);
    assertEquals(
        "{\"name\":\"gauge\"}", tools.call(tools.named("sample_name"), Map.of("ref", ref)).text());
    assertEquals(ref, match(driver.locate(arguments("query", map("name", "gauge")))).get("ref"));

    // With the event thread held, the hop gives up when its time is up, and its work never runs.
    CountDownLatch release = new CountDownLatch(1);

    EventQueue.invokeLater(() -> {
      try {
        release.await(20, TimeUnit.SECONDS);
      } catch (InterruptedException e) {
        Thread.currentThread().interrupt();
      }
    });

    try {
      SwingTools.Outcome late = tools.call(tools.named("sample_late"), Map.of());

      assertTrue(late.text().contains("\"code\":\"edt_timeout\""), late.text());
    } finally {
      release.countDown();
    }

    stage.drain();

    assertEquals(0, ran.get(), "work that was cancelled ran all the same");
    assertNotNull(given.value);
  }

  // Two plugins that would speak for one class: which one wins would depend on the order they were
  // found in.
  @Test
  void theMostSpecificDescriberIsAskedAndASecondOneForAClassRefusesItsPlugin()
      throws ToolException {
    host.takeIn(
        describing(
            "sample",
            describer(Gauge.class, shown -> Description.builder().text("a gauge").build()),
            describer(
                FineGauge.class, shown -> Description.builder().text("a fine gauge").build())),
        "registered");

    assertEquals(
        "a gauge", match(driver.locate(arguments("query", map("name", "gauge")))).get("text"));
    assertEquals(
        "a fine gauge", match(driver.locate(arguments("query", map("name", "fine")))).get("text"));

    // Another plugin that would speak for a class that is spoken for: refused whole, its tool too.
    host.takeIn(
        new AgentPlugin() {
          @Override
          public String id() {
            return "other";
          }

          @Override
          public List<AgentTool> tools(AgentContext context) {
            return List.of(tool("fine", arguments -> Map.of()));
          }

          @Override
          public List<ComponentDescriber<?>> describers() {
            return List.of(
                describer(Gauge.class, shown -> Description.builder().text("mine").build()));
          }
        },
        "registered");

    assertEquals(List.of(), host.tools());
    assertEquals(
        "a gauge", match(driver.locate(arguments("query", map("name", "gauge")))).get("text"));
  }

  /** A painted indicator whose state changes at runtime. */
  static final class StateBadge extends JComponent {

    private static final long serialVersionUID = 1L;

    String shown;

    StateBadge(String shown) {
      this.shown = shown;
      setPreferredSize(new Dimension(24, 16));
    }
  }

  /** An unnamed label subclass whose describer gives only a state. */
  static final class StateOnlyLabel extends JLabel {

    private static final long serialVersionUID = 1L;

    StateOnlyLabel() {
      setPreferredSize(new Dimension(16, 16));
    }
  }

  /** An unnamed panel subclass whose describer gives only a state. */
  static final class StateOnlyPanel extends JPanel {

    private static final long serialVersionUID = 1L;

    StateOnlyPanel() {
      add(new JLabel("Inside"));
    }
  }

  /** A label whose describer returns a blank text. */
  static final class BlankTextLabel extends JLabel {

    private static final long serialVersionUID = 1L;

    BlankTextLabel(String text) {
      super(text);
    }
  }

  /** A text field whose describer returns a blank label. */
  static final class BlankLabelField extends JTextField {

    private static final long serialVersionUID = 1L;

    BlankLabelField(String text) {
      super(text, 8);
    }
  }

  /** A text field whose describer adds a state and optionally a text. */
  static final class ValidatedField extends JTextField {

    private static final long serialVersionUID = 1L;

    String describedText;

    ValidatedField(String text) {
      super(text, 12);
    }
  }

  // Removing state from Query.matches or relaxing name ahead of state failed no headless test, and
  // relaxing name ahead of state crowded the named component out of near on a failed wait.
  @Test
  void aDescribersStateIsMatchedWaitedOnAndRelaxedBeforeTheName() throws ToolException {
    StateBadge[] targetRef = new StateBadge[1];

    host.takeIn(
        describing(
            "sample",
            describer(StateBadge.class, badge -> Description.builder().state(badge.shown).build())),
        "registered");

    stage.window(
        "States",
        content -> {
          content.setLayout(new FlowLayout());

          for (int i = 0; i < 5; i++) {
            StateBadge active = new StateBadge("active");
            active.setName("active" + i);
            content.add(active);
          }

          StateBadge pulsing = new StateBadge("amber, pulsing");
          pulsing.setName("pulsing");
          content.add(pulsing);

          StateBadge target = new StateBadge("inactive");
          target.setName("target");
          targetRef[0] = target;
          content.add(target);
        });

    // Exact match, contains match, never against a component with no state, and nth.
    assertEquals(
        1, driver.locate(arguments("query", map("state", "amber, pulsing"))).get("matchCount"));
    assertEquals(0, driver.locate(arguments("query", map("state", "amber"))).get("matchCount"));
    assertEquals(
        1,
        driver
            .locate(arguments("query", map("state", "PULSING", "match", "contains")))
            .get("matchCount"));
    assertEquals(
        0,
        driver
            .locate(arguments("query", map("role", "button", "state", "", "match", "contains")))
            .get("matchCount"));

    Map<String, Object> third = driver.locate(arguments("query", map("state", "active", "nth", 2)));
    assertEquals(5, third.get("matchCount"));
    assertEquals("active2", ((Map<?, ?>) ((List<?>) third.get("matches")).get(0)).get("name"));

    // Five other components hold the wanted state: the named component still comes first in near
    // with its real state, both on a plain locate and on a wait that times out.
    Map<String, Object> missed =
        driver.locate(arguments("query", map("name", "target", "state", "active")));
    List<?> near = (List<?>) missed.get("near");
    Map<?, ?> first = (Map<?, ?>) near.get(0);

    assertEquals("target", first.get("name"));
    assertEquals("inactive", first.get("state"));
    assertEquals("another state", first.get("why"));

    ToolException timedOut =
        failure(() ->
            driver.locate(
                arguments(
                    "query",
                    map("name", "target", "state", "active"),
                    "until",
                    "present",
                    "timeout_ms",
                    100)));
    assertEquals(Code.TIMEOUT, timedOut.code());
    List<?> waitNear = (List<?>) detail(timedOut, "near");
    assertEquals("target", ((Map<?, ?>) waitNear.get(0)).get("name"));
    assertEquals("inactive", ((Map<?, ?>) waitNear.get(0)).get("state"));
    assertEquals("another state", ((Map<?, ?>) waitNear.get(0)).get("why"));

    // A wait sits through a real state change on the event thread.
    Timer flip = new Timer(30, event -> targetRef[0].shown = "active");
    flip.setRepeats(false);
    stage.run(flip::start);

    Map<String, Object> arrived =
        driver.locate(
            arguments(
                "query",
                map("name", "target", "state", "active"),
                "until",
                "present",
                "timeout_ms",
                5000));
    assertEquals("present", arrived.get("until"));
    assertEquals("active", match(arrived).get("state"));
  }

  // Snapshot.isWorthKeeping checked described only for custom, dropping unnamed labels and panels
  // that a describer gave only a state; and blank text, state or label marked a node describedBy
  // even though nothing was taken.
  @Test
  void aComponentDescribedWithOnlyAStateIsKeptAndABlankDescriptionSaysNothing()
      throws ToolException {
    host.takeIn(
        describing(
            "sample",
            describer(
                StateOnlyLabel.class,
                label ->
                    Description.builder()
                        .state("blank".equals(label.getName()) ? "   " : "label-green")
                        .build()),
            describer(
                StateOnlyPanel.class,
                panel -> Description.builder().state("panel-warning").build()),
            describer(BlankTextLabel.class, label -> Description.builder().text("   ").build()),
            describer(BlankLabelField.class, field -> Description.builder().label("   ").build())),
        "registered");

    stage.window(
        "Kept",
        content -> {
          content.setLayout(new FlowLayout());

          // Unnamed label and panel with only a state: kept and locatable by state.
          content.add(new StateOnlyLabel());
          content.add(new StateOnlyPanel());

          // Blank state, text and label: treated as absent.
          StateOnlyLabel blankState = new StateOnlyLabel();
          blankState.setName("blank");
          content.add(blankState);

          BlankTextLabel blankText = new BlankTextLabel("Keep me");
          blankText.setName("blankText");
          content.add(blankText);
          // Unnamed blank-text label with a blank description is not kept.
          content.add(new BlankTextLabel(""));

          content.add(new JLabel("Host:"));
          BlankLabelField blankLabel = new BlankLabelField("localhost");
          blankLabel.setName("blankLabel");
          content.add(blankLabel);
        });

    assertEquals(
        "label", match(driver.locate(arguments("query", map("state", "label-green")))).get("role"));
    assertEquals(
        "panel",
        match(driver.locate(arguments("query", map("state", "panel-warning")))).get("role"));

    Map<?, ?> blankState = match(driver.locate(arguments("query", map("name", "blank"))));
    assertFalse(blankState.containsKey("state"), blankState.toString());
    assertFalse(blankState.containsKey("describedBy"), blankState.toString());

    Map<?, ?> blankText = match(driver.locate(arguments("query", map("name", "blankText"))));
    assertEquals("Keep me", blankText.get("text"));
    assertFalse(blankText.containsKey("describedBy"), blankText.toString());
    assertEquals(
        1,
        driver
            .locate(arguments("query", map("class", BlankTextLabel.class.getName())))
            .get("matchCount"));

    Map<?, ?> blankLabel = match(driver.locate(arguments("query", map("name", "blankLabel"))));
    assertEquals("Host:", blankLabel.get("label"));
    assertFalse(blankLabel.containsKey("describedBy"), blankLabel.toString());
  }

  // Reader checked whether a text component was described at all rather than whether its describer
  // supplied text, turning off paging whenever a describer added only a state.
  @Test
  void aDescriberWithNoTextLeavesReadingATextComponentByPageAlone() throws ToolException {
    ValidatedField[] fieldRef = new ValidatedField[1];

    host.takeIn(
        describing(
            "sample",
            describer(
                ValidatedField.class,
                field -> Description.builder().text(field.describedText).state("invalid").build())),
        "registered");

    stage.window(
        "Form",
        content -> {
          content.setLayout(new FlowLayout());

          ValidatedField field = new ValidatedField("hello world");
          field.setName("validated");
          fieldRef[0] = field;
          content.add(field);
        });

    // State only: paging by offset reads from the component's document.
    Map<String, Object> paged =
        driver.read(arguments("query", map("name", "validated"), "offset", 6));
    assertEquals("world", paged.get("value"));
    assertEquals(6, paged.get("offset"));
    assertEquals(11, paged.get("length"));

    // Blank text from the describer is absent too, so paging still works.
    stage.run(() -> fieldRef[0].describedText = "   ");
    Map<String, Object> blankPaged =
        driver.read(arguments("query", map("name", "validated"), "offset", 6));
    assertEquals("world", blankPaged.get("value"));

    // Real text from the describer replaces the value and does not page.
    stage.run(() -> fieldRef[0].describedText = "override");
    assertEquals(
        "override", driver.read(arguments("query", map("name", "validated"))).get("value"));
    assertEquals(
        Code.INVALID_ARGUMENT,
        failure(() -> driver.read(arguments("query", map("name", "validated"), "offset", 0)))
            .code());
  }

  // The end-to-end run of a plugin's describer: found by what it says, its items read, and a click
  // on one.
  @Test
  void itemsAPluginDescribesAreReadAndActedOnAsAnyOtherItemsAre() throws ToolException {
    host.takeIn(
        describing(
            "sample",
            describer(
                Gauge.class,
                shown ->
                    Description.builder()
                        .item("Trends", new Rectangle(0, 0, 40, 40))
                        .item(
                            Description.Item.of("Alarms", new Rectangle(40, 0, 40, 40))
                                .selected(true))
                        .item(
                            Description.Item.of("Locked", new Rectangle(80, 0, 40, 40))
                                .enabled(false))
                        .item("Alarms", new Rectangle(100, 0, 500, 40))
                        .item("Nowhere", new Rectangle(500, 500, 10, 10))
                        .build())),
        "registered");

    Map<String, Object> target = map("name", "gauge");

    // Read as a list's are: how many, their texts, which is selected.
    Map<String, Object> read = driver.read(arguments("query", target));

    assertEquals(5, read.get("itemCount"));
    assertEquals(List.of("Trends", "Alarms", "Locked", "Alarms", "Nowhere"), read.get("items"));
    assertEquals(List.of(1), read.get("selectedIndices"));

    // One by its text, with its place on the stage: inside the gauge, where the plugin says it is.
    Map<String, Object> trends = driver.read(arguments("query", target, "item", "Trends"));

    assertEquals(0, trends.get("index"));
    assertEquals(true, trends.get("enabled"));

    List<?> place = (List<?>) ((Map<?, ?>) trends.get("item")).get("bounds");
    List<?> whole = (List<?>) ((Map<?, ?>) trends.get("target")).get("bounds");

    assertEquals(whole.get(0), place.get(0));
    assertEquals(40, place.get(2));

    // A click on it lands in its middle, and says where.
    Map<String, Object> clicked =
        driver.perform(
            arguments("action", "click", "query", target, "item", "Trends", "method", "events"));

    assertEquals(List.of("20,20"), stage.get(() -> List.copyOf(gauge.pressedAt)));
    assertEquals(place, ((Map<?, ?>) clicked.get("item")).get("bounds"));
    assertEquals(5, clicked.get("itemCount"));

    // Two items show one text: which is meant is said by position, and held to the count. The
    // failure says
    // that it was the item that fitted two, and not the target.
    ToolException twoOfOneText =
        failure(() ->
            driver.perform(
                arguments(
                    "action", "click", "query", target, "item", "Alarms", "method", "events")));

    assertEquals(Code.AMBIGUOUS, twoOfOneText.code());
    assertEquals("item", detail(twoOfOneText, "part"));

    driver.perform(
        arguments(
            "action", "click", "query", target, "index", 3, "itemCount", 5, "method", "events"));

    // The fourth lies half outside the gauge: it is cut to the gauge, and the click lands in what
    // is left.
    assertEquals(List.of("20,20", "110,20"), stage.get(() -> List.copyOf(gauge.pressedAt)));

    assertEquals(
        "ambiguous",
        failure(() ->
                driver.perform(
                    arguments(
                        "action",
                        "click",
                        "query",
                        target,
                        "index",
                        3,
                        "itemCount",
                        4,
                        "method",
                        "events")))
            .code()
            .wire());

    // An item that is not enabled, one that lies outside its component, and choosing with no model
    // to choose
    // through: each refused, with nothing pressed.
    assertEquals(
        Code.DISABLED,
        failure(() ->
                driver.perform(
                    arguments(
                        "action", "click", "query", target, "item", "Locked", "method", "events")))
            .code());
    assertEquals(
        Code.NOT_SHOWING,
        failure(() ->
                driver.perform(
                    arguments(
                        "action", "click", "query", target, "item", "Nowhere", "method", "events")))
            .code());

    ToolException noModel =
        failure(
            () -> driver.perform(arguments("action", "select", "query", target, "item", "Trends")));

    assertEquals(Code.UNSUPPORTED, noModel.code());
    assertEquals("action", detail(noModel, "about"));
    assertEquals(2, stage.get(() -> gauge.pressedAt.size()));

    // Nothing of one that lies outside is on the stage, and a read of it says so by saying no
    // place.
    assertFalse(driver.read(arguments("query", target, "item", "Nowhere")).containsKey("item"));
  }

  // A describer's mistake is that component's, and must not fail the rest of the snapshot.
  @Test
  void whatADescriberSaysWrongIsRefusedForThatComponentAndSaidInItsNode() throws ToolException {
    List<Description.Item> many = new ArrayList<>();

    for (int i = 0; i < 1001; i++) {
      many.add(Description.Item.of("item " + i, new Rectangle(0, 0, 10, 10)));
    }

    host.takeIn(
        describing(
            "sample",
            describer(
                Gauge.class,
                shown -> {
                  Description.Builder said = Description.builder().text("taken");

                  if (shown instanceof FineGauge) {
                    many.forEach(said::item);
                  } else {
                    said.role("dial");
                  }

                  return said.build();
                }),
            describer(
                JList.class,
                shown -> Description.builder().item("mine", new Rectangle(0, 0, 10, 10)).build())),
        "registered");

    // A role that is no role, more items than are taken, and items for a list that has its own.
    Map<?, ?> wrongRole = match(driver.locate(arguments("query", map("name", "gauge"))));
    Map<?, ?> tooMany = match(driver.locate(arguments("query", map("name", "fine"))));
    Map<?, ?> hasItsOwn = match(driver.locate(arguments("query", map("name", "names"))));

    assertEquals("custom", wrongRole.get("role"));
    assertFalse(wrongRole.containsKey("text"), "half of a description was taken");
    assertTrue(
        String.valueOf(wrongRole.get("error")).contains("plugin sample"), wrongRole.toString());
    assertTrue(String.valueOf(tooMany.get("error")).contains("1001 items"), tooMany.toString());
    assertTrue(
        String.valueOf(hasItsOwn.get("error")).contains("has its own"), hasItsOwn.toString());

    // The list is the list it was.
    assertEquals(
        List.of("one", "two"), driver.read(arguments("query", map("name", "names"))).get("items"));
  }

  // A plugin may hide more, never less: a password field is masked whatever a describer says.
  @Test
  void aDescriberCanAddAMaskAndNeverLiftOne() throws ToolException {
    AtomicInteger askedOfPassword = new AtomicInteger();

    host.takeIn(
        describing(
            "sample",
            describer(
                DotsField.class,
                shown ->
                    Description.builder()
                        .masked(true)
                        .text("and nothing else of it")
                        .state("and nothing else of its state")
                        .label("ignored")
                        .build()),
            describer(
                JPasswordField.class,
                shown -> {
                  askedOfPassword.incrementAndGet();

                  return Description.builder().text("hunter2").build();
                }),
            describer(DotsRenderer.class, shown -> Description.builder().masked(true).build())),
        "registered");

    // A field that draws its own dots: masked, with no length, and neither its text nor the
    // describer's.
    Map<?, ?> field = match(driver.locate(arguments("query", map("name", "dots"))));

    assertEquals(Map.of("masked", true), field.get("text"));
    assertFalse(field.toString().contains("hunter2") || field.toString().contains("nothing else"));
    assertEquals(
        Map.of("masked", true), driver.read(arguments("query", map("name", "dots"))).get("value"));
    assertEquals(0, driver.locate(arguments("query", map("text", "hunter2"))).get("matchCount"));
    assertEquals(0, driver.locate(arguments("query", map("label", "hunter2"))).get("matchCount"));
    assertEquals(
        0,
        driver
            .locate(arguments("query", map("state", "and nothing else of its state")))
            .get("matchCount"));

    // A password field is masked by the agent, and its describer is not even asked.
    Map<?, ?> password = match(driver.locate(arguments("query", map("name", "password"))));

    assertEquals(Map.of("masked", true, "length", 7), password.get("text"));
    assertEquals(0, askedOfPassword.get());

    // A cell whose renderer paints a mask of its own: the plugin says so of the renderer's
    // component.
    Map<String, Object> logins = driver.read(arguments("query", map("name", "logins")));

    assertEquals(
        List.of(List.of("ada", Map.of("masked", true)), List.of("bob", Map.of("masked", true))),
        logins.get("rows"));
    assertFalse(logins.toString().contains("s3cret"));
    assertEquals(
        Map.of("masked", true),
        driver.read(arguments("query", map("name", "logins"), "row", 0, "column", 1)).get("value"));
  }

  // A describer that throws fails its component's node, not the call.
  @Test
  void aDescriberThatThrowsStaysOnAndTheNodeSaysWhatItThrew() throws ToolException {
    AtomicInteger calls = new AtomicInteger();

    host.takeIn(
        describing(
            "sample",
            describer(
                Gauge.class,
                shown -> {
                  if (calls.incrementAndGet() == 1) {
                    throw new IllegalStateException("not ready");
                  }

                  return Description.builder().text("ready").build();
                })),
        "registered");

    // One look: asked of the gauge first, which throws, and then of the fine gauge, which answers.
    Map<String, Object> seen =
        driver.locate(arguments("query", map("class", Gauge.class.getName())));

    Map<?, ?> first = (Map<?, ?>) ((List<?>) seen.get("matches")).get(0);
    Map<?, ?> second = (Map<?, ?>) ((List<?>) seen.get("matches")).get(1);

    assertTrue(String.valueOf(first.get("error")).contains("plugin sample"), first.toString());
    assertTrue(String.valueOf(first.get("error")).contains("not ready"), first.toString());
    assertFalse(first.containsKey("text"));
    assertEquals("ready", second.get("text"));

    // It is asked again at the next look, and discovery counts what it threw.
    assertEquals(
        "ready", match(driver.locate(arguments("query", map("name", "gauge")))).get("text"));

    Map<?, ?> speaker = speaker(0);

    assertEquals(1, speaker.get("throws"));
    assertFalse(speaker.containsKey("off"));
  }

  // A describer runs on the event thread: a slow one is switched off, and a mask it gave stays.
  @Test
  void aSlowDescriberIsCountedAndAVerySlowOneIsSwitchedOffAndItsNodesSayWhy() throws ToolException {
    host.close();
    host =
        new PluginHost(
            driver,
            null,
            SwingTools.BUILT_IN,
            PluginHost.LOOK_EVERY_NANOS,
            TimeUnit.MILLISECONDS.toNanos(20),
            TimeUnit.MILLISECONDS.toNanos(120),
            TimeUnit.MILLISECONDS.toNanos(400));

    AtomicInteger delayMs = new AtomicInteger(35);

    host.takeIn(
        describing(
            "sample",
            describer(
                Gauge.class,
                shown -> {
                  pause(shown instanceof FineGauge ? 0 : delayMs.get());

                  return Description.builder().text("slowly").build();
                }),
            describer(
                DotsField.class,
                shown -> {
                  pause(delayMs.get() > 100 ? delayMs.get() : 0);

                  return Description.builder().masked(true).build();
                })),
        "registered");

    // Slow, and no more than that: counted, with how long the slowest took, and still asked.
    assertEquals(
        "slowly", match(driver.locate(arguments("query", map("name", "gauge")))).get("text"));

    Map<?, ?> slow = speaker(0);

    assertEquals(1, slow.get("slow"));
    assertTrue(((Number) slow.get("slowestMs")).longValue() >= 30, slow.toString());
    assertFalse(slow.containsKey("off"));

    // Over the limit for one call: switched off, for good.
    delayMs.set(160);

    driver.locate(arguments("query", map("name", "gauge"), "timeout_ms", 20_000));

    delayMs.set(0);

    Map<?, ?> off = match(driver.locate(arguments("query", map("name", "gauge"))));

    assertFalse(off.containsKey("text"), off.toString());
    assertFalse(off.containsKey("describedBy"));
    assertEquals("sample", ((Map<?, ?>) off.get("describer")).get("plugin"));
    assertTrue(
        String.valueOf(((Map<?, ?>) off.get("describer")).get("off")).contains("took"),
        off.toString());
    assertTrue(String.valueOf(speaker(0).get("off")).contains("took"));

    // The describer that masked the field went off the same way. What the field holds is kept back:
    // nobody
    // can now say that it is not masked.
    Map<?, ?> field = match(driver.locate(arguments("query", map("name", "dots"))));

    assertFalse(field.toString().contains("hunter2"), field.toString());
    assertFalse(
        driver.read(arguments("query", map("name", "dots"))).toString().contains("hunter2"));
    assertEquals(0, driver.locate(arguments("query", map("text", "hunter2"))).get("matchCount"));
  }

  // A describer that holds a call past its time is switched off for good, and the caller told where
  // the thread is kept.
  @Test
  void aDescriberThatHoldsACallPastItsTimeIsSwitchedOff() throws Exception {
    CountDownLatch release = new CountDownLatch(1);

    host.takeIn(
        describing(
            "sample",
            describer(
                FineGauge.class,
                shown -> {
                  try {
                    release.await(20, TimeUnit.SECONDS);
                  } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                  }

                  return Description.builder().text("at last").build();
                })),
        "registered");

    try {
      ToolException ranOut =
          failure(() -> driver.locate(arguments("query", map("name", "fine"), "timeout_ms", 100)));

      // The caller is answered in its time, and told where the event thread is kept: in the
      // describer.
      assertEquals(Code.EDT_TIMEOUT, ranOut.code());
      assertTrue(
          String.valueOf(detail(ranOut, "stuckAt")).contains("PluginHostTest"),
          ranOut.toJson().toString());
    } finally {
      release.countDown();
    }

    stage.drain();

    assertTrue(String.valueOf(speaker(0).get("off")).contains("ran out"), speaker(0).toString());
    assertFalse(match(driver.locate(arguments("query", map("name", "fine")))).containsKey("text"));
  }

  // A tool's thread carried the launcher's class loader, and a library the tool used found nothing
  // of the plugin's.
  @Test
  void aToolsThreadCarriesTheLoaderOfThePluginsOwnClassWhileTheToolRuns() throws Exception {
    // The plugin's class a second time, from a class loader of its own, as a module of an
    // application has it:
    // a loader that is neither the one the event thread carries nor anything the agent could guess.
    ClassLoader own =
        new OwnLoader(PluginHostTest.class.getClassLoader(), CarriedPlugin.class.getName());

    AgentPlugin plugin =
        (AgentPlugin)
            own.loadClass(CarriedPlugin.class.getName()).getDeclaredConstructor().newInstance();

    assertSame(own, plugin.getClass().getClassLoader());

    host.takeIn(plugin, "registered");

    SwingTools tools = new SwingTools(driver, host);
    SwingTools.Outcome outcome = tools.call(tools.named("carried_loader"), Map.of());

    // What a library the tool uses looks through is the plugin's own loader, for the length of the
    // call.
    assertFalse(outcome.isError(), outcome.text());
    assertEquals("{\"own\":true}", outcome.text());
  }

  /**
   * A class loader that makes the classes of one name itself, from the bytes its parent has for
   * them.
   */
  private static final class OwnLoader extends ClassLoader {

    private final String prefix;

    OwnLoader(ClassLoader parent, String prefix) {
      super(parent);

      this.prefix = prefix;
    }

    @Override
    protected Class<?> loadClass(String name, boolean resolve) throws ClassNotFoundException {
      if (!name.startsWith(prefix)) {
        return super.loadClass(name, resolve);
      }

      synchronized (getClassLoadingLock(name)) {
        Class<?> loaded = findLoadedClass(name);

        if (loaded == null) {
          try (java.io.InputStream bytes =
              getParent().getResourceAsStream(name.replace('.', '/') + ".class")) {

            if (bytes == null) {
              throw new ClassNotFoundException(name);
            }

            byte[] all = bytes.readAllBytes();

            loaded = defineClass(name, all, 0, all.length);
          } catch (java.io.IOException e) {
            throw new ClassNotFoundException(name, e);
          }
        }

        return loaded;
      }
    }
  }

  // The agent took the event thread's loader when it started, which a launcher's own made the wrong
  // parent for plugins.
  @Test
  void theApplicationsLoaderIsTheOneItNamesToSwingThenItsFirstWindowsThenTheSystems() {
    ClassLoader named = new java.net.URLClassLoader(new java.net.URL[0]);
    ClassLoader ofTheWindow = new java.net.URLClassLoader(new java.net.URL[0]);
    ClassLoader system = ClassLoader.getSystemClassLoader();

    // What the application told Swing wins: an application whose classes are in a loader of its own
    // says so.
    assertEquals(named, PluginHost.applicationsLoader(named, ofTheWindow, system));

    // Else the loader the class of its first showing window comes from.
    assertEquals(ofTheWindow, PluginHost.applicationsLoader(null, ofTheWindow, system));
    assertEquals(ofTheWindow, PluginHost.applicationsLoader("no loader", ofTheWindow, system));

    // A window of the JDK's own class says nothing of the application, and then it is the system's.
    assertEquals(system, PluginHost.applicationsLoader(null, null, system));
    assertEquals(
        system, PluginHost.applicationsLoader(null, ClassLoader.getPlatformClassLoader(), system));
  }

  // What the tests are made of.

  /**
   * A tool by its name and what it does, with a description and a schema as a plugin's has them.
   */
  private static AgentTool tool(String name, Work work) {
    return new Tool(name, 5000, work);
  }

  @FunctionalInterface
  private interface Work {
    Map<String, Object> call(Map<String, Object> arguments) throws Exception;
  }

  private record Tool(String name, long timeoutMillis, Work work) implements AgentTool {

    @Override
    public String description() {
      return "A tool of a test's.";
    }

    @Override
    public Map<String, Object> inputSchema() {
      return Map.of("type", "object");
    }

    @Override
    public boolean readOnly() {
      return true;
    }

    @Override
    public Map<String, Object> call(Map<String, Object> arguments) throws AgentToolException {
      try {
        return work.call(arguments);
      } catch (AgentToolException | RuntimeException e) {
        throw e;
      } catch (Exception e) {
        throw new IllegalStateException(e);
      }
    }
  }

  /** A tool whose schema is no object's: a rule broken, which refuses its whole plugin. */
  private static final class SchemaOfNoObject implements AgentTool {

    @Override
    public String name() {
      return "bad";
    }

    @Override
    public String description() {
      return "A tool whose schema is a string's.";
    }

    @Override
    public Map<String, Object> inputSchema() {
      return Map.of("type", "string");
    }

    @Override
    public boolean readOnly() {
      return true;
    }

    @Override
    public Map<String, Object> call(Map<String, Object> arguments) {
      return Map.of();
    }
  }

  private static AgentPlugin plugin(String id, AgentTool... tools) {
    return new AgentPlugin() {
      @Override
      public String id() {
        return id;
      }

      @Override
      public String version() {
        return "1.2";
      }

      @Override
      public List<AgentTool> tools(AgentContext context) {
        return java.util.Arrays.asList(tools);
      }
    };
  }

  private static AgentPlugin describing(String id, ComponentDescriber<?>... describers) {
    return new AgentPlugin() {
      @Override
      public String id() {
        return id;
      }

      @Override
      public List<ComponentDescriber<?>> describers() {
        return List.of(describers);
      }
    };
  }

  private static <C extends java.awt.Component> ComponentDescriber<C> describer(
      Class<C> type, Function<C, Description> says) {

    return new ComponentDescriber<>() {
      @Override
      public Class<C> type() {
        return type;
      }

      @Override
      public Description describe(C component) {
        return says.apply(component);
      }
    };
  }

  private Map<?, ?> speaker(int index) {
    Map<?, ?> loaded = (Map<?, ?>) ((List<?>) host.described().get("loaded")).get(0);

    return (Map<?, ?>) ((List<?>) loaded.get("describes")).get(index);
  }

  private static Map<?, ?> match(Map<String, Object> located) {
    assertEquals(1, located.get("matchCount"), located.toString());

    return (Map<?, ?>) ((List<?>) located.get("matches")).get(0);
  }

  @FunctionalInterface
  private interface Call {
    Object run() throws ToolException;
  }

  private static ToolException failure(Call call) {
    return assertThrows(ToolException.class, call::run);
  }

  /** One field of a failure, as a caller is sent it. */
  private static Object detail(ToolException failure, String field) {
    return ((Map<?, ?>) failure.toJson().get("error")).get(field);
  }

  private static void pause(int millis) {
    if (millis <= 0) {
      return;
    }

    try {
      Thread.sleep(millis);
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
    }
  }

  private static final class Holder<T> {
    T value;
  }

  @SuppressWarnings("unused")
  private static Arguments none() {
    return arguments();
  }
}
