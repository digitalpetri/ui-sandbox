package com.digitalpetri.swingagent.ui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.awt.Component;
import javax.swing.JButton;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JTextField;
import org.junit.jupiter.api.Test;

class LabelsTest {

  // A label beside one field must not name the next field along, or a query by label would act on
  // the wrong one.
  @Test
  void aLabelBelongsToTheFieldNextToItNotTheOneBeyond() {
    JPanel form = new JPanel(null);

    place(form, new JLabel("From:"), 10, 12, 40, 18);
    place(form, new JTextField(), 60, 10, 80, 22);

    JTextField second = place(form, new JTextField(), 150, 10, 80, 22);

    assertNull(Labels.adjacent(second));
  }

  // Real forms wrap a field with its clear button: the label beside the wrapper is the field's.
  @Test
  void looksPastAWrapperThatHoldsNoLabels() {
    JPanel form = new JPanel(null);
    place(form, new JLabel("Name"), 10, 10, 40, 16);

    // The field shares a wrapper with a clear button; the label sits above the wrapper.
    JPanel wrapper = place(form, new JPanel(null), 10, 28, 240, 24);
    JTextField field = place(wrapper, new JTextField(), 0, 0, 210, 24);
    place(wrapper, new JButton(), 214, 0, 24, 24);

    assertEquals("Name", Labels.adjacent(field));
  }

  // A label the application tied to one field never names another, however near.
  @Test
  void aLabelTiedToAnotherFieldIsNotBorrowed() {
    JPanel form = new JPanel(null);
    JTextField owner = place(form, new JTextField(), 300, 10, 80, 22);
    JTextField field = place(form, new JTextField(), 80, 10, 120, 22);

    JLabel label = place(form, new JLabel("Owner:"), 10, 12, 60, 18);
    label.setLabelFor(owner);

    assertNull(Labels.adjacent(field));
  }

  private static <C extends Component> C place(
      JPanel parent, C component, int x, int y, int width, int height) {
    component.setBounds(x, y, width, height);
    parent.add(component);

    return component;
  }
}
