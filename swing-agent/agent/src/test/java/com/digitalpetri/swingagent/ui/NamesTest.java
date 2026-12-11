package com.digitalpetri.swingagent.ui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import javax.swing.JPanel;
import javax.swing.JRootPane;
import org.junit.jupiter.api.Test;

class NamesTest {

  // AWT names an unnamed frame0, dialog12 or panel3: no developer chose those, and they change from
  // run to run.
  @Test
  void ignoresTheNamesAwtGenerates() {
    JPanel panel = new JPanel();

    // What java.awt.Frame, Dialog and Panel call themselves when nobody names them.
    for (String name : new String[] {"frame0", "dialog12", "panel3", "win7", "canvas0"}) {
      panel.setName(name);

      assertNull(Names.explicit(panel), name);
    }
  }

  // Swing names a root pane's parts null.contentPane and the like: no developer chose those.
  @Test
  void ignoresTheNamesARootPaneGivesItsParts() {
    JRootPane rootPane = new JRootPane();

    assertEquals("null.contentPane", rootPane.getContentPane().getName());
    assertNull(Names.explicit(rootPane.getContentPane()));

    assertEquals("null.glassPane", rootPane.getGlassPane().getName());
    assertNull(Names.explicit(rootPane.getGlassPane()));

    assertEquals("null.layeredPane", rootPane.getLayeredPane().getName());
    assertNull(Names.explicit(rootPane.getLayeredPane()));
  }

  // A look and feel names its parts, such as ComboBox.arrowButton: those change with the look and
  // feel.
  @Test
  void ignoresTheNamesTheLookAndFeelGivesItsParts() {
    JPanel part = new JPanel();

    for (String name :
        new String[] {
          "OptionPane.button", "ComboBox.arrowButton", "Table.editor", "Spinner.nextButton"
        }) {
      part.setName(name);

      assertNull(Names.explicit(part), name);
    }
  }

  // A name that only resembles a generated one, such as frame, is still a developer's choice and
  // must be kept.
  @Test
  void keepsTheNamesDevelopersSet() {
    JPanel panel = new JPanel();
    assertNull(Names.explicit(panel));

    panel.setName("inventory");
    assertEquals("inventory", Names.explicit(panel));

    // A name that only resembles a generated one is still a developer's choice.
    panel.setName("frame");
    assertEquals("frame", Names.explicit(panel));

    panel.setName("OrderDialog.NavBar.NewOrder");
    assertEquals("OrderDialog.NavBar.NewOrder", Names.explicit(panel));
  }
}
