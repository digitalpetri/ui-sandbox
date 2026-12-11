package com.digitalpetri.swingagent.ui;

import static com.digitalpetri.swingagent.ui.Failures.assertFails;
import static com.digitalpetri.swingagent.ui.Results.each;
import static com.digitalpetri.swingagent.ui.Results.object;
import static com.digitalpetri.swingagent.ui.Results.objects;
import static com.digitalpetri.swingagent.ui.Stage.arguments;
import static com.digitalpetri.swingagent.ui.Stage.map;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import com.digitalpetri.swingagent.ui.ToolException.Code;
import java.awt.FlowLayout;
import java.util.List;
import java.util.Map;
import javax.swing.JButton;
import javax.swing.JLabel;
import javax.swing.JPanel;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** Queries, scopes and refs, against a UI with two windows that hold look-alike components. */
class LocatorTest {

  private Stage stage;
  private SwingDriver driver;

  private Stage.Window main;
  private Stage.Window form;
  private JPanel inventory;
  private JButton delete;

  @BeforeEach
  void openStage() {
    stage = Stage.open();
    driver = stage.driver();

    main =
        stage.window(
            "Sample",
            content -> {
              inventory = new JPanel();
              inventory.setName("Inventory");
              inventory.add(new JButton("Refresh"));
              inventory.add(new JButton("Refresh"));

              delete = new JButton("Delete");

              JPanel toolbar = new JPanel();
              toolbar.setName("toolbar");
              toolbar.add(new JButton("Refresh"));
              toolbar.add(delete);

              content.setLayout(new FlowLayout());
              content.add(toolbar);
              content.add(inventory);
            });

    form =
        stage.window(
            "New Item",
            content -> {
              content.setLayout(new FlowLayout());
              content.add(new JLabel("Name:"));
              content.add(new JButton("OK"));
              content.add(new JButton("Refresh"));
            });

    stage.run(() -> {
      main.setName("mainWindow");
      form.setName("itemForm");
    });
  }

  @AfterEach
  void closeStage() {
    stage.close();
  }

  // nth means a place in this order, so the order must be the UI's own and the same on every run.
  @Test
  void reportsEveryMatchInTheOrderTheUiHoldsThem() throws ToolException {
    Map<String, Object> all = locate(map("role", "button", "text", "Refresh"));

    assertEquals(4, all.get("matchCount"));
    assertEquals(4, objects(all.get("matches")).size());

    // Each says what it sits in, for a reader.
    assertEquals(
        List.of("internalframe#mainWindow \"Sample\"", "panel#toolbar"),
        strip(object(objects(all.get("matches")).get(0)).get("in")));
  }

  // The agent never chooses between matches: acting on the first of several would act on what may
  // not be meant.
  @Test
  void withoutNthAQueryThatMatchesSeveralIsAmbiguousForATarget() {
    Map<?, ?> error =
        assertFails(
            Code.AMBIGUOUS,
            () -> driver.describe(arguments("query", map("role", "button", "text", "Refresh"))));

    assertEquals(4, error.get("matchCount"));
    assertEquals(4, ((List<?>) error.get("candidates")).size());
  }

  // An earlier agent answered a scope not showing with not_found, so a poll for a window that was
  // coming looked like a query that no longer matched.
  @Test
  void aScopeThatIsNotShowingMatchesNothingAndATargetInItIsNotFound() throws ToolException {
    stage.run(() -> form.setShown(false));

    Map<String, Object> ok = map("role", "button", "text", "OK", "window", "New Item");

    assertEquals(0, locate(ok).get("matchCount"));
    assertEquals(0, locate(map("role", "button", "within", "nowhere")).get("matchCount"));

    for (String tool : List.of("describe", "read", "screenshot", "perform")) {
      assertFails(Code.NOT_FOUND, () -> call(tool, ok));
    }

    Map<String, Object> observed = driver.observe(arguments("window", "New Item"));

    assertEquals(List.of(), observed.get("windows"));
    assertEquals(0, observed.get("nodeCount"));
    assertEquals(List.of("Sample"), each(observed.get("showing"), "text"));
    assertNull(objects(observed.get("showing")).get(0).get("children"));

    stage.run(() -> form.setShown(true));

    assertEquals(1, locate(ok).get("matchCount"));
  }

  // A ref to a component that is not showing must not be acted on as if a person could see it.
  @Test
  void aRefWhoseComponentIsStillThereButNotShowingIsNotShowingAsATargetAndNothingAsAScope()
      throws ToolException {
    String panel =
        String.valueOf(
            object(driver.describe(arguments("query", map("name", "Inventory"))).get("node"))
                .get("ref"));

    stage.run(() -> inventory.setVisible(false));

    assertFails(Code.NOT_SHOWING, () -> driver.describe(arguments("ref", panel)));
    assertFails(Code.NOT_SHOWING, () -> driver.read(arguments("ref", panel)));
    assertFails(Code.NOT_SHOWING, () -> driver.perform(arguments("action", "click", "ref", panel)));

    assertEquals(0, locate(map("role", "button", "within", panel)).get("matchCount"));
    assertEquals(List.of(), driver.observe(arguments("root", panel)).get("windows"));
  }

  // A ref is stale once its component is no longer displayable, not once memory happens to let it
  // go.
  @Test
  void aRefIsStaleOnceItsComponentIsRemovedFromItsWindowWhateverTheGarbageCollectorHasDone()
      throws ToolException {
    String ref =
        String.valueOf(
            object(
                    driver
                        .describe(arguments("query", map("role", "button", "text", "Delete")))
                        .get("node"))
                .get("ref"));

    assertEquals("Delete", object(driver.describe(arguments("ref", ref)).get("node")).get("text"));

    // The test still holds the button, so it can't have been collected. It is gone all the same.
    stage.run(() -> {
      delete.getParent().remove(delete);
      main.validate();
    });

    assertFails(Code.STALE_REF, () -> driver.describe(arguments("ref", ref)));
    assertFails(Code.STALE_REF, () -> driver.read(arguments("ref", ref)));
    assertFails(Code.STALE_REF, () -> driver.perform(arguments("action", "click", "ref", ref)));
    assertFails(Code.STALE_REF, () -> driver.screenshot(arguments("ref", ref)));
    assertFails(Code.STALE_REF, () -> locate(map("role", "button", "within", ref)));
    assertFails(Code.STALE_REF, () -> driver.observe(arguments("root", ref)));
  }

  private Map<String, Object> locate(Map<String, Object> query) throws ToolException {
    return driver.locate(arguments("query", query));
  }

  /** Calls a tool that needs a target, with a query for one. */
  private Object call(String tool, Map<String, Object> query) throws ToolException {
    return switch (tool) {
      case "describe" -> driver.describe(arguments("query", query));
      case "read" -> driver.read(arguments("query", query));
      case "screenshot" -> driver.screenshot(arguments("query", query));
      default -> driver.perform(arguments("action", "click", "query", query));
    };
  }

  /** The printed ancestors without their refs, which differ from run to run. */
  private static List<String> strip(Object printed) {
    return ((List<?>) printed)
        .stream().map(text -> String.valueOf(text).replaceAll(" \\(c\\d+\\)$", "")).toList();
  }
}
