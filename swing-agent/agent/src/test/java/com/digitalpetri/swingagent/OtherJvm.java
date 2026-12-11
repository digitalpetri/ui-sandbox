package com.digitalpetri.swingagent;

import java.awt.EventQueue;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

/**
 * A second JVM, for what one JVM can't show about itself: a JVM in which nothing has touched AWT.
 */
public final class OtherJvm implements AutoCloseable {

  private final Process process;
  private final BufferedReader answers;

  private OtherJvm(Process process) {
    this.process = process;
    this.answers =
        new BufferedReader(new InputStreamReader(process.getInputStream(), StandardCharsets.UTF_8));
  }

  /**
   * Runs in the other JVM.
   *
   * @param args what to do: {@code event-thread} says whether the agent finds an event thread,
   *     starts one, and says again.
   * @throws Exception if the event thread can't be started.
   */
  public static void main(String[] args) throws Exception {
    switch (args[0]) {
      case "event-thread" -> {
        // Nothing here has touched AWT yet. Looking must not change that.
        say("found=" + Agent.hasEventThread());
        say("found=" + Agent.hasEventThread() + " awt-threads=" + awtThreads());

        EventQueue.invokeAndWait(() -> {});

        say("found=" + Agent.hasEventThread());
        System.exit(0);
      }
      default -> throw new IllegalArgumentException(args[0]);
    }
  }

  /** Starts the other JVM, on the Java and the class path of this one. */
  static OtherJvm start(String... arguments) throws IOException {
    List<String> command = new ArrayList<>();

    command.add(ProcessHandle.current().info().command().orElseThrow());
    command.add("-Djava.awt.headless=true");
    command.add("-cp");
    command.add(System.getProperty("java.class.path"));
    command.add(OtherJvm.class.getName());
    command.addAll(List.of(arguments));

    return new OtherJvm(
        new ProcessBuilder(command).redirectError(ProcessBuilder.Redirect.INHERIT).start());
  }

  /** The next line the other JVM says. */
  String answer() throws IOException {
    String line = answers.readLine();

    if (line == null) {
      throw new IOException("the other JVM ended without an answer");
    }

    return line;
  }

  /** Ends the other JVM by ending its input, and waits until it is gone. */
  @Override
  public void close() throws IOException {
    process.getOutputStream().close();

    try {
      if (!process.waitFor(20, TimeUnit.SECONDS)) {
        process.destroyForcibly();
      }
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      process.destroyForcibly();
    }
  }

  private static void say(String line) {
    System.out.println(line);
    System.out.flush();
  }

  private static List<String> awtThreads() {
    return Thread.getAllStackTraces().keySet().stream()
        .map(Thread::getName)
        .filter(name -> name.startsWith("AWT-"))
        .sorted()
        .toList();
  }
}
