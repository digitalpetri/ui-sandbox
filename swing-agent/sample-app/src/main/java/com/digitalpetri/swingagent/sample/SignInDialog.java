package com.digitalpetri.swingagent.sample;

import java.awt.BorderLayout;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.GridBagConstraints;
import java.awt.GridBagLayout;
import java.awt.Insets;
import java.awt.TextField;
import java.awt.event.KeyEvent;
import java.util.function.Consumer;
import javax.swing.BorderFactory;
import javax.swing.JButton;
import javax.swing.JComponent;
import javax.swing.JDialog;
import javax.swing.JFrame;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JPasswordField;
import javax.swing.JScrollPane;
import javax.swing.JTable;
import javax.swing.JTextField;
import javax.swing.KeyStroke;
import javax.swing.table.DefaultTableModel;

/**
 * The modal form behind File &gt; Sign In. Everything secret in the application is here, in each of
 * the ways a Swing application hides what it shows: a password field, an AWT text field with an
 * echo character, and a table column drawn by a password field.
 *
 * <p>The secrets are fixed and mean nothing. They are here so that a test can look for them where
 * they must not turn up.
 */
final class SignInDialog extends JDialog {

  static final String TITLE = "Sign In";

  private final JTextField user = new JTextField("operator", 12);

  SignInDialog(JFrame owner, Consumer<String> report) {
    super(owner, TITLE, true);

    user.setName("user");

    JPasswordField password = new JPasswordField("hunter2", 12);
    password.setName("password");

    JLabel passwordLabel = new JLabel("Password:");
    passwordLabel.setLabelFor(password);

    // The AWT way: a native text field that shows an echo character in place of what is typed.
    TextField pin = new TextField("4711", 8);
    pin.setEchoChar('*');
    pin.setName("pin");

    JPanel form = new JPanel(new GridBagLayout());
    form.setBorder(BorderFactory.createEmptyBorder(12, 12, 4, 12));

    addRow(form, 0, new JLabel("User:"), user);
    addRow(form, 1, passwordLabel, password);
    addRow(form, 2, new JLabel("PIN:"), pin);

    JScrollPane saved = new JScrollPane(savedLogins());
    saved.setPreferredSize(new Dimension(260, 70));
    saved.setBorder(BorderFactory.createTitledBorder("Saved logins"));

    JButton signIn = new JButton("Sign In");
    signIn.addActionListener(event -> {
      report.accept("Signed in as " + user.getText().trim());
      dispose();
    });

    JButton cancel = new JButton("Cancel");
    cancel.addActionListener(event -> dispose());

    JPanel buttons = new JPanel(new FlowLayout(FlowLayout.RIGHT));
    buttons.add(signIn);
    buttons.add(cancel);

    add(form, BorderLayout.NORTH);
    add(saved, BorderLayout.CENTER);
    add(buttons, BorderLayout.SOUTH);

    getRootPane()
        .registerKeyboardAction(
            event -> dispose(),
            KeyStroke.getKeyStroke(KeyEvent.VK_ESCAPE, 0),
            JComponent.WHEN_IN_FOCUSED_WINDOW);

    setDefaultCloseOperation(DISPOSE_ON_CLOSE);
    pack();
    setLocationRelativeTo(owner);
  }

  /** A table whose second column is drawn by a password field, so the screen shows dots for it. */
  private static JTable savedLogins() {
    DefaultTableModel logins =
        new DefaultTableModel(
            new Object[][] {{"operator", "hunter2"}, {"admin", "s3cret!"}},
            new Object[] {"User", "Password"}) {
          @Override
          public boolean isCellEditable(int row, int column) {
            return false;
          }
        };

    JPasswordField masking = new JPasswordField();
    masking.setBorder(null);

    JTable table = new JTable(logins);
    table.setName("savedLogins");

    table
        .getColumnModel()
        .getColumn(1)
        .setCellRenderer((owner, value, selected, focused, row, column) -> {
          masking.setText(String.valueOf(value));

          return masking;
        });

    return table;
  }

  private static void addRow(JPanel form, int row, JLabel label, java.awt.Component field) {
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
