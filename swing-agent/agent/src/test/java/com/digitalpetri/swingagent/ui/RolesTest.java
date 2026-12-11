package com.digitalpetri.swingagent.ui;

import static org.junit.jupiter.api.Assertions.assertEquals;

import javax.swing.JButton;
import javax.swing.JCheckBox;
import javax.swing.JCheckBoxMenuItem;
import javax.swing.JComponent;
import javax.swing.JMenu;
import javax.swing.JMenuBar;
import javax.swing.JPanel;
import javax.swing.JPasswordField;
import javax.swing.JRootPane;
import javax.swing.JTextField;
import javax.swing.JToggleButton;
import org.junit.jupiter.api.Test;

class RolesTest {

  // Docking frameworks build tool bars on JMenuBar: only the root pane's own menu bar is one.
  @Test
  void aMenuBarIsOneOnlyWhereARootPaneUsesItAsOne() {
    JRootPane rootPane = new JRootPane();
    JMenuBar menuBar = new JMenuBar();
    rootPane.setJMenuBar(menuBar);

    assertEquals("menubar", Roles.of(menuBar));

    // Docking frameworks build tool bars on JMenuBar and put them in the content area.
    JMenuBar commandBar = new JMenuBar();
    rootPane.getContentPane().add(commandBar);

    assertEquals("toolbar", Roles.of(commandBar));
  }

  // A password field is a text field and a check box a toggle button: the subclass's role must be
  // tried first.
  @Test
  void theMostSpecificRoleWins() {
    assertEquals("passwordfield", Roles.of(new JPasswordField()));
    assertEquals("textfield", Roles.of(new JTextField()));
    assertEquals("button", Roles.of(new JButton()));
    assertEquals("checkbox", Roles.of(new JCheckBox()));
    assertEquals("togglebutton", Roles.of(new JToggleButton()));
    assertEquals("menu", Roles.of(new JMenu()));
    assertEquals("checkmenuitem", Roles.of(new JCheckBoxMenuItem()));
  }

  // An application's own class with nothing inside paints what it shows: the agent can't see into
  // it.
  @Test
  void containersArrangeAndLeavesOfOtherClassesAreOpaque() {
    JPanel form = new JPanel();
    form.add(new JButton("OK"));

    assertEquals(Roles.PANEL, Roles.of(form));
    assertEquals(Roles.PANEL, Roles.of(new JPanel()));

    // An application's own class with nothing inside it paints its own content.
    assertEquals(Roles.CUSTOM, Roles.of(new JPanel() {}));
    assertEquals(Roles.CUSTOM, Roles.of(new JComponent() {}));
  }
}
