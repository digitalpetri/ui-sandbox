package com.digitalpetri.swingagent.ui;

import static com.digitalpetri.swingagent.ui.Failures.assertFails;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;

import com.digitalpetri.swingagent.ui.ToolException.Code;
import java.util.List;
import java.util.Map;
import javax.swing.JTree;
import javax.swing.tree.DefaultMutableTreeNode;
import javax.swing.tree.TreePath;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class TreesTest {

  private JTree tree;

  @BeforeEach
  void buildTree() {
    DefaultMutableTreeNode line1 = new DefaultMutableTreeNode("Line 1");
    line1.add(new DefaultMutableTreeNode("Motor A"));
    line1.add(new DefaultMutableTreeNode("Motor B"));

    DefaultMutableTreeNode line2 = new DefaultMutableTreeNode("Line 2");
    line2.add(new DefaultMutableTreeNode("Pump"));
    line2.add(new DefaultMutableTreeNode("Pump"));

    DefaultMutableTreeNode plant = new DefaultMutableTreeNode("Plant");
    plant.add(line1);
    plant.add(line2);

    tree = new JTree(plant);
    tree.collapseRow(1);
  }

  // A path is found in the tree's model, not among the rows that show, and finding it expands
  // nothing.
  @Test
  void followsAPathThroughTheModelWhetherOrNotItIsExpanded() throws ToolException {
    Trees.Resolution resolution = Trees.resolve(tree, List.of("Plant", "Line 1", "Motor B"));
    TreePath path = resolution.path();

    assertNotNull(path);
    assertEquals(List.of("Plant", "Line 1", "Motor B"), Trees.texts(tree, path));
    assertFalse(tree.isExpanded(path.getParentPath()), "resolving does not expand");
  }

  // Two siblings of one text are ambiguous: acting on the first would act on what may not be meant.
  @Test
  void siblingsWithOneTextCannotBeToldApartByPath() {
    Map<?, ?> error =
        assertFails(Code.AMBIGUOUS, () -> Trees.resolve(tree, List.of("Plant", "Line 2", "Pump")));

    assertEquals(List.of("Plant", "Line 2", "Pump"), error.get("path"));
  }

  // A tree whose root is hidden is addressed from its first visible level, as a person sees it.
  @Test
  void aHiddenRootIsNotPartOfThePath() throws ToolException {
    tree.setRootVisible(false);

    TreePath path = Trees.resolve(tree, List.of("Line 1", "Motor A")).path();

    assertNotNull(path);
    assertEquals(List.of("Line 1", "Motor A"), Trees.texts(tree, path));
  }
}
