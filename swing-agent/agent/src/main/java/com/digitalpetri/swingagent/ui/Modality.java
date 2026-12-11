package com.digitalpetri.swingagent.ui;

import java.awt.Dialog;
import java.awt.Window;
import java.util.ArrayList;
import java.util.List;
import org.jspecify.annotations.Nullable;

/** Works out which windows a modal dialog shuts the user out of. */
final class Modality {

  private Modality() {}

  static List<Dialog> showingModalDialogs() {
    List<Dialog> dialogs = new ArrayList<>();

    for (Window window : Window.getWindows()) {
      if (window instanceof Dialog dialog && dialog.isShowing() && dialog.isModal()) {
        dialogs.add(dialog);
      }
    }

    return dialogs;
  }

  /**
   * The modal dialog that keeps a user from reaching {@code target}, or null if nothing does.
   *
   * <p>AWT keeps this to itself, so this reconstructs it: a modal dialog blocks every window
   * outside its own ownership chain. Two modal dialogs that don't own one another block in the
   * order they were shown, which isn't observable from here; in that case this reports no blocker
   * rather than risk a false one.
   */
  static @Nullable Dialog blockerOf(@Nullable Window target) {
    if (target == null || target.getModalExclusionType() != Dialog.ModalExclusionType.NO_EXCLUDE) {
      return null;
    }

    boolean targetIsModal = target instanceof Dialog dialog && dialog.isModal();

    for (Dialog dialog : showingModalDialogs()) {
      if (dialog == target || isOwnedBy(target, dialog)) {
        continue;
      }

      if (targetIsModal && !isOwnedBy(dialog, target)) {
        continue;
      }

      return dialog;
    }

    return null;
  }

  private static boolean isOwnedBy(Window window, Window owner) {
    for (Window w = window.getOwner(); w != null; w = w.getOwner()) {
      if (w == owner) {
        return true;
      }
    }

    return false;
  }
}
