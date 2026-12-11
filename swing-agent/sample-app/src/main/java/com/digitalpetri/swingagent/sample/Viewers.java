package com.digitalpetri.swingagent.sample;

import java.io.BufferedOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Starts viewers and keeps them up to date.
 *
 * <p>A viewer is a second application: {@link SampleViewer}, in a JVM of its own, started with the
 * Java and the class path this application runs on, the way an application starts its client. It
 * gets this application's environment as it is, with nothing added and nothing taken away, so
 * whatever the environment gives one JVM it gives both.
 *
 * <p>The items go to a viewer through its standard input, and its standard input is all that ties
 * it to this application: when the application ends, however it ends, the viewer's input ends and
 * the viewer closes.
 *
 * <p>Nothing here waits for a viewer on the event dispatch thread. A viewer that has stopped
 * reading holds up the other viewers and nothing else.
 */
final class Viewers {

  /** A viewer and the way to tell it something. */
  private record Viewer(Process process, DataOutputStream feed) {}

  private final ProcessBuilder.Redirect output;

  /** The viewers that are open. Only the feeding thread touches it. */
  private final List<Viewer> viewers = new ArrayList<>();

  private final AtomicInteger started = new AtomicInteger();

  /**
   * One thread, which is made when the first viewer is started: an application that starts none has
   * none.
   */
  private final ExecutorService feeding =
      Executors.newSingleThreadExecutor(work -> {
        Thread thread = new Thread(work, "sample-viewer-feed");
        thread.setDaemon(true);

        return thread;
      });

  /**
   * @param output where a viewer's standard output goes: to this application's, or to whoever
   *     starts it.
   */
  Viewers(ProcessBuilder.Redirect output) {
    this.output = output;
  }

  /**
   * What starts a viewer: the Java this application runs on, its class path, and the viewer's own
   * main.
   */
  static List<String> command() {
    return List.of(
        Path.of(System.getProperty("java.home"), "bin", "java").toString(),
        "-cp",
        System.getProperty("java.class.path"),
        SampleViewer.class.getName());
  }

  /**
   * Starts a viewer and shows it the items.
   *
   * @return the viewer's process.
   * @throws IOException if the JVM can't be started.
   */
  Process open(List<Item> items) throws IOException {
    ProcessBuilder launch = new ProcessBuilder(command());

    launch.redirectOutput(output);
    launch.redirectError(ProcessBuilder.Redirect.INHERIT);

    Process process = launch.start();

    Viewer viewer =
        new Viewer(
            process, new DataOutputStream(new BufferedOutputStream(process.getOutputStream())));

    started.incrementAndGet();

    List<Item> copy = List.copyOf(items);
    submitFeedWork(() -> {
      viewers.add(viewer);

      tell(copy);
    });

    return process;
  }

  /** Shows every open viewer the items. Returns at once. */
  void show(List<Item> items) {
    if (started.get() > 0) {
      List<Item> copy = List.copyOf(items);

      submitFeedWork(() -> tell(copy));
    }
  }

  private void submitFeedWork(Runnable work) {
    SampleApp.workStarted();
    try {
      feeding.execute(() -> {
        try {
          work.run();
        } finally {
          SampleApp.workFinished();
        }
      });
    } catch (RuntimeException | Error e) {
      SampleApp.workFinished();
      throw e;
    }
  }

  /** Ends every viewer's input, which closes it. */
  void close() {
    feeding.execute(() -> {
      for (Viewer viewer : viewers) {
        try {
          viewer.feed().close();
        } catch (IOException e) {
          // It had closed already.
        }
      }

      viewers.clear();
    });
  }

  private void tell(List<Item> items) {
    for (Iterator<Viewer> each = viewers.iterator(); each.hasNext(); ) {
      Viewer viewer = each.next();

      try {
        ViewerFeed.send(viewer.feed(), items);
      } catch (IOException e) {
        // Someone closed that viewer. It is not told again.
        each.remove();
      }
    }
  }
}
