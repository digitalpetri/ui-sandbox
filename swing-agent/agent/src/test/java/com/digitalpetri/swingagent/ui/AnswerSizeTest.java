package com.digitalpetri.swingagent.ui;

import static com.digitalpetri.swingagent.ui.Failures.assertFails;
import static com.digitalpetri.swingagent.ui.Results.flatten;
import static com.digitalpetri.swingagent.ui.Results.named;
import static com.digitalpetri.swingagent.ui.Results.object;
import static com.digitalpetri.swingagent.ui.Results.objects;
import static com.digitalpetri.swingagent.ui.Stage.arguments;
import static com.digitalpetri.swingagent.ui.Stage.map;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.digitalpetri.mcp.json.Json;
import com.digitalpetri.swingagent.ui.ToolException.Code;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.util.List;
import java.util.Map;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTable;
import javax.swing.table.AbstractTableModel;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * An answer is bounded in size, not only in count. A text is cut at a stated length and says so,
 * and a page, a tree or a list of matches that reaches a stated size ends there and says where to
 * go on from.
 *
 * <p>One {@code read} of a thousand rows, each a cell of fifty thousand characters, once ran an
 * application out of memory.
 */
class AnswerSizeTest {

  /** A cell's text in a table of long rows. */
  private static final int LONG = 2_000;

  /** The most a text is in a page, and about the most an answer's rows hold together. */
  private static final int TEXT = Bounds.TEXT_MAX_CHARS;

  private static final int ANSWER = Bounds.ANSWER_MAX_CHARS;

  private Stage stage;
  private SwingDriver driver;

  @BeforeEach
  void openStage() {
    stage = Stage.open();
    driver = stage.driver();
  }

  @AfterEach
  void closeStage() {
    stage.close();
  }

  /** A table whose every cell shows a long text that begins with its row and column. */
  private static JTable table(String name, int rows, int columns, int cellLength) {
    JTable table =
        new JTable(
            new AbstractTableModel() {
              private static final long serialVersionUID = 1L;

              @Override
              public int getRowCount() {
                return rows;
              }

              @Override
              public int getColumnCount() {
                return columns;
              }

              @Override
              public Object getValueAt(int row, int column) {
                return longText("r" + row + "c" + column + "-", cellLength);
              }
            });

    table.setName(name);

    return table;
  }

  private static String longText(String start, int length) {
    return start + "x".repeat(length - start.length());
  }

  private void show(JTable table) {
    stage.window(
        "Sample",
        content -> {
          JScrollPane scrolled = new JScrollPane(table);
          scrolled.setPreferredSize(new Dimension(400, 200));

          content.setLayout(new FlowLayout());
          content.add(scrolled);
        });
  }

  // One read of a thousand rows of fifty thousand characters each ran an application out of memory.
  @Test
  void aReadOfAThousandLongRowsIsAnsweredInPagesOfBoundedSize() throws ToolException {
    show(table("log", 1000, 1, LONG));

    Map<String, Object> page = driver.read(arguments("query", map("name", "log"), "limit", 1000));

    List<?> rows = (List<?>) page.get("rows");

    // Fewer rows than were asked for, and where to go on from.
    assertTrue(rows.size() > 500 && rows.size() < 1000, "the page holds " + rows.size() + " rows");
    assertEquals(rows.size(), page.get("nextOffset"));
    assertEquals(1000, page.get("rowCount"));

    // Each cell is the start of its text, with the fact that it was cut and how long it is.
    Map<String, Object> cell = object(((List<?>) rows.get(3)).get(0));

    assertEquals(List.of("text", "truncated", "length"), List.copyOf(cell.keySet()));
    assertEquals(longText("r3c0-", TEXT), cell.get("text"));
    assertEquals(true, cell.get("truncated"));
    assertEquals(LONG, cell.get("length"));

    assertTrue(sizeOf(page) <= ANSWER + 10_000, "the answer is " + sizeOf(page) + " characters");

    // Going on from where each page says reaches every row once, and the last page says nothing
    // more.
    int read = rows.size();
    int pages = 1;

    while (page.get("nextOffset") != null) {
      int next = (int) page.get("nextOffset");

      assertEquals(read, next);

      page = driver.read(arguments("query", map("name", "log"), "offset", next, "limit", 1000));

      List<?> more = (List<?>) page.get("rows");

      assertFalse(more.isEmpty(), "a page from " + next + " that holds nothing");
      assertEquals(
          longText("r" + next + "c0-", TEXT), object(((List<?>) more.get(0)).get(0)).get("text"));
      assertTrue(sizeOf(page) <= ANSWER + 10_000);

      read += more.size();
      pages++;
    }

    assertEquals(1000, read);
    assertEquals(2, pages);
  }

  // The boundary of the bound on a text: at the limit nothing is cut, one character more is.
  @Test
  void aTextOfExactlyTheMostItMayBeIsNotCutAndOneCharacterMoreIs() throws ToolException {
    show(table("edge", 2, 2, TEXT));

    assertEquals(
        longText("r0c0-", TEXT),
        ((List<?>)
                ((List<?>) driver.read(arguments("query", map("name", "edge"))).get("rows")).get(0))
            .get(0));

    assertEquals(longText("abc", TEXT), Texts.cut(longText("abc", TEXT)));
    assertEquals(
        Map.of("text", longText("abc", TEXT), "truncated", true, "length", TEXT + 1),
        Texts.cut(longText("abc", TEXT + 1)));

    // A character that takes two of Java's is not cut in half: the text ends before it.
    String pair = new String(Character.toChars(0x1F600));
    Object cut = Texts.cut("y".repeat(TEXT - 1) + pair + "z");

    assertEquals("y".repeat(TEXT - 1), object(cut).get("text"));
    assertEquals(TEXT + 2, object(cut).get("length"));
  }

  // The cut applies where a text is one of many; read by itself a value is whole, up to its own
  // bound.
  @Test
  void oneCellReadByItselfIsReadInFullUpToTheMostOneValueMayBe() throws ToolException {
    show(table("log", 5, 2, LONG));

    Map<String, Object> cell =
        driver.read(arguments("query", map("name", "log"), "row", 3, "column", 1));

    assertEquals(longText("r3c1-", LONG), cell.get("value"));
    assertNull(cell.get("truncated"));

    stage.window("Longer", content -> content.add(new JScrollPane(table("longer", 2, 1, 150_000))));

    Map<String, Object> longer = driver.read(arguments("query", map("name", "longer"), "row", 1));

    assertEquals(longText("r1c0-", Bounds.VALUE_MAX_CHARS), longer.get("value"));
    assertEquals(true, longer.get("truncated"));
    assertEquals(150_000, longer.get("length"));
  }

  // Cutting what an answer shows must not cut what a row is found by.
  @Test
  void aRowIsStillFoundByTheWholeOfALongTextThoughThePageShowsOnlyItsStart() throws ToolException {
    show(table("log", 20, 2, LONG));

    // By content: the key column's whole text.
    Map<String, Object> byContent =
        driver.read(
            arguments(
                "query",
                map("name", "log"),
                "row",
                map("text", longText("r7c0-", LONG)),
                "column",
                1));

    assertEquals(7, byContent.get("row"));

    // The start alone names no row, since no row shows only that.
    assertFails(
        Code.NOT_FOUND,
        () ->
            driver.read(
                arguments(
                    "query", map("name", "log"), "row", map("text", longText("r7c0-", TEXT)))));

    Map<String, Object> selected =
        driver.perform(
            arguments(
                "action", "select", "query", map("name", "log"), "item", longText("r9c1-", LONG)));

    assertEquals(9, object(selected.get("item")).get("row"));
    assertEquals(longText("r9c1-", LONG), object(selected.get("item")).get("text"));
  }

  // A row too large for any answer must be refused, not sent, and stay readable a cell at a time.
  @Test
  void aRowThatIsByItselfLargerThanAnAnswerIsRefusedAndItsCellsAreStillReadOneAtATime()
      throws ToolException {
    show(table("vast", 3, 1200, 2000));

    Map<?, ?> error =
        assertFails(
            Code.INVALID_ARGUMENT,
            () -> driver.read(arguments("query", map("name", "vast"), "offset", 1)));

    assertTrue(
        String.valueOf(error.get("message")).contains("row 1 of this table is by itself larger"));
    assertEquals(1200, error.get("columnCount"));

    assertEquals(
        longText("r1c1100-", 2000),
        driver
            .read(arguments("query", map("name", "vast"), "row", 1, "column", 1100))
            .get("value"));
  }

  // A selection was listed whole, however large.
  @Test
  void aSelectionTooLongToListIsReportedAsItsCount() throws ToolException {
    JTable table = table("many", 150_000, 1, 12);

    show(table);
    stage.run(table::selectAll);

    Map<String, Object> page = driver.read(arguments("query", map("name", "many"), "limit", 5));

    assertEquals(5, ((List<?>) page.get("rows")).size());
    assertNull(
        page.get("selectedRows"),
        "hundreds of thousands of numbers are no part of a page of five rows");
    assertEquals(150_000, page.get("selectedRowsCount"));

    // A selection there is room for is listed, as ever.
    stage.run(() -> table.setRowSelectionInterval(2, 4));

    assertEquals(
        List.of(2, 3, 4),
        driver.read(arguments("query", map("name", "many"), "limit", 5)).get("selectedRows"));
  }

  // The snapshot was bounded in nodes and not in size.
  @Test
  void aSnapshotOfManyLongTextsEndsWhereTheRoomDoesAndSaysSo() throws ToolException {
    stage.window(
        "Sample",
        content -> {
          JPanel panel = new JPanel(new FlowLayout());

          for (int i = 0; i < 600; i++) {
            JLabel label = new JLabel(longText("label" + i + "-", 2000));
            // Not "label3": that is what AWT calls a label nobody named, and such names are never
            // reported.
            label.setName("long-" + i);
            label.getAccessibleContext().setAccessibleName(longText("called" + i + "-", 2000));
            label.setPreferredSize(new Dimension(40, 16));

            panel.add(label);
          }

          panel.setPreferredSize(new Dimension(700, 4000));
          content.add(panel);
        });

    Map<String, Object> observed = driver.observe(arguments("max_nodes", 10_000));

    assertEquals(true, observed.get("truncated"));
    assertTrue(
        sizeOf(observed) <= ANSWER + 20_000, "the answer is " + sizeOf(observed) + " characters");

    List<Map<String, Object>> nodes = flatten(observed.get("windows"));

    // Two texts of a thousand characters a node, so somewhat under five hundred nodes.
    assertTrue(
        nodes.size() > 300 && nodes.size() < 500, "the snapshot holds " + nodes.size() + " nodes");
    assertEquals(nodes.size(), observed.get("nodeCount"));

    Map<String, Object> text = object(named(nodes, "long-3").get("text"));

    assertEquals(longText("label3-", TEXT), text.get("text"));
    assertEquals(true, text.get("truncated"));
    assertEquals(2000, text.get("length"));
    assertEquals(
        longText("called3-", TEXT),
        object(named(nodes, "long-3").get("accessibleName")).get("text"));

    // The same for a list of matches. Their count is of all of them.
    Map<String, Object> located =
        driver.locate(arguments("query", map("role", "label"), "limit", 500));

    assertEquals(600, located.get("matchCount"));
    assertEquals(true, located.get("truncated"));
    assertTrue(objects(located.get("matches")).size() < 500);
    assertTrue(
        sizeOf(located) <= ANSWER + 20_000, "the answer is " + sizeOf(located) + " characters");

    // A label is still found by the whole of its long text, and described with the start of it.
    Map<String, Object> described =
        driver.describe(arguments("query", map("text", longText("label599-", 2000))));

    assertEquals("long-599", object(described.get("node")).get("name"));
    assertEquals(2000, object(object(described.get("node")).get("text")).get("length"));
  }

  /** How many characters an answer is as the JSON text that is sent. */
  private static int sizeOf(Map<?, ?> answer) {
    return Json.write(answer).length();
  }
}
