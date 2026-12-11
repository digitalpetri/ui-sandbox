package com.digitalpetri.swingagent.ui;

import com.digitalpetri.swingagent.ui.ToolException.Code;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Lets one picture be in hand at a time.
 *
 * <p>A picture is up to 4 MiB, and it is held from the moment it is made until its caller has taken
 * the whole of it, which a caller that does not read can put off for a minute. Eight such callers
 * once held 32 MB between them, in an application whose whole heap was smaller. So the next picture
 * is not made until the last one has been taken, or its caller has gone.
 */
public final class Pictures {

  private final Semaphore inHand = new Semaphore(1);

  /** The right to have a picture in hand, until it is given back. */
  public final class Turn {

    private final AtomicBoolean givenBack = new AtomicBoolean();

    private Turn() {}

    /**
     * Says that the picture has been taken, or that there is none after all. Said twice, it is said
     * once.
     */
    public void giveBack() {
      if (givenBack.compareAndSet(false, true)) {
        inHand.release();
      }
    }
  }

  /**
   * Waits until no picture is in hand, for as long as a call has left.
   *
   * @throws ToolException {@code edt_timeout} if the last picture has still not been taken when the
   *     call's time is up.
   */
  Turn await(Deadline deadline) throws ToolException {
    try {
      if (!inHand.tryAcquire(deadline.remainingMs(), TimeUnit.MILLISECONDS)) {
        throw new ToolException(
            Code.EDT_TIMEOUT,
            "another caller's picture had still not been taken after "
                + deadline.budgetMs()
                + " ms, and one picture is in hand at a time, so this one was not made");
      }
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();

      throw new ToolException(
          Code.INTERNAL, "interrupted while waiting for another caller's picture");
    }

    return new Turn();
  }
}
