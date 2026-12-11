package com.digitalpetri.swingagent.sample;

import java.awt.BorderLayout;
import java.awt.FlowLayout;
import java.awt.GridBagConstraints;
import java.awt.GridBagLayout;
import java.awt.Insets;
import java.awt.event.KeyEvent;
import java.util.function.Consumer;
import javax.swing.BorderFactory;
import javax.swing.JButton;
import javax.swing.JCheckBox;
import javax.swing.JComboBox;
import javax.swing.JComponent;
import javax.swing.JDialog;
import javax.swing.JFrame;
import javax.swing.JLabel;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JTextField;
import javax.swing.KeyStroke;

/**
 * The modal form that adds an item. It does not exist until it is opened, and it is gone once it
 * closes.
 *
 * <p>Accepting the form without a name raises an error dialog on top of it.
 */
final class NewItemDialog extends JDialog {

  static final String TITLE = "New Item";

  private final Inventory inventory;
  private final Consumer<String> report;

  private final JTextField name = new JTextField(16);
  private final JTextField value = new JTextField(16);
  private final JComboBox<String> type = new JComboBox<>(Item.TYPES.toArray(String[]::new));
  private final JCheckBox enabled = new JCheckBox("Enabled", true);

  /**
   * @param owner the window the form blocks while it is open.
   * @param inventory where an accepted item goes.
   * @param report told what was added.
   */
  NewItemDialog(JFrame owner, Inventory inventory, Consumer<String> report) {
    super(owner, TITLE, true);

    this.inventory = inventory;
    this.report = report;

    // Tied to its label the accessible way.
    JLabel nameLabel = new JLabel("Name:");
    nameLabel.setLabelFor(name);
    name.setName("itemName");

    // Merely next to its label, as in most real forms.
    JLabel valueLabel = new JLabel("Value:");

    JLabel typeLabel = new JLabel("Type:");
    type.setName("itemType");

    JPanel form = new JPanel(new GridBagLayout());
    form.setBorder(BorderFactory.createEmptyBorder(12, 12, 4, 12));

    addRow(form, 0, nameLabel, name);
    addRow(form, 1, valueLabel, value);
    addRow(form, 2, typeLabel, type);
    addRow(form, 3, new JLabel(), enabled);

    JButton ok = new JButton("OK");
    ok.addActionListener(event -> accept());

    JButton cancel = new JButton("Cancel");
    cancel.addActionListener(event -> dispose());

    JPanel buttons = new JPanel(new FlowLayout(FlowLayout.RIGHT));
    buttons.add(ok);
    buttons.add(cancel);

    add(form, BorderLayout.CENTER);
    add(buttons, BorderLayout.SOUTH);

    getRootPane().setDefaultButton(ok);
    getRootPane()
        .registerKeyboardAction(
            event -> dispose(),
            KeyStroke.getKeyStroke(KeyEvent.VK_ESCAPE, 0),
            JComponent.WHEN_IN_FOCUSED_WINDOW);

    setDefaultCloseOperation(DISPOSE_ON_CLOSE);
    pack();
    setLocationRelativeTo(owner);
  }

  private void accept() {
    if (name.getText().isBlank()) {
      JOptionPane.showMessageDialog(this, "Name is required", "Error", JOptionPane.ERROR_MESSAGE);
      return;
    }

    String itemType = String.valueOf(type.getSelectedItem());

    inventory.add(name.getText().trim(), itemType, value.getText().trim(), enabled.isSelected());
    report.accept("Added " + name.getText().trim() + (enabled.isSelected() ? "" : " (disabled)"));

    dispose();
  }

  private static void addRow(JPanel form, int row, JComponent label, JComponent field) {
    GridBagConstraints constraints = new GridBagConstraints();
    constraints.gridy = row;
    constraints.insets = new Insets(4, 4, 4, 4);
    constraints.anchor = GridBagConstraints.WEST;

    constraints.gridx = 0;
    form.add(label, constraints);

    constraints.gridx = 1;
    constraints.fill = GridBagConstraints.HORIZONTAL;
    form.add(field, constraints);
  }
}
