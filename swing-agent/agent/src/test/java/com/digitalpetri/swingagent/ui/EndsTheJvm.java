package com.digitalpetri.swingagent.ui;

import java.awt.EventQueue;
import java.awt.FlowLayout;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import javax.swing.JButton;

/**
 * An application whose button ends the JVM in work it leaves queued, as one does whose window's
 * closing is heard a moment later, with a shutdown hook of its own that takes a while. Run in a JVM
 * of its own, it presses the button through the agent and says whether, and when, it was answered.
 *
 * <p>{@code java EndsTheJvm <how long its shutdown hook waits, in ms> [turn bound, in ms]}
 */
public final class EndsTheJvm {

  /** What it prints once it is answered, before the time it took. */
  static final String ANSWERED = "answered ";

  private EndsTheJvm() {}

  /**
   * @param args how long the application's shutdown hook waits for the answer, in milliseconds, and
   *     optionally the paint turn's bound in milliseconds.
   * @throws Exception if the stage can't be shown.
   */
  public static void main(String[] args) throws Exception {
    long hookMs = Long.parseLong(args[0]);
    long turnBoundMs = args.length > 1 ? Long.parseLong(args[1]) : PaintTurn.MOST_MS;
    PaintTurn.mostMs = turnBoundMs;

    Stage stage = Stage.open();

    stage.window(
        "Ends",
        content -> {
          JButton end = new JButton("End");
          end.setName("end");
          end.addActionListener(event -> EventQueue.invokeLater(() -> System.exit(0)));

          content.setLayout(new FlowLayout());
          content.add(end);
        });

    CountDownLatch answered = new CountDownLatch(1);

    Runtime.getRuntime()
        .addShutdownHook(
            new Thread(() -> {
              if (hookMs > 0) {
                try {
                  answered.await(hookMs, TimeUnit.MILLISECONDS);
                } catch (InterruptedException e) {
                  Thread.currentThread().interrupt();
                }
              }
            }));

    long began = System.nanoTime();

    Map<String, Object> done =
        stage
            .driver()
            .perform(
                Stage.arguments(
                    "action",
                    "click",
                    "query",
                    Stage.map("name", "end"),
                    "method",
                    "component",
                    "timeout_ms",
                    (int) Math.max(5_000, turnBoundMs + 5_000)));

    System.out.println(
        ANSWERED + done.get("action") + " after " + (System.nanoTime() - began) / 1_000_000);
    System.out.flush();
    answered.countDown();

    // The queued work ends the JVM long before this does.
    Thread.sleep(10_000);
  }
}
