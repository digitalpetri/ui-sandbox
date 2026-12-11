package com.digitalpetri.swingagent.ui;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.Component;
import java.util.Map;
import javax.swing.JButton;
import org.junit.jupiter.api.Test;

class QueryTest {

  // A name is the developer's identifier: contains applies to text, and a name that only contains
  // another is not it.
  @Test
  void aNameIsMatchedExactlyWhateverTheMatchMode() throws ToolException {
    JButton save = new JButton("Save");
    save.setName("saveButton");

    assertFalse(query(Map.of("name", "save", "match", "contains")).matches(node(save)));
  }

  // A tooltip names an icon-only button; a captioned one is found by its caption, not by its
  // tooltip.
  @Test
  void aTooltipIsALabelOnlyForAComponentThatShowsNoText() throws ToolException {
    JButton iconOnly = new JButton();
    iconOnly.setToolTipText("Clear Log");

    JButton captioned = new JButton("Clear");
    captioned.setToolTipText("Clear Log");

    Query clearLog = query(Map.of("label", "Clear Log"));

    assertTrue(clearLog.matches(node(iconOnly)));
    assertFalse(clearLog.matches(node(captioned)));
  }

  /** A component on its own, as a snapshot would describe it. */
  private static UiNode node(Component component) {
    return new UiNode(component, component);
  }

  private static Query query(Map<String, Object> fields) throws ToolException {
    return Query.from(new Arguments(fields));
  }
}
