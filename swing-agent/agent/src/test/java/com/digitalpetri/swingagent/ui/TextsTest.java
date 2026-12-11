package com.digitalpetri.swingagent.ui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.awt.Dimension;
import javax.swing.JButton;
import javax.swing.JCheckBox;
import javax.swing.JComboBox;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JPasswordField;
import org.junit.jupiter.api.Test;

class TextsTest {

  // Swing renders a text that starts with <html> as HTML: what is matched is what shows, and only
  // such a text is HTML.
  @Test
  void stripsHtmlMarkup() {
    assertEquals(
        "Item Browser & more", Texts.clean("<html><b>Item&nbsp;Browser</b> &amp;<br>more</html>"));

    // Without the prefix it is plain text, angle brackets and all.
    assertEquals("a < b > c", Texts.clean("a < b > c"));
  }

  // Property-table renderers keep the parts of earlier cells with no size: only what is painted is
  // the cell's text.
  @Test
  void readsACompositeRendererTheWayItIsPainted() {
    // Property-table renderers keep the parts of earlier cells and leave them without a size.
    JLabel leftover = new JLabel("Basic");
    leftover.setBounds(0, 0, 0, 0);

    JLabel shown = new JLabel("Name");
    shown.setBounds(4, 0, 60, 20);

    JLabel beyondTheEdge = new JLabel("Limit Mode");
    beyondTheEdge.setBounds(300, 0, 80, 20);

    JPanel renderer = new JPanel(null);
    renderer.add(leftover);
    renderer.add(shown);
    renderer.add(beyondTheEdge);

    assertEquals("Name", Texts.shown(renderer, null, new Dimension(120, 20)).text());
  }

  // A caption-less button inside a renderer is decoration, such as a drop-down arrow, and not a
  // boolean.
  @Test
  void readsWhatAComboBoxOrCheckBoxRendererStandsFor() {
    JComboBox<String> combo = new JComboBox<>(new String[] {"Analog", "Digital"});
    combo.setSelectedItem("Digital");

    assertEquals("Digital", Texts.ofRenderer(combo, null));
    assertEquals("true", Texts.ofRenderer(new JCheckBox("", true), null));

    // A caption-less button is decoration, such as a drop-down arrow, not a boolean.
    assertEquals("fallback", Texts.ofRenderer(new JButton(), "fallback"));
  }

  // HTML: a character reference past the last code point, to a surrogate or to zero stands for
  // U+FFFD.
  @Test
  void aCharacterReferenceIsItsCharacterAndOneThatNamesNoneIsTheReplacementCharacter() {
    assertEquals("A B \u00e9", Texts.clean("<html>&#65; &#x42; &#233;</html>"));

    // Beyond the last code point, a surrogate, zero, and more digits than a number holds.
    for (String reference :
        new String[] {"&#1114112;", "&#xD800;", "&#0;", "&#99999999999999999999;"}) {
      assertEquals("\uFFFDx", Texts.clean("<html>" + reference + "x</html>"), reference);
    }
  }

  // Whatever the screen masks is masked whichever component draws it, a part of a composite
  // renderer included.
  @Test
  void aRendererThatMasksHidesItsValueAndSaysOnlyHowLongItIs() {
    JPasswordField masking = new JPasswordField("hunter2");

    Shown shown = Texts.shown(masking, "hunter2", new Dimension(120, 20));

    assertEquals(Shown.masked(7), shown);
    assertNull(shown.text());
    assertEquals(java.util.Map.of("masked", true, "length", 7), shown.json());
    assertNull(Texts.ofRenderer(masking, "hunter2"));

    // Inside a composite renderer too.
    JPanel composite = new JPanel(null);
    JPasswordField part = new JPasswordField("s3cret");
    part.setBounds(0, 0, 100, 20);
    composite.add(part);

    assertEquals(Shown.masked(6), Texts.shown(composite, "s3cret", new Dimension(120, 20)));
  }
}
