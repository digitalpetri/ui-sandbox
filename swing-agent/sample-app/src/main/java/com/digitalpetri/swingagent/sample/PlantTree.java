package com.digitalpetri.swingagent.sample;

import java.util.StringJoiner;
import java.util.function.Consumer;
import javax.swing.JTree;
import javax.swing.Timer;
import javax.swing.event.TreeExpansionEvent;
import javax.swing.event.TreeWillExpandListener;
import javax.swing.tree.DefaultMutableTreeNode;
import javax.swing.tree.DefaultTreeModel;
import javax.swing.tree.TreePath;

/**
 * Builds the tree of the plant. One of its nodes, {@code Remote}, loads its children a moment after
 * it is expanded.
 */
final class PlantTree {

  private static final int LAZY_LOAD_DELAY_MS = 400;

  private PlantTree() {}

  /**
   * @param report told the path of each node the user selects.
   */
  static JTree create(Consumer<String> report) {
    DefaultMutableTreeNode line1 = new DefaultMutableTreeNode("Line 1");
    line1.add(new DefaultMutableTreeNode("Motor A"));
    line1.add(new DefaultMutableTreeNode("Motor B"));

    DefaultMutableTreeNode line2 = new DefaultMutableTreeNode("Line 2");
    line2.add(new DefaultMutableTreeNode("Pump"));
    line2.add(new DefaultMutableTreeNode("Valve"));

    // Says it has children, but has none until a moment after it is first expanded.
    DefaultMutableTreeNode remote =
        new DefaultMutableTreeNode("Remote", true) {
          @Override
          public boolean isLeaf() {
            return false;
          }
        };

    DefaultMutableTreeNode plant = new DefaultMutableTreeNode("Plant");
    plant.add(line1);
    plant.add(line2);
    plant.add(remote);

    DefaultTreeModel model = new DefaultTreeModel(plant);

    JTree tree = new JTree(model);
    tree.setName("plantTree");
    tree.collapseRow(1);

    tree.addTreeSelectionListener(event -> {
      TreePath path = tree.getSelectionPath();

      if (path != null) {
        report.accept("Selected: " + describe(path));
      }
    });

    tree.addTreeWillExpandListener(
        new TreeWillExpandListener() {
          private boolean remoteLoading;

          @Override
          public void treeWillExpand(TreeExpansionEvent event) {
            if (event.getPath().getLastPathComponent() == remote
                && remote.getChildCount() == 0
                && !remoteLoading) {
              remoteLoading = true;
              SampleApp.workStarted();

              Timer load =
                  new Timer(
                      LAZY_LOAD_DELAY_MS,
                      e -> {
                        try {
                          model.insertNodeInto(new DefaultMutableTreeNode("Sensor 1"), remote, 0);
                          tree.expandPath(new TreePath(remote.getPath()));
                        } finally {
                          remoteLoading = false;
                          SampleApp.workFinished();
                        }
                      });

              load.setRepeats(false);
              load.start();
            }
          }

          @Override
          public void treeWillCollapse(TreeExpansionEvent event) {}
        });

    return tree;
  }

  private static String describe(TreePath path) {
    StringJoiner text = new StringJoiner(" / ");

    for (Object node : path.getPath()) {
      text.add(String.valueOf(node));
    }

    return text.toString();
  }
}
