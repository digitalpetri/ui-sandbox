package com.digitalpetri.swingagent.sample;

import java.awt.BorderLayout;
import java.awt.FlowLayout;
import java.awt.GridLayout;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import javax.swing.BorderFactory;
import javax.swing.JButton;
import javax.swing.JCheckBoxMenuItem;
import javax.swing.JMenu;
import javax.swing.JMenuBar;
import javax.swing.JMenuItem;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTable;
import javax.swing.ListSelectionModel;

/**
 * The items, and the properties of the selected one, in a panel that has a name.
 *
 * <p>Its command bar holds two menus that show an icon and nothing else: no name, no text, no
 * tooltip. Nothing but their position tells them apart, so a caller has to ask for the first or the
 * second menu within this panel.
 */
final class InventoryPanel extends JPanel {

  private final Inventory inventory;
  private final Journal journal;

  private final JTable items;
  private final ItemProperties properties;

  /**
   * @param inventory the items to show.
   * @param journal told what the user did here.
   * @param newItem opens the form that adds an item.
   */
  InventoryPanel(Inventory inventory, Journal journal, Runnable newItem) {
    super(new BorderLayout());

    this.inventory = inventory;
    this.journal = journal;

    this.items = new JTable(inventory);
    this.properties = new ItemProperties(inventory, journal::record);

    setName("Inventory");
    setBorder(BorderFactory.createTitledBorder("Items"));

    JPanel tables = new JPanel(new GridLayout(2, 1, 0, 6));
    tables.add(new JScrollPane(itemsTable()));
    tables.add(new JScrollPane(propertiesTable()));

    add(commandBar(newItem), BorderLayout.NORTH);
    add(tables, BorderLayout.CENTER);
    add(buttons(), BorderLayout.SOUTH);
  }

  /** The row of the selected item, or -1 if none is selected. */
  int selectedRow() {
    return items.getSelectedRow();
  }

  /** Calls {@code listener} whenever another item, or none, becomes the selected one. */
  void onSelectionChange(Runnable listener) {
    items.getSelectionModel().addListSelectionListener(event -> listener.run());
  }

  void deleteSelected() {
    int row = items.getSelectedRow();

    if (row >= 0) {
      journal.record("Deleted " + inventory.item(row).name());
      inventory.remove(row);
    }
  }

  /** A tool bar built on a menu bar, the way docking frameworks build theirs. */
  private JMenuBar commandBar(Runnable newItem) {
    JMenuItem newItemEntry = new JMenuItem("New Item…");
    newItemEntry.addActionListener(event -> newItem.run());

    JMenu add = new JMenu();
    add.setIcon(Glyph.PLUS);
    add.add(newItemEntry);

    JCheckBoxMenuItem showIdentifiers = new JCheckBoxMenuItem("Show Identifiers");
    showIdentifiers.addActionListener(
        event -> properties.setIdentifiersShown(showIdentifiers.isSelected()));

    JMenu options = new JMenu();
    options.setIcon(Glyph.BARS);
    options.add(showIdentifiers);

    JMenuBar bar = new JMenuBar();
    bar.add(add);
    bar.add(options);

    return bar;
  }

  private JTable itemsTable() {
    items.setName("itemsTable");
    items.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);

    items
        .getSelectionModel()
        .addListSelectionListener(event -> properties.show(items.getSelectedRow()));

    items.addMouseListener(
        new MouseAdapter() {
          @Override
          public void mouseClicked(MouseEvent e) {
            int row = items.rowAtPoint(e.getPoint());

            if (e.getClickCount() == 2 && row >= 0) {
              journal.note("Opened: " + inventory.item(row).name());
            }
          }
        });

    return items;
  }

  private JTable propertiesTable() {
    JTable table = new JTable(properties);
    table.setName("properties");
    table.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);

    // An edit left open when the user clicks elsewhere is kept, not thrown away.
    table.putClientProperty("terminateEditOnFocusLost", Boolean.TRUE);

    return table;
  }

  private JPanel buttons() {
    JButton refresh = new JButton("Refresh");
    refresh.addActionListener(event -> journal.record("Refreshed from items"));

    JPanel buttons = new JPanel(new FlowLayout(FlowLayout.LEFT));
    buttons.add(refresh);
    buttons.add(new Swatch(journal::note));

    return buttons;
  }
}
