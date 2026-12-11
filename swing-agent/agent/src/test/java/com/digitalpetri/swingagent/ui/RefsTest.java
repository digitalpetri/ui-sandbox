package com.digitalpetri.swingagent.ui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;

import javax.swing.JButton;
import org.junit.jupiter.api.Test;

class RefsTest {

  private final Refs refs = new Refs();

  private static final class ValueEqualButton extends JButton {

    private static final long serialVersionUID = 1L;

    ValueEqualButton(String text) {
      super(text);
    }

    @Override
    public boolean equals(Object other) {
      return other instanceof ValueEqualButton that && getText().equals(that.getText());
    }

    @Override
    public int hashCode() {
      return getText().hashCode();
    }
  }

  // An application's equals may call two components the same: a ref must still mean exactly one.
  @Test
  void componentsAreToldApartByIdentityNotByEquality() {
    JButton first = new ValueEqualButton("OK");
    JButton second = new ValueEqualButton("OK");

    assertEquals(first, second);
    assertNotEquals(refs.of(first), refs.of(second));
  }
}
