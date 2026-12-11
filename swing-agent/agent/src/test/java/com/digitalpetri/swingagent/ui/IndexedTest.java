package com.digitalpetri.swingagent.ui;

import static com.digitalpetri.swingagent.ui.Failures.assertFails;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

import com.digitalpetri.swingagent.ui.ToolException.Code;
import java.util.List;
import java.util.Map;
import javax.swing.JList;
import org.junit.jupiter.api.Test;

class IndexedTest {

  // Two items of one text are ambiguous: acting on the first could act on what was not meant.
  @Test
  void twoItemsWithOneTextAreAmbiguous() {
    Indexed list = indexed(new JList<>(new String[] {"Refreshed", "Deleted", "Refreshed"}));

    Map<?, ?> error =
        assertFails(Code.AMBIGUOUS, () -> list.locate(selector(Map.of("item", "Refreshed"))));

    assertEquals(List.of(0, 2), error.get("indices"));
    assertEquals(2, error.get("matchCount"));
  }

  private static Indexed indexed(java.awt.Component component) {
    Indexed indexed = Indexed.of(component);

    assertNotNull(indexed);

    return indexed;
  }

  private static ItemSelector selector(Map<String, Object> arguments) throws ToolException {
    return ItemSelector.from(new Arguments(arguments));
  }
}
