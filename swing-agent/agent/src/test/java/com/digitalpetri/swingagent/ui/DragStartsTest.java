package com.digitalpetri.swingagent.ui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.awt.Component;
import java.awt.Point;
import java.awt.Rectangle;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseMotionAdapter;
import java.util.function.Predicate;
import javax.swing.DefaultListModel;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JList;
import javax.swing.JPanel;
import javax.swing.JTable;
import javax.swing.JTextField;
import javax.swing.JTree;
import javax.swing.ListSelectionModel;
import javax.swing.TransferHandler;
import org.junit.jupiter.api.Test;

/**
 * Where the agent judges that drag and drop stands ready for a drag, with no display. A component
 * of Swing's can be set to start drag and drop only where there is one, so each here says that it
 * is. Nothing takes a drop without a display either, so what takes drops here is what a test says
 * does: the bin, and nothing else. A recognizer can't be made without a display at all, and what
 * the agent tells from one is tried on a display, by the integration tests.
 */
class DragStartsTest {

  private final Component elsewhere = new JPanel();

  /** The one component here that takes drops. */
  private final Component bin = new JPanel();

  private final Predicate<Component> takesDrops = component -> component == bin;

  // Where Swing's drag and drop stands ready decides whether a lost drag is a failure; a list drags
  // from its nearest row.
  @Test
  void aListThatIsSetToDragStartsItFromItsNearestRowAndOneWithNoRowsFromNowhere() {
    JList<String> parts =
        new JList<>(new String[] {"Pump", "Valve", "Tank"}) {
          private static final long serialVersionUID = 1L;

          @Override
          public boolean getDragEnabled() {
            return true;
          }
        };

    parts.setSize(120, 200);

    Rectangle valve = parts.getCellBounds(1, 1);

    assertEquals(
        DragStarts.By.DRAG_ENABLED, by(parts, new Point(valve.x + 10, valve.y + valve.height / 2)));

    // Under its last row too: Swing takes the nearest row for the one that was pressed.
    assertEquals(DragStarts.By.DRAG_ENABLED, by(parts, new Point(10, 190)));

    JList<String> none =
        new JList<>(new DefaultListModel<String>()) {
          private static final long serialVersionUID = 1L;

          @Override
          public boolean getDragEnabled() {
            return true;
          }
        };

    none.setSize(120, 200);

    assertNull(DragStarts.at(none, new Point(10, 10), elsewhere));

    // And a list that was not told to drag selects by a drag, whatever it could hand over.
    JList<String> selects = new JList<>(new String[] {"Pump", "Valve", "Tank"});

    selects.setSize(120, 200);

    assertNull(DragStarts.at(selects, new Point(10, 10), elsewhere));
  }

  // A tree drags only from a node, not from the space beside one.
  @Test
  void aTreeThatIsSetToDragStartsItFromANodeAndNotFromBesideOne() {
    JTree plant =
        new JTree(new Object[] {"Line 1", "Line 2"}) {
          private static final long serialVersionUID = 1L;

          @Override
          public boolean getDragEnabled() {
            return true;
          }
        };

    plant.setSize(300, 200);

    Rectangle line = plant.getRowBounds(1);

    assertNotNull(line);
    assertEquals(
        DragStarts.By.DRAG_ENABLED,
        by(plant, new Point(line.x + line.width / 2, line.y + line.height / 2)));

    // In the row, and to the right of what the node shows: a press there selects nothing.
    assertNull(
        DragStarts.at(
            plant, new Point(line.x + line.width + 40, line.y + line.height / 2), elsewhere));
  }

  // A table that selects cells drags only from a selected one.
  @Test
  void aTableThatSelectsSeveralCellsStartsItOnlyFromACellThatIsSelected() {
    JTable items =
        new JTable(3, 2) {
          private static final long serialVersionUID = 1L;

          @Override
          public boolean getDragEnabled() {
            return true;
          }
        };

    Point inTheSecondRow = new Point(10, items.getRowHeight() + items.getRowHeight() / 2);

    // Not selected: a drag from there selects rows, and drag and drop has no part in it.
    assertNull(DragStarts.at(items, inTheSecondRow, elsewhere));

    items.setRowSelectionInterval(1, 1);

    assertEquals(DragStarts.By.DRAG_ENABLED, by(items, inTheSecondRow));

    // Below its last row there is no cell.
    assertNull(DragStarts.at(items, new Point(10, items.getRowHeight() * 3 + 5), elsewhere));

    // One that selects one cell at a time drags from whichever cell is pressed.
    items.clearSelection();
    items.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);

    assertEquals(DragStarts.By.DRAG_ENABLED, by(items, inTheSecondRow));
  }

  // A text component drags only from inside its selection.
  @Test
  void aTextThatIsSetToDragStartsItOnlyFromInsideWhatIsSelected() {
    JTextField name =
        new JTextField("Temperature of the inlet") {
          private static final long serialVersionUID = 1L;

          @Override
          public boolean getDragEnabled() {
            return true;
          }
        };

    name.setSize(name.getPreferredSize());

    Point atTheStart = new Point(6, name.getHeight() / 2);
    Point atTheEnd = new Point(name.getWidth() - 6, name.getHeight() / 2);

    // Nothing selected: a drag selects.
    assertNull(DragStarts.at(name, atTheStart, elsewhere));

    name.select(0, 5);

    assertEquals(DragStarts.By.DRAG_ENABLED, by(name, atTheStart));
    assertNull(DragStarts.at(name, atTheEnd, elsewhere));
  }

  // A busy application's handler can have nothing to hand over: Swing then starts no drag and tells
  // nobody.
  @Test
  void aListThatIsSetToDragAndHandsNothingOverStartsNoDragAndDrop() {
    JList<String> parts =
        new JList<>(new String[] {"Pump", "Valve", "Tank"}) {
          private static final long serialVersionUID = 1L;

          @Override
          public boolean getDragEnabled() {
            return true;
          }
        };

    parts.setSize(120, 200);

    Point aRow = new Point(10, 10);

    assertEquals(DragStarts.By.DRAG_ENABLED, by(parts, aRow));

    // Swing asks the handler what it hands over before it starts anything, and starts nothing for
    // one that hands over nothing: the list then selects by the drag, as if it were not set.
    parts.setTransferHandler(handing(TransferHandler.NONE));

    assertNull(DragStarts.at(parts, aRow, elsewhere));

    parts.setTransferHandler(null);

    assertNull(DragStarts.at(parts, aRow, elsewhere));

    // The handler is the application's code, asked at a moment of the agent's choosing.
    parts.setTransferHandler(
        new TransferHandler() {
          private static final long serialVersionUID = 1L;

          @Override
          public int getSourceActions(JComponent component) {
            throw new IllegalStateException("not now");
          }
        });

    assertNull(DragStarts.at(parts, aRow, elsewhere));
  }

  // A component alone can't say which kind a drag is: the agent judged wrongly and things were done
  // twice.
  @Test
  void anApplicationsOwnDragIsToldByItsHandlerItsListenerAndAFarEndThatTakesDrops() {
    JLabel spare = new JLabel("Gasket");
    spare.setTransferHandler(handing(TransferHandler.COPY));
    spare.addMouseListener(new MouseAdapter() {});

    assertEquals(DragStarts.By.TRANSFER_HANDLER, onto(bin, spare));

    // A listener of the application's own that hears only the moves is one too.
    JLabel moved = new JLabel("Gasket");
    moved.setTransferHandler(handing(TransferHandler.MOVE));
    moved.addMouseMotionListener(new MouseMotionAdapter() {});

    assertEquals(DragStarts.By.TRANSFER_HANDLER, onto(bin, moved));
  }

  // The look and feel puts a handler on many components: it says nothing of the application's own
  // drag.
  @Test
  void aHandlerOfTheLookAndFeelsIsNoDragOfTheApplications() {
    // The handler a look and feel gives a list hands its selection to the clipboard, and a
    // listener of the application's own beside it is there for something else.
    JList<String> parts = new JList<>(new String[] {"Pump"});
    parts.addMouseListener(new MouseAdapter() {});
    parts.setSize(120, 40);

    assertNull(DragStarts.at(parts, new Point(10, 10), bin, takesDrops));
  }

  // A far end that takes no drops, or the source itself, is no drag and drop of the application's.
  @Test
  void aDragOntoWhatTakesNoDropsOrOntoTheComponentItselfIsNoDragOfTheApplications() {
    JPanel spare = new JPanel();
    spare.setTransferHandler(handing(TransferHandler.COPY));
    spare.addMouseListener(new MouseAdapter() {});

    JLabel inside = new JLabel("Gasket");
    spare.add(inside);

    assertNull(DragStarts.at(spare, new Point(2, 2), elsewhere, takesDrops));

    // A drag that ends on the component it began on, or inside it, is the kind a component
    // follows itself, though it takes drops.
    assertNull(DragStarts.at(spare, new Point(2, 2), spare, component -> true));
    assertNull(DragStarts.at(spare, new Point(2, 2), inside, component -> true));

    assertEquals(DragStarts.By.TRANSFER_HANDLER, onto(bin, spare));
  }

  private static TransferHandler handing(int sourceActions) {
    return new TransferHandler() {
      private static final long serialVersionUID = 1L;

      @Override
      public int getSourceActions(JComponent component) {
        return sourceActions;
      }
    };
  }

  /** How the agent tells that a drag from a component onto another one is drag and drop. */
  private DragStarts.By onto(Component droppedOn, Component pressed) {
    DragStarts.Ready ready = DragStarts.at(pressed, new Point(2, 2), droppedOn, takesDrops);

    assertNotNull(ready, "drag and drop stands ready from " + pressed + " onto " + droppedOn);

    return ready.by();
  }

  private DragStarts.By by(Component pressed, Point point) {
    DragStarts.Ready ready = DragStarts.at(pressed, point, elsewhere);

    assertNotNull(ready, "drag and drop stands ready at " + point + " of " + pressed);

    return ready.by();
  }
}
