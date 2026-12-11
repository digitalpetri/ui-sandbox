package com.digitalpetri.swingagent.server;

import com.digitalpetri.swingagent.protocol.Fields;
import com.digitalpetri.swingagent.protocol.Mcp;
import com.digitalpetri.swingagent.ui.SwingDriver;
import java.awt.GraphicsConfiguration;
import java.awt.GraphicsEnvironment;
import java.awt.Rectangle;
import java.awt.Window;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import javax.swing.JDialog;
import javax.swing.JFrame;
import javax.swing.JWindow;
import javax.swing.LookAndFeel;
import javax.swing.UIManager;
import org.jspecify.annotations.Nullable;

/**
 * Which JVM the agent is in, for a caller that finds more than one agent and has to tell them
 * apart.
 *
 * <p>Where every JVM of a container is given the agent, each one with a UI serves on a port of its
 * own, and a port says nothing of who took it. So the answer to {@code server/discover} says who.
 * It is read once, when the server starts, from the process itself: nothing here asks the event
 * thread anything, and nothing of the application's windows is in it.
 *
 * @param pid the process id.
 * @param main the main class or the jar the JVM was started with, as the JVM has it; null if it has
 *     none, as when a launcher of the application's own creates the JVM.
 * @param executable the program the process runs, usually a {@code java}; null if the system does
 *     not say.
 * @param startedAtEpochMs when the process started, in milliseconds since 1970; null if the system
 *     does not say.
 */
record Jvm(
    long pid, @Nullable String main, @Nullable String executable, @Nullable Long startedAtEpochMs) {

  /**
   * The key under which the answer to {@code server/discover} carries this in its {@code _meta}.
   */
  static final String META_KEY = Mcp.JVM;

  /** This JVM. */
  static Jvm current() {
    ProcessHandle process = ProcessHandle.current();
    ProcessHandle.Info info = process.info();

    return new Jvm(
        process.pid(),
        mainOf(System.getProperty("sun.java.command")),
        info.command().orElse(null),
        info.startInstant().map(Instant::toEpochMilli).orElse(null));
  }

  /**
   * The main class or the jar out of what the JVM says it was started with, which is that followed
   * by the application's arguments. The arguments are left out: they are the application's, and can
   * hold what it was told in confidence.
   *
   * @param command the JVM's {@code sun.java.command}, or null.
   */
  static @Nullable String mainOf(@Nullable String command) {
    if (command == null || command.isBlank()) {
      return null;
    }

    String started = command.strip();

    int space = started.indexOf(' ');
    String first = space < 0 ? started : started.substring(0, space);

    // A class name holds no space and no path, so the first word is all of it. So is a jar whose
    // path holds
    // no space.
    boolean isPath = first.indexOf('/') >= 0 || first.indexOf('\\') >= 0;

    if (!isPath || first.endsWith(".jar")) {
      return first;
    }

    // What is left is a path with a space in it: a jar, taken up to where its name ends. Nothing
    // that comes
    // after the first word of a class's command is ever looked at, so no argument is taken for a
    // jar.
    for (int jar = started.indexOf(".jar"); jar >= 0; jar = started.indexOf(".jar", jar + 1)) {
      int end = jar + ".jar".length();

      if (end == started.length() || started.charAt(end) == ' ') {
        return started.substring(0, end);
      }
    }

    return first;
  }

  /**
   * As the answer to {@code server/discover} gives it: what is not known is left out.
   *
   * <p>Beside who the JVM is, it says what it is and what it is on, which a caller otherwise learns
   * only from a picture: the Java it runs, the system, and the display. The display is asked for
   * each time, since it can change, and only once the application has a window: before that, asking
   * would be the first to ask, and would settle for the application how its graphics are set up.
   *
   * @param ownDisplay whether the application's launcher has said that the display is the
   *     application's own.
   */
  Map<String, Object> described(boolean ownDisplay) {
    Map<String, Object> described = new LinkedHashMap<>();

    described.put(Fields.PID, pid);

    if (main != null) {
      described.put("main", main);
    }

    if (executable != null) {
      described.put("executable", executable);
    }

    if (startedAtEpochMs != null) {
      described.put("startedAtEpochMs", startedAtEpochMs);
    }

    described.put(Fields.JAVA, System.getProperty("java.version"));
    described.put(Fields.OS, System.getProperty("os.name") + " " + System.getProperty("os.arch"));
    described.put(Fields.DISPLAY, display(ownDisplay));

    String lookAndFeel = lookAndFeel();

    if (lookAndFeel != null) {
      described.put(Fields.LOOK_AND_FEEL, lookAndFeel);
    }

    return described;
  }

  /**
   * The class of the look and feel, once the application has a window of Swing's, and null before.
   *
   * <p>Swing installs a look and feel when its first component is made: the one the application
   * chose, or its default. Asked before that, the agent would be what installs the default, in an
   * application that has yet to choose. A frame, a dialog or a window of Swing's makes a root pane
   * as it is constructed, so with one of them there, asking only reads. The class's name is given
   * and nothing of the look and feel is called: it can be the application's own.
   */
  private static @Nullable String lookAndFeel() {
    for (Window window : Window.getWindows()) {
      if (window instanceof JFrame || window instanceof JDialog || window instanceof JWindow) {
        LookAndFeel installed = UIManager.getLookAndFeel();

        return installed != null ? installed.getClass().getName() : null;
      }
    }

    return null;
  }

  /**
   * The display the application is on: whose it is, and, once the application has a window, how AWT
   * sees it.
   */
  private static Map<String, Object> display(boolean ownDisplay) {
    Map<String, Object> display = new LinkedHashMap<>();

    display.put(Fields.OWN, ownDisplay);

    // A JVM with no display at all never has a window, and that can be said at once. Whether it has
    // one was
    // settled when AWT made the event thread, which exists by the time anything is asked of the
    // agent.
    if (GraphicsEnvironment.isHeadless()) {
      display.put("headless", true);

      return display;
    }

    if (Window.getWindows().length > 0) {
      GraphicsEnvironment graphics = GraphicsEnvironment.getLocalGraphicsEnvironment();
      GraphicsConfiguration screen = graphics.getDefaultScreenDevice().getDefaultConfiguration();

      Rectangle bounds = screen.getBounds();

      // In AWT's units, which are every coordinate the agent gives, and how many of the display's
      // pixels
      // one of them is. These are of AWT's default screen.
      display.put("origin", List.of(bounds.x, bounds.y));
      display.put(Fields.SIZE, List.of(bounds.width, bounds.height));
      display.put(Fields.SCALE, screen.getDefaultTransform().getScaleX());

      // And the rectangle that covers every screen, which is what a picture of the display covers
      // and what
      // the agent cuts every rectangle to. With one screen it is that screen's. With a second one
      // to the
      // left or above, it begins left of or above zero.
      Rectangle every = SwingDriver.everyScreen();

      if (every != null) {
        display.put("screens", graphics.getScreenDevices().length);
        display.put("everyScreen", List.of(every.x, every.y, every.width, every.height));
      }
    }

    return display;
  }
}
