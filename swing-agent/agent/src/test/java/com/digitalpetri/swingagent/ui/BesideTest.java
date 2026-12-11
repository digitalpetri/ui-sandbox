package com.digitalpetri.swingagent.ui;

import static com.digitalpetri.swingagent.ui.Results.each;
import static com.digitalpetri.swingagent.ui.Results.object;
import static com.digitalpetri.swingagent.ui.Stage.arguments;
import static com.digitalpetri.swingagent.ui.Stage.map;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.awt.Component;
import java.util.List;
import java.util.Map;
import javax.swing.JComboBox;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JSeparator;
import javax.swing.JTextField;
import javax.swing.SwingConstants;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * What stands beside a component on its line, against panels laid out by hand, as a dialog lays out
 * the details of an import.
 */
class BesideTest {

  private Stage stage;

  @BeforeEach
  void openStage() {
    stage = Stage.open();
  }

  @AfterEach
  void closeStage() {
    stage.close();
  }

  // A title alone on the first row, then a count and its caption, the count's left edge under the
  // title's. Here the caption stands well to the right of its count, so the title above ends nearer
  // the caption's left edge than the count does: "nearest" without "on its line" answers the title.
  // And the agent's rule for a field's label, applied to the count, would answer the title too.
  @Test
  void theValueBeforeACaptionIsOnItsLineAndTheTitleAboveIsOnNoSide() throws ToolException {
    stage.window(
        "Import",
        content -> {
          JPanel details = panel(content, 0, 0, 600, 100);

          place(details, new JLabel("Details"), 10, 10, 40, 19);
          place(details, new JLabel("2"), 10, 35, 9, 19);
          place(details, new JLabel("Item(s) staged for import."), 55, 35, 300, 19);
        });

    Map<String, Object> beside = beside("Item(s) staged for import.");

    assertEquals(List.of("2"), texts(beside, "before"));
    assertEquals(List.of(), texts(beside, "after"));
  }

  // The neighbour is decided among what is there, read or not. A count that is hidden, or a label
  // blanked to no text, is what stands before its caption, and a person reads nothing there; the
  // label beyond it must never stand in for it, or a check that the count shows would pass on
  // whatever else stands on the row.
  @Test
  void aNeighbourThatCanNotBeReadIsNoReadingAndTheOneBeyondNeverStandsIn() throws ToolException {
    stage.window(
        "Totals",
        content -> {
          JPanel rows = panel(content, 0, 0, 600, 100);

          place(rows, new JLabel("Errors"), 10, 10, 50, 19);
          place(rows, new JLabel("5"), 80, 10, 9, 19).setVisible(false);
          place(rows, new JLabel("items"), 100, 10, 100, 19);

          place(rows, new JLabel("Warnings"), 10, 40, 60, 19);
          place(rows, new JLabel(""), 80, 40, 9, 19);
          place(rows, new JLabel("faults"), 100, 40, 100, 19);
        });

    Map<String, Object> hidden = object(beside("items").get("before"));
    Map<String, Object> blank = object(beside("faults").get("before"));

    assertEquals(0, hidden.get("count"));
    assertEquals(List.of("hidden"), each(hidden.get("unread"), "why"));

    assertEquals(0, blank.get("count"));
    assertEquals(List.of("shows nothing"), each(blank.get("unread"), "why"));
  }

  // On its line is what a person reads as one line: a heading 80 pixels tall to the left, whose
  // middle is above the caption's row, is not on it, though the two boxes overlap.
  @Test
  void aTallComponentWhoseMiddleIsOffTheLineIsNotOnIt() throws ToolException {
    stage.window(
        "Totals",
        content -> {
          JPanel row = panel(content, 0, 0, 600, 200);

          place(row, new JLabel("Heading"), 10, 10, 60, 80);
          place(row, new JLabel("staged"), 100, 60, 200, 19);
        });

    assertEquals(List.of(), texts(beside("staged"), "before"));
  }

  // A separator divides what stands on either side of it: what stands past it is no neighbour of
  // the caption's, and that side reads as nothing standing there.
  @Test
  void aSeparatorEndsTheLine() throws ToolException {
    stage.window(
        "Totals",
        content -> {
          JPanel row = panel(content, 0, 0, 600, 100);

          place(row, new JLabel("Items: 5"), 10, 10, 50, 19);
          place(row, new JSeparator(SwingConstants.VERTICAL), 65, 8, 2, 23);
          place(row, new JLabel("staged"), 75, 10, 100, 19);
        });

    Map<String, Object> before = object(beside("staged").get("before"));

    assertEquals(0, before.get("count"));
    assertNull(before.get("unread"));
  }

  // A preview as an editor lays one out: a short caption, the kind of what is previewed, with the
  // value it previews under it, wider than the caption. A rule of the middle under the caption
  // alone, as "on its line" is for a line, would find nothing: the value's middle is past the
  // caption's right edge. And the next preview beside it, in a panel of its own, is in another
  // column.
  @Test
  void aValueUnderItsCaptionIsReadThoughItIsWiderThanTheCaption() throws ToolException {
    stage.window(
        "Edit Preview",
        content -> {
          JPanel previews = panel(content, 0, 0, 600, 100);

          JPanel text = panel(previews, 16, 16, 120, 40);
          place(text, new JLabel("Text"), 0, 0, 24, 19);
          place(text, new JLabel("Nothing found"), 0, 19, 90, 19);

          JPanel map = panel(previews, 160, 16, 120, 40);
          place(map, new JLabel("Map"), 0, 0, 28, 19);
          place(map, new JLabel("42"), 0, 19, 20, 19);
        });

    assertEquals(List.of("Nothing found"), texts(beside("Text"), "under"));
    assertEquals(List.of("42"), texts(beside("Map"), "under"));
  }

  // Two fields side by side under a caption wider than both, a combo box 24 pixels high beside a
  // text field 20 high, centred on one row: their tops differ by two pixels. The nearest top alone
  // read the combo box, as if it were the one value under the caption; the row is both, which a
  // path refuses to choose between.
  @Test
  void twoSideBySideUnderAWideCaptionAreBothThereThoughTheirTopsDiffer() throws ToolException {
    stage.window(
        "Load Saved Report",
        content -> {
          JPanel load = panel(content, 0, 0, 600, 100);

          JComboBox<String> report = new JComboBox<>(new String[] {"testreport"});
          report.setName("report");

          JTextField range = new JTextField("last week");
          range.setName("range");

          place(load, new JLabel("Load Saved Report and its range"), 12, 12, 220, 19);
          place(load, report, 12, 37, 100, 24);
          place(load, range, 130, 39, 100, 20);
        });

    Map<String, Object> beside = beside("Load Saved Report and its range");

    assertEquals(2, object(beside.get("under")).get("count"));
    assertEquals(List.of("report", "range"), names(beside, "under"));
  }

  private Map<String, Object> beside(String caption) throws ToolException {
    Map<String, Object> described =
        stage
            .driver()
            .describe(arguments("query", map("role", "label", "text", caption), "beside", true));

    return object(described.get("beside"));
  }

  private static List<Object> texts(Map<String, Object> beside, String side) {
    return each(object(beside.get(side)).get("nodes"), "text");
  }

  private static List<Object> names(Map<String, Object> beside, String side) {
    return each(object(beside.get(side)).get("nodes"), "name");
  }

  private static JPanel panel(java.awt.Container parent, int x, int y, int width, int height) {
    return place(parent, new JPanel(null), x, y, width, height);
  }

  private static <C extends Component> C place(
      java.awt.Container parent, C component, int x, int y, int width, int height) {
    component.setBounds(x, y, width, height);
    parent.add(component);

    return component;
  }
}
