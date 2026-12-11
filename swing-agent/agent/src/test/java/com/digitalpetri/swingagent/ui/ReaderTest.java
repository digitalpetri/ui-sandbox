package com.digitalpetri.swingagent.ui;

import static com.digitalpetri.swingagent.ui.Failures.assertFails;
import static com.digitalpetri.swingagent.ui.Stage.arguments;
import static com.digitalpetri.swingagent.ui.Stage.map;

import com.digitalpetri.swingagent.ui.ToolException.Code;
import java.awt.FlowLayout;
import java.util.List;
import javax.swing.JButton;
import javax.swing.JCheckBox;
import javax.swing.JComboBox;
import javax.swing.JList;
import javax.swing.JPasswordField;
import javax.swing.JScrollPane;
import javax.swing.JSlider;
import javax.swing.JTable;
import javax.swing.JTextField;
import javax.swing.JTree;
import javax.swing.table.DefaultTableModel;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * What {@code read} never gives away, and which arguments it refuses for each kind of component.
 */
class ReaderTest {

  private Stage stage;
  private SwingDriver driver;

  @BeforeEach
  void openStage() {
    stage = Stage.open();
    driver = stage.driver();

    stage.window(
        "Sample",
        content -> {
          JTextField name = Stage.textField("Temperature", 12);
          name.setName("name");

          JPasswordField password = new JPasswordField("hunter2", 12);
          password.setName("password");

          JCheckBox enabled = new JCheckBox("Enabled", true);

          JSlider level = new JSlider(0, 10, 4);
          level.setName("level");

          JComboBox<String> type = new JComboBox<>(new String[] {"Analog", "Digital", "Text"});
          type.setName("type");
          type.setSelectedItem("Digital");

          JList<String> log = new JList<>(new String[] {"Started", "Refreshed", "Stopped"});
          log.setName("log");
          log.setSelectedIndex(1);

          JTable items =
              new JTable(
                  new DefaultTableModel(
                      new Object[][] {
                        {"Temperature", "21.5"}, {"Running", "true"}, {"Speed", "42"}
                      },
                      new Object[] {"Name", "Value"}));
          items.setName("items");

          JTree plant = new JTree();
          plant.setName("plant");

          content.setLayout(new FlowLayout());

          for (var component :
              List.of(
                  name,
                  password,
                  enabled,
                  level,
                  type,
                  log,
                  new JScrollPane(items),
                  plant,
                  new JButton("Save"))) {
            content.add(component);
          }
        });
  }

  @AfterEach
  void closeStage() {
    stage.close();
  }

  // An argument the component has no use for is refused: ignored, read would answer for something
  // else than was asked.
  @Test
  void anArgumentThatDoesNotFitTheComponentIsRefusedAndNotIgnored() {
    // A way of addressing an item that the component does not have.
    assertFails(
        Code.INVALID_ARGUMENT,
        () -> driver.read(arguments("query", map("name", "items"), "path", List.of("Name"))));
    assertFails(
        Code.INVALID_ARGUMENT,
        () -> driver.read(arguments("query", map("name", "items"), "index", 1)));
    assertFails(
        Code.INVALID_ARGUMENT,
        () -> driver.read(arguments("query", map("name", "plant"), "row", 1)));
    assertFails(
        Code.INVALID_ARGUMENT,
        () -> driver.read(arguments("query", map("name", "plant"), "item", "colors")));
    assertFails(
        Code.INVALID_ARGUMENT, () -> driver.read(arguments("query", map("name", "log"), "row", 1)));
    assertFails(
        Code.INVALID_ARGUMENT,
        () -> driver.read(arguments("query", map("name", "log"), "path", List.of("Started"))));

    // Paging where one thing is read, or where nothing is paged.
    assertFails(
        Code.INVALID_ARGUMENT,
        () -> driver.read(arguments("query", map("name", "items"), "row", 0, "offset", 1)));
    assertFails(
        Code.INVALID_ARGUMENT,
        () -> driver.read(arguments("query", map("name", "items"), "row", 0, "limit", 5)));
    assertFails(
        Code.INVALID_ARGUMENT,
        () -> driver.read(arguments("query", map("name", "log"), "index", 0, "limit", 5)));
    assertFails(
        Code.INVALID_ARGUMENT,
        () -> driver.read(arguments("query", map("name", "plant"), "offset", 1)));
    assertFails(
        Code.INVALID_ARGUMENT,
        () -> driver.read(arguments("query", map("name", "name"), "limit", 5)));
  }
}
