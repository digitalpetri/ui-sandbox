package com.digitalpetri.swingagent.ui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;

/**
 * An action whose queued work ends the JVM is answered as the JVM begins to end, as it was before
 * actions waited for a turn of the event thread: the event thread, inside {@code System.exit},
 * never takes the turn, and a wait for it would last until the JVM was gone. Each case runs {@link
 * EndsTheJvm} in a JVM of its own, which shows no window.
 */
class AnActionWhoseWorkEndsTheJvmTest {

  /**
   * Turn bound used in the child JVM: wide enough that cold classloading and scheduler stalls on a
   * loaded runner stay far below it, while still distinguishing an answer woken by the shutdown
   * hook from one that waited out the turn.
   */
  private static final long TURN_BOUND_MS = 10_000;

  /**
   * How long the child JVM's shutdown hook waits for the answer if it has not been printed yet:
   * half of {@link #TURN_BOUND_MS}, so without {@link PaintTurn}'s shutdown hook the JVM halts
   * before the turn ends and no answer is printed. Once the answer is printed, a latch releases the
   * hook immediately.
   */
  private static final long SHORTER_THAN_THE_TURN_MS = TURN_BOUND_MS / 2;

  // Work an action queued called System.exit: the wait for a turn outlasted the JVM and the answer
  // was lost.
  @Test
  void anApplicationWhoseShutdownHookEndsBeforeTheTurnsBoundStillHasItsActionAnswered()
      throws Exception {

    Ended ended = run(SHORTER_THAN_THE_TURN_MS, TURN_BOUND_MS);

    assertTrue(ended.answered(), "the action was not answered: " + ended);
    assertEquals("click", ended.action(), ended.toString());
    assertTrue(
        ended.tookMs() < TURN_BOUND_MS,
        "the answer waited out the turn as the JVM ended: " + ended);
  }

  // A wait for a turn must not hold a JVM that is ending past the application's own shutdown hooks.
  @Test
  void anApplicationWithNoSlowShutdownHookEndsAsItWouldWithNoAgentWaiting() throws Exception {
    // Whether the answer is printed before the JVM halts is a race, with the agent's turn or
    // without it. What holds is that the JVM ends, and by its own exit.
    Ended ended = run(0, TURN_BOUND_MS);

    assertEquals(0, ended.exitStatus(), ended.toString());
  }

  /**
   * What became of one run: whether the action was answered, how, after how long, and how the JVM
   * ended.
   */
  private record Ended(
      boolean answered, String action, long tookMs, int exitStatus, List<String> said) {}

  private static Ended run(long hookMs, long turnBoundMs) throws IOException, InterruptedException {
    List<String> command = new ArrayList<>();

    command.add(ProcessHandle.current().info().command().orElseThrow());
    command.add("-Djava.awt.headless=true");
    command.add("-Dapple.awt.UIElement=true");
    command.add("-Dswing.defaultlaf=javax.swing.plaf.metal.MetalLookAndFeel");
    command.add("-cp");
    command.add(System.getProperty("java.class.path"));
    command.add(EndsTheJvm.class.getName());
    command.add(String.valueOf(hookMs));
    command.add(String.valueOf(turnBoundMs));

    Process process =
        new ProcessBuilder(command).redirectError(ProcessBuilder.Redirect.INHERIT).start();

    List<String> said = new ArrayList<>();

    try (BufferedReader out =
        new BufferedReader(
            new InputStreamReader(process.getInputStream(), StandardCharsets.UTF_8))) {
      for (String line = out.readLine(); line != null; line = out.readLine()) {
        said.add(line);
      }
    }

    if (!process.waitFor(30, TimeUnit.SECONDS)) {
      process.destroyForcibly();

      throw new AssertionError("the JVM did not end by itself: it said " + said);
    }

    Ended ended = new Ended(false, "", -1, process.exitValue(), said);

    for (String line : said) {
      if (line.startsWith(EndsTheJvm.ANSWERED)) {
        String[] words = line.substring(EndsTheJvm.ANSWERED.length()).split(" ");

        ended = new Ended(true, words[0], Long.parseLong(words[2]), process.exitValue(), said);
      }
    }

    System.out.println("a shutdown hook of " + hookMs + " ms: " + ended);

    return ended;
  }
}
