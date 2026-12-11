package com.digitalpetri.swingagent.ui;

import static com.digitalpetri.swingagent.ui.Failures.assertFails;
import static com.digitalpetri.swingagent.ui.Stage.arguments;
import static com.digitalpetri.swingagent.ui.Stage.map;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.digitalpetri.swingagent.ui.ToolException.Code;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import javax.swing.JMenu;
import javax.swing.JMenuBar;
import javax.swing.JMenuItem;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * A menu item given by its path, on the menu bar itself, on a menu, and on a menu of an
 * application's own class that holds a submenu: fired by {@code select} and by {@code click} alike.
 *
 * <p>In a real application a click with a path on the menu bar was answered {@code unsupported}, "a
 * menubar has no addressable items", while {@code read} listed the same menu by the same path.
 */
class MenuPathTest {

  private static final Map<String, Object> MENU_BAR = map("role", "menubar");

  /** A menu as an application makes its own: a subclass. */
  private static final class ProjectMenu extends JMenu {

    private static final long serialVersionUID = 1L;

    ProjectMenu() {
      super("Project");

      setName("projectMenu");
    }
  }

  private final List<String> fired = new ArrayList<>();

  private Stage stage;
  private SwingDriver driver;

  @BeforeEach
  void openStage() {
    stage = Stage.open();

    Stage.Window window = stage.window("Sample", content -> {});

    stage.get(() -> {
      JMenu file = new JMenu("File");
      file.add(item("New"));
      file.add(item("Save All")).setEnabled(false);

      JMenu recent = new JMenu("Open Recent");
      recent.add(item("report.txt"));

      JMenu project = new ProjectMenu();
      project.add(recent);
      project.add(item("Close"));

      JMenuBar bar = new JMenuBar();
      bar.add(file);
      bar.add(project);

      window.setJMenuBar(bar);
      window.validate();

      return null;
    });

    driver = stage.driver();
  }

  @AfterEach
  void closeStage() {
    stage.close();
  }

  // A click with a path on the menu bar was answered unsupported, though read listed the same menu
  // by the same path.
  @Test
  void aPathOnTheMenuBarFiresTheItemWhetherItIsSelectedOrClicked() throws ToolException {
    for (String action : List.of("select", "click")) {
      Map<String, Object> result =
          driver.perform(
              arguments("action", action, "query", MENU_BAR, "path", List.of("File", "New")));

      // Through the item itself, with no menu opened: so there is no place on screen to report.
      assertEquals("component", result.get("method"), action);
      assertEquals(Map.of("path", List.of("File", "New")), result.get("item"), action);
    }

    stage.drain();

    assertEquals(List.of("New", "New"), fired);
  }

  // The same, through a submenu and from a menu of an application's own class.
  @Test
  void aPathGoesThroughASubmenuAndStartsAtAMenuOfTheApplicationsOwnClass() throws ToolException {
    // From the menu bar, through a menu that is a subclass and the submenu it holds.
    driver.perform(
        arguments(
            "action",
            "click",
            "query",
            MENU_BAR,
            "path",
            List.of("Project", "Open Recent", "report.txt")));

    // And from that menu itself, as a target.
    Map<String, Object> projectMenu = map("name", "projectMenu");

    driver.perform(
        arguments(
            "action", "click", "query", projectMenu, "path", List.of("Open Recent", "report.txt")));
    driver.perform(arguments("action", "select", "query", projectMenu, "path", List.of("Close")));

    stage.drain();

    assertEquals(List.of("report.txt", "report.txt", "Close"), fired);

    // What read lists by a path is what perform fires by it.
    Map<String, Object> listed =
        driver.read(arguments("query", MENU_BAR, "path", List.of("Project", "Open Recent")));

    assertEquals(1, listed.get("itemCount"));
  }

  // What a menu item can't be asked must be refused before anything fires.
  @Test
  void whatAMenuItemCanNotBeAskedIsRefusedForWhatItIsAndNothingIsFired() {
    List<String> path = List.of("File", "New");

    // A closed menu has no place on screen for input to go to.
    for (String method : List.of("events", "robot")) {
      Map<?, ?> refused =
          assertFails(
              Code.UNSUPPORTED,
              () ->
                  driver.perform(
                      arguments(
                          "action", "click", "query", MENU_BAR, "path", path, "method", method)));

      assertTrue(
          String.valueOf(refused.get("message")).contains("method auto or component"),
          refused.toString());
    }

    assertFails(
        Code.UNSUPPORTED,
        () -> driver.perform(arguments("action", "double_click", "query", MENU_BAR, "path", path)));
    assertFails(
        Code.UNSUPPORTED,
        () ->
            driver.perform(
                arguments("action", "click", "query", MENU_BAR, "path", path, "button", "right")));

    // An item that is not there, and one that is disabled, say so as they do for select.
    Map<?, ?> missing =
        assertFails(
            Code.NOT_FOUND,
            () ->
                driver.perform(
                    arguments(
                        "action",
                        "click",
                        "query",
                        MENU_BAR,
                        "path",
                        List.of("File", "Print"),
                        "timeout_ms",
                        100)));

    assertEquals("Print", missing.get("missing"));
    assertFails(
        Code.DISABLED,
        () ->
            driver.perform(
                arguments(
                    "action", "click", "query", MENU_BAR, "path", List.of("File", "Save All"))));

    // A menu's items are found by path and by nothing else, and the refusal says that.
    Map<?, ?> byText =
        assertFails(
            Code.INVALID_ARGUMENT,
            () -> driver.perform(arguments("action", "select", "query", MENU_BAR, "item", "File")));

    assertTrue(
        String.valueOf(byText.get("message")).contains("addressed by path"), byText.toString());

    stage.drain();

    assertEquals(List.of(), fired);
  }

  private JMenuItem item(String caption) {
    JMenuItem item = new JMenuItem(caption);
    item.addActionListener(event -> fired.add(caption));

    return item;
  }
}
