package com.digitalpetri.swingagent.integration;

import java.awt.EventQueue;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Files;
import java.nio.file.Path;
import javax.swing.JFrame;
import javax.swing.JLabel;

/**
 * A launcher that starts the sample application the way a launcher starts a larger one: it has an
 * event thread of its own first, perhaps a window of its own, and only later makes the class loader
 * that holds the application and starts it there.
 *
 * <p>The agent starts when the event thread exists, which is before the application's class loader
 * does. So the class loader the event thread carries then is the launcher's, and has none of the
 * application's classes. A plugin that links against the application has to be given the
 * application's loader, which is there only once the application is.
 */
public final class LaunchedInAChildLoader {

  private static final String APPLICATION = "com.digitalpetri.swingagent.sample.SampleApp";

  private LaunchedInAChildLoader() {}

  /**
   * @param args {@code --application <jar>}: the sample application's jar, which is not on this
   *     launcher's class path; {@code --wait-ms <n>}: how long the launcher is up before it starts
   *     the application; {@code --start-when <file>}: starts the application when that file is
   *     there, in place of a time; {@code --launcher-window}: shows a window of the launcher's own
   *     meanwhile. Whatever else it is given it leaves alone.
   */
  public static void main(String[] args) throws Exception {
    Path jar = Path.of(option(args, "--application", ""));
    long waitMs = Long.parseLong(option(args, "--wait-ms", "3000"));
    String startWhen = option(args, "--start-when", "");
    boolean ownWindow = has(args, "--launcher-window");

    // The launcher's own turn of the event thread: the thread exists from here on, with the
    // launcher's class
    // loader, and the agent starts.
    EventQueue.invokeAndWait(() -> {
      ClassLoader carried = Thread.currentThread().getContextClassLoader();

      System.out.println(
          "launcher|event-thread-has-application|"
              + (carried != null
                  && carried.getResource(APPLICATION.replace('.', '/') + ".class") != null));

      if (ownWindow) {
        new Splash().setVisible(true);
      }
    });

    if (startWhen.isEmpty()) {
      Thread.sleep(waitMs);
    } else {
      while (!Files.exists(Path.of(startWhen))) {
        Thread.sleep(50);
      }
    }

    // Now the application, in a loader of its own, as a launcher that fetched it would have it.
    URLClassLoader application =
        new URLClassLoader(
            new URL[] {jar.toUri().toURL()}, LaunchedInAChildLoader.class.getClassLoader());

    application
        .loadClass(APPLICATION)
        .getMethod("main", String[].class)
        .invoke(null, (Object) new String[0]);

    System.out.println("launcher|started");
  }

  /**
   * The launcher's own window, of a class from the launcher's class loader: what shows while it
   * fetches.
   */
  private static final class Splash extends JFrame {

    private static final long serialVersionUID = 1L;

    Splash() {
      super("Launcher");

      add(new JLabel("Starting…"));
      setSize(240, 80);
      setLocation(40, 600);
    }
  }

  private static boolean has(String[] args, String name) {
    for (String arg : args) {
      if (arg.equals(name)) {
        return true;
      }
    }

    return false;
  }

  private static String option(String[] args, String name, String otherwise) {
    for (int i = 0; i + 1 < args.length; i++) {
      if (args[i].equals(name)) {
        return args[i + 1];
      }
    }

    return otherwise;
  }
}
