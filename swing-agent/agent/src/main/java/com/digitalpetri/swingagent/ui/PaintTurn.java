package com.digitalpetri.swingagent.ui;

import java.awt.Component;
import java.awt.Toolkit;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import javax.swing.RepaintManager;
import org.jspecify.annotations.Nullable;

/**
 * The turn of the event thread that a call which acted is answered after, so that a picture of the
 * display taken once the answer is in shows what the call did.
 *
 * <p>What a call changes is painted later than it is done. A component that is told its new colour
 * asks to be repainted, and the event thread paints it in a turn of its own, queued behind whatever
 * the call queued there: so an answer that leaves as the call's work ends can be read, and a
 * picture taken, before the paint. Even then the window system may hold what was painted back for a
 * while, as X11's toolkit does to gather many paints into one write to the display.
 *
 * <p>So the turn lays out what is invalid, paints what waits to be painted, and has the toolkit
 * send all of it to the display. Where events wait behind it, which may be what the call's own work
 * set going, it is given again once they have run, three times in all at most.
 *
 * <p>What the application's own layout or paint throws in the turn is handed to the event thread's
 * handler, where it would have gone from the application's own paint event, and changes nothing of
 * the answer.
 *
 * <p>It is a courtesy to the picture and no condition of the answer. It is asked for within what is
 * left of the call's time and {@value #MOST_MS} ms at most, and where the event thread does not
 * take it in that time, as while a script of the application holds it, the answer leaves without
 * it. Whatever reaches the event thread later, such as a value that arrives over the network, is
 * not waited for.
 *
 * <p>Nor is the end of the JVM. Work a call left queued may end it, and then the event thread never
 * takes the turn: the JVM ends while its shutdown hooks run, and an answer that waited out its turn
 * would never leave. So one shutdown hook of the agent's, registered with the first turn, ends
 * every wait for a turn as the JVM begins to end, and the answer leaves as it would have with no
 * turn.
 */
final class PaintTurn {

  /** The longest an answer waits for its turns, all of them together. */
  static final long MOST_MS = 250;

  /** Overridden by tests that need a wider turn bound than {@link #MOST_MS}. */
  static volatile long mostMs = MOST_MS;

  /** How many turns are given at most, each where events wait behind the one before. */
  static final int MOST_TURNS = 3;

  /**
   * The waits for a turn under way, each done as the JVM begins to end. A wait is here for as long
   * as it lasts and no longer, however it ends, so that the shutdown hook, which the JDK keeps as
   * long as the JVM lives, keeps nothing of a wait that has ended.
   */
  private static final Set<CompletableFuture<@Nullable Void>> WAITS = ConcurrentHashMap.newKeySet();

  /** Set once the JVM has begun to end. A wait for a turn that begins after that ends at once. */
  private static volatile boolean ending;

  private static final AtomicBoolean HOOKED = new AtomicBoolean();

  private PaintTurn() {}

  /**
   * Gives the event thread the turn, again where events wait behind it, within what is left of a
   * call's time and {@value #MOST_MS} ms at most, and no longer than until the JVM begins to end.
   * Call it with no event thread's work in hand: it waits for the event thread.
   *
   * @return how many turns the event thread took and ended in that time.
   */
  static int give(Deadline call) {
    endEveryWaitAsTheJvmEnds();

    CompletableFuture<@Nullable Void> ended = new CompletableFuture<>();
    WAITS.add(ended);

    try {
      // Looked at once the wait is among those under way. The JVM's end says so before it ends
      // them, so either it finds this wait there or it is found here.
      if (ending) {
        ended.complete(null);
      }

      Deadline deadline = Deadline.in(call.atMost(mostMs));
      int taken = 0;

      while (taken < MOST_TURNS) {
        Boolean eventsWait = Edt.offer(PaintTurn::paintWhatWaits, deadline.remainingMs(), ended);

        if (eventsWait == null) {
          break;
        }

        taken++;

        if (!eventsWait) {
          break;
        }
      }

      return taken;
    } finally {
      WAITS.remove(ended);
    }
  }

  /** How many waits for a turn are under way, each of which the JVM's end would end. For a test. */
  static int waitsUnderWay() {
    return WAITS.size();
  }

  /**
   * Registers, once, the shutdown hook that ends every wait for a turn. It does that and nothing
   * else, and keeps nothing alive: a hook runs only as the JVM ends. Its thread carries no class
   * loader, and none of the creating thread's thread-locals.
   */
  private static void endEveryWaitAsTheJvmEnds() {
    if (!HOOKED.compareAndSet(false, true)) {
      return;
    }

    Thread hook = new Thread(null, PaintTurn::endEveryWait, "swing-agent-turns-end", 0, false);

    try {
      // The JDK holds a hook's thread until the JVM ends, and with it the class loader the thread
      // carries, which would keep a loader the application has since let go of. The thread needs
      // none: it starts no thread and loads nothing by name, so nothing it does asks for one.
      hook.setContextClassLoader(null);

      Runtime.getRuntime().addShutdownHook(hook);
    } catch (IllegalStateException begun) {
      // The JVM has begun to end already.
      endEveryWait();
    } catch (SecurityException refused) {
      // An application that allows no hook, or no thread without a loader, still has every wait
      // bounded by its time.
    }
  }

  /** Ends every wait for a turn under way, and has every later one end as it begins. */
  private static void endEveryWait() {
    ending = true;

    for (CompletableFuture<@Nullable Void> wait : WAITS) {
      wait.complete(null);
    }
  }

  /**
   * One turn: what is invalid laid out, what is dirty painted, and all of it sent to the display.
   * On the event thread.
   *
   * @return whether events wait behind the turn.
   */
  private static boolean paintWhatWaits() {
    // Swing keeps one repaint manager for all of an application's components, the one the
    // application installed where it installed its own: the component it is asked for by is not
    // used.
    RepaintManager repaints = RepaintManager.currentManager((Component) null);

    try {
      repaints.validateInvalidComponents();
      repaints.paintDirtyRegions();
    } catch (RuntimeException | Error thrown) {
      // The application's own layout or paint failed, in the turn that did it in place of the
      // application's own paint event. It goes where it would have gone from that event: to the
      // event thread's handler, as the event thread hands it what an event throws.
      Thread eventThread = Thread.currentThread();

      eventThread.getUncaughtExceptionHandler().uncaughtException(eventThread, thrown);
    }

    Toolkit toolkit = Toolkit.getDefaultToolkit();

    toolkit.sync();

    return toolkit.getSystemEventQueue().peekEvent() != null;
  }
}
