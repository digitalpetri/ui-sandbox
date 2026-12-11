import java.awt.Dimension;
import javax.swing.JButton;
import javax.swing.JFrame;
import javax.swing.JLabel;
import javax.swing.JTextField;
import javax.swing.SwingUtilities;
import javax.swing.WindowConstants;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;

/**
 * A window for trying the sandbox: a button that counts its clicks, a text field, and a label that
 * says what happened last. Every event is also a line on standard output, which the sandbox keeps
 * as the application's log.
 *
 * <p>No layout manager places anything. Every component has a fixed place in the window, so a click
 * has a known point to go to: the button's middle is 100, 40 from the top left of the window's own
 * area, and the field's is 200, 96.
 *
 * <p>It is one source file with no build: {@code tools/ui app start smoke -- java
 * sandbox/smoke/SmokeWindow.java} runs it with the sandbox's own Java.
 */
public final class SmokeWindow {

  private int clicks;

  private SmokeWindow() {}

  public static void main(String[] args) {
    SwingUtilities.invokeLater(() -> new SmokeWindow().show());
  }

  private void show() {
    JLabel status = new JLabel("Nothing yet");
    status.setName("status");
    status.setBounds(20, 130, 360, 24);

    JButton count = new JButton("Count");
    count.setName("count");
    count.setBounds(20, 20, 160, 40);

    count.addActionListener(event -> {
      clicks++;

      status.setText("Clicked " + clicks);
      System.out.println("clicked " + clicks);
    });

    JTextField text = new JTextField();
    text.setName("text");
    text.setBounds(20, 80, 360, 32);

    text.getDocument()
        .addDocumentListener(
            new DocumentListener() {
              @Override
              public void insertUpdate(DocumentEvent event) {
                changed();
              }

              @Override
              public void removeUpdate(DocumentEvent event) {
                changed();
              }

              @Override
              public void changedUpdate(DocumentEvent event) {
                changed();
              }

              private void changed() {
                status.setText("Text: " + text.getText());
                System.out.println("text " + text.getText());
              }
            });

    JFrame frame = new JFrame("Sandbox smoke");
    frame.setName("smoke");
    frame.setDefaultCloseOperation(WindowConstants.EXIT_ON_CLOSE);

    frame.getContentPane().setLayout(null);
    frame.getContentPane().setPreferredSize(new Dimension(400, 180));
    frame.getContentPane().add(count);
    frame.getContentPane().add(text);
    frame.getContentPane().add(status);

    frame.pack();
    frame.setResizable(false);
    frame.setLocation(200, 150);
    frame.setVisible(true);

    System.out.println("ready");
  }
}
