package com.digitalpetri.swingagent.ui;

import static com.digitalpetri.swingagent.ui.Stage.arguments;
import static com.digitalpetri.swingagent.ui.Stage.map;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.EventQueue;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

/**
 * What every tool answers when nothing is showing: no event thread is running, or no window is
 * displayable. Each has an answer that needs no event thread, and gives it without posting
 * anything.
 */
class NothingShowingTest {

  /** A driver for this JVM's own windows, of which a JVM without a display has none. */
  private final SwingDriver driver = new SwingDriver();

  // Work posted to an event thread with nothing displayable keeps it alive: a polling client kept a
  // JVM from ending.
  @Test
  void noneOfItPostsToTheEventThreadEvenWhileOneIsRunning() throws Exception {
    // An event thread with nothing displayable: the state an application is in just after its last
    // window is
    // disposed. It ends by itself in about a second, unless something keeps giving it work.
    AtomicInteger ticks = new AtomicInteger();

    EventQueue.invokeAndWait(ticks::incrementAndGet);

    assertTrue(Edt.isRunning());

    long polled = System.nanoTime();

    while (Edt.isRunning() && (System.nanoTime() - polled) / 1_000_000 < 3000) {
      driver.observe(arguments());
      driver.locate(arguments("query", map("role", "frame")));
      driver.settle(arguments());

      Thread.sleep(50);
    }

    assertFalse(Edt.isRunning(), "a client that kept polling kept the event thread alive");
  }
}
