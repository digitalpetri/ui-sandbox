package com.digitalpetri.swingagent.ui;

import java.awt.Component;
import java.awt.KeyboardFocusManager;
import java.awt.Rectangle;
import java.awt.Window;
import java.util.ArrayList;
import java.util.List;
import org.jspecify.annotations.Nullable;

/**
 * The top of what the agent looks at. In an application that is its windows.
 *
 * <p>This is an interface because a JVM without a display can't create a window. A test puts a
 * panel in a window's place and exercises everything beneath it.
 */
interface Roots {

  /**
   * The top-level components that are showing, in a stable order. Call on the event dispatch
   * thread.
   */
  List<Component> showing();

  /**
   * Whether anything is displayable at all. If nothing is, nothing can be showing, and asking the
   * event thread would only keep alive a thread the application is done with. Callable from any
   * thread.
   */
  boolean anyDisplayable();

  /**
   * Whether real input aimed at a top-level component would reach it now, rather than whatever else
   * is in front. Call on the event dispatch thread.
   *
   * @param top the top-level component the input is meant for; null if any window of this JVM will
   *     do.
   */
  boolean isActive(@Nullable Component top);

  /**
   * Whether a top-level component was the active one as an action at it was planned, before
   * anything was done to bring it to the front. Call on the event dispatch thread.
   *
   * @param top the top-level component the input is meant for; null if any window of this JVM will
   *     do.
   */
  default boolean isActiveAsPlanned(@Nullable Component top) {
    return isActive(top);
  }

  /**
   * The rectangle that covers every screen, or null where there is none. What hangs over its edge
   * can't be seen, whatever the window it is in has room for.
   */
  default @Nullable Rectangle display() {
    return Screenshots.displayOrNull();
  }

  /** The windows of this JVM. */
  Roots WINDOWS =
      new Roots() {

        @Override
        public List<Component> showing() {
          List<Component> showing = new ArrayList<>();

          for (Window window : Window.getWindows()) {
            if (window.isShowing()) {
              showing.add(window);
            }
          }

          return showing;
        }

        @Override
        public boolean anyDisplayable() {
          for (Window window : Window.getWindows()) {
            if (window.isDisplayable()) {
              return true;
            }
          }

          return false;
        }

        @Override
        public boolean isActive(@Nullable Component top) {
          Window active = KeyboardFocusManager.getCurrentKeyboardFocusManager().getActiveWindow();

          if (active == null || !(top instanceof Window window)) {
            return active != null;
          }

          // A popup is never active itself; the window that owns it is.
          for (Window w = window; w != null; w = w.getOwner()) {
            if (w == active) {
              return true;
            }
          }

          return false;
        }
      };
}
