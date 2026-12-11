package com.digitalpetri.swingagent.ui;

import java.awt.AWTEvent;
import java.awt.Component;
import java.awt.Point;
import java.awt.Toolkit;
import java.awt.dnd.DragSource;
import java.awt.dnd.DragSourceAdapter;
import java.awt.dnd.DragSourceDragEvent;
import java.awt.dnd.DragSourceDropEvent;
import java.awt.dnd.DragSourceEvent;
import java.awt.event.AWTEventListener;
import java.awt.event.MouseEvent;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import org.jspecify.annotations.Nullable;

/**
 * Hears what becomes of one drag that is sent as real input, from the press to whatever ends it.
 *
 * <p>Two things can take a drag. Drag and drop takes it up and the system carries it: its drag
 * source then says so, to its own listeners, with every move, and says at the end whether the drop
 * was taken. Or nothing takes it up, and the component that was pressed follows it with its own
 * mouse listeners: it is then sent every drag event, all the way to where the button is let go, and
 * the release after them.
 *
 * <p><b>What says that drag and drop did not take a drag up</b> is all of this together, and
 * nothing less: no drag source that was listened to said anything; the component that was pressed
 * was sent a drag event where the button was let go; and the release was heard as a mouse event.
 * Once the system has a drag, the component is sent no more of it. So a drag that a drag source
 * nobody listened to carried is no drag that was not taken up, though an application may send its
 * component a release of its own when such a drag ends: the component heard the drag begin, and
 * nothing of the way. Read in the JDK's source for X11, and measured there.
 *
 * <p>An interface, handed over by {@link RealInput}, so that what the agent decides from a watch
 * can be tested where no display exists.
 */
interface DragWatch extends AutoCloseable {

  /** Notes that the button is let go at this moment. Said in the turn that lets it go. */
  void released();

  /** Whether a drag source that is listened to has said anything of the drag: it took it up. */
  boolean takenUp();

  /**
   * Whether the drop was taken, as drag and drop told its source when the drag ended; null where it
   * has not said.
   */
  @Nullable Boolean accepted();

  /**
   * Whether the component that was pressed was sent a drag event where the button was to be let go:
   * it followed the drag all the way, which it does not once the system carries a drag.
   */
  boolean heardToTheFarEnd();

  /** Whether the release was heard as a mouse event. */
  boolean releaseHeard();

  /** How many drag events the component that was pressed has been sent. */
  int dragsHeard();

  /**
   * How long the application took to take what was let go, in milliseconds to a tenth; null where
   * it was not heard to.
   */
  @Nullable Double takenAfterMs();

  /** Waits for drag and drop to say how the drag ended. */
  void awaitTheEnd(long millis) throws InterruptedException;

  /**
   * Waits for the application to take what was let go: the end of a drag and drop, or a release.
   */
  void awaitWhatWasLetGo(long millis) throws InterruptedException;

  /** Whether this watch listens at all. One that does not has heard nothing, and says so. */
  boolean listens();

  /**
   * Whether drag and drop did not take the drag up, as far as can be heard: see {@link DragWatch}.
   * False says only that this was not heard, and never that drag and drop took the drag up.
   */
  default boolean notTakenUp() {
    return !takenUp() && heardToTheFarEnd() && releaseHeard();
  }

  @Override
  void close();

  /**
   * Begins to listen, before the press is sent.
   *
   * @param pressed the component that takes the press, if anything does.
   * @param farEnd where on screen the button is to be let go.
   * @param sources drag sources beside the default one that may carry the drag.
   */
  static DragWatch listening(@Nullable Component pressed, Point farEnd, Set<DragSource> sources) {
    return new Listening(pressed, farEnd, sources);
  }

  /**
   * A watch that hears nothing: where there is no display there is no drag and drop to listen to,
   * and no event to hear a release by.
   */
  static DragWatch deaf() {
    return new DragWatch() {

      @Override
      public void released() {}

      @Override
      public boolean takenUp() {
        return false;
      }

      @Override
      public @Nullable Boolean accepted() {
        return null;
      }

      @Override
      public boolean heardToTheFarEnd() {
        return false;
      }

      @Override
      public boolean releaseHeard() {
        return false;
      }

      @Override
      public int dragsHeard() {
        return 0;
      }

      @Override
      public @Nullable Double takenAfterMs() {
        return null;
      }

      @Override
      public void awaitTheEnd(long millis) {}

      @Override
      public void awaitWhatWasLetGo(long millis) {}

      @Override
      public boolean listens() {
        return false;
      }

      @Override
      public void close() {}
    };
  }

  /** The watch that listens to the toolkit: to its mouse events, and to drag sources. */
  final class Listening implements DragWatch {

    /**
     * How far from where the button is let go a drag event still counts as one that got there, to
     * allow for display scaling: as far as a press may land from where it was aimed.
     */
    private static final int THERE = 3;

    private final @Nullable Component pressed;
    private final Point farEnd;
    private final Set<DragSource> sources = Collections.newSetFromMap(new IdentityHashMap<>());

    private final CountDownLatch ended = new CountDownLatch(1);
    private final CountDownLatch heard = new CountDownLatch(1);

    private final AtomicLong releasedAtNanos = new AtomicLong();
    private final AtomicLong heardAtNanos = new AtomicLong();
    private final AtomicInteger dragsHeard = new AtomicInteger();

    private volatile boolean takenUp;
    private volatile boolean heardToTheFarEnd;
    private volatile boolean releaseHeard;
    private volatile @Nullable Boolean accepted;

    private final DragSourceAdapter ofDragAndDrop =
        new DragSourceAdapter() {

          @Override
          public void dragEnter(DragSourceDragEvent event) {
            takenUp = true;
          }

          @Override
          public void dragOver(DragSourceDragEvent event) {
            takenUp = true;
          }

          @Override
          public void dragMouseMoved(DragSourceDragEvent event) {
            takenUp = true;
          }

          @Override
          public void dropActionChanged(DragSourceDragEvent event) {
            takenUp = true;
          }

          @Override
          public void dragExit(DragSourceEvent event) {
            takenUp = true;
          }

          @Override
          public void dragDropEnd(DragSourceDropEvent event) {
            takenUp = true;
            accepted = event.getDropSuccess();

            heardAtNanos.compareAndSet(0, System.nanoTime());

            heard.countDown();
            ended.countDown();
          }
        };

    private final AWTEventListener ofTheMouse = this::heardOfTheMouse;

    private Listening(@Nullable Component pressed, Point farEnd, Set<DragSource> sources) {
      this.pressed = pressed;
      this.farEnd = new Point(farEnd);

      this.sources.add(DragSource.getDefaultDragSource());
      this.sources.addAll(sources);

      for (DragSource source : this.sources) {
        source.addDragSourceListener(ofDragAndDrop);
        source.addDragSourceMotionListener(ofDragAndDrop);
      }

      Toolkit.getDefaultToolkit()
          .addAWTEventListener(
              ofTheMouse, AWTEvent.MOUSE_EVENT_MASK | AWTEvent.MOUSE_MOTION_EVENT_MASK);
    }

    private void heardOfTheMouse(AWTEvent event) {
      if (event.getID() == MouseEvent.MOUSE_DRAGGED) {
        if (event.getSource() == pressed && event instanceof MouseEvent drag) {
          dragsHeard.incrementAndGet();

          if (Math.abs(drag.getXOnScreen() - farEnd.x) <= THERE
              && Math.abs(drag.getYOnScreen() - farEnd.y) <= THERE) {
            heardToTheFarEnd = true;
          }
        }
      } else if (event.getID() == MouseEvent.MOUSE_RELEASED && releasedAtNanos.get() != 0) {
        // A drag that a component follows with its own listeners ends, for the application, with
        // the release.
        releaseHeard = true;

        heardAtNanos.compareAndSet(0, System.nanoTime());

        heard.countDown();
      }
    }

    @Override
    public void released() {
      releasedAtNanos.set(System.nanoTime());
    }

    @Override
    public boolean takenUp() {
      return takenUp;
    }

    @Override
    public @Nullable Boolean accepted() {
      return accepted;
    }

    @Override
    public boolean heardToTheFarEnd() {
      return heardToTheFarEnd;
    }

    @Override
    public boolean releaseHeard() {
      return releaseHeard;
    }

    @Override
    public int dragsHeard() {
      return dragsHeard.get();
    }

    @Override
    public @Nullable Double takenAfterMs() {
      long heardAt = heardAtNanos.get();

      return heardAt == 0 ? null : (heardAt - releasedAtNanos.get()) / 100_000 / 10.0;
    }

    @Override
    public void awaitTheEnd(long millis) throws InterruptedException {
      ended.await(millis, TimeUnit.MILLISECONDS);
    }

    @Override
    public void awaitWhatWasLetGo(long millis) throws InterruptedException {
      heard.await(millis, TimeUnit.MILLISECONDS);
    }

    @Override
    public boolean listens() {
      return true;
    }

    @Override
    public void close() {
      for (DragSource source : sources) {
        source.removeDragSourceListener(ofDragAndDrop);
        source.removeDragSourceMotionListener(ofDragAndDrop);
      }

      Toolkit.getDefaultToolkit().removeAWTEventListener(ofTheMouse);
    }
  }
}
