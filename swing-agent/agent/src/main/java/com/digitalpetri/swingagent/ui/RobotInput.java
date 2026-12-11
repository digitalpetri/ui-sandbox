package com.digitalpetri.swingagent.ui;

import com.digitalpetri.swingagent.protocol.Fields;
import com.digitalpetri.swingagent.ui.ToolException.Code;
import java.awt.AWTEvent;
import java.awt.AWTException;
import java.awt.Component;
import java.awt.EventQueue;
import java.awt.GraphicsEnvironment;
import java.awt.Point;
import java.awt.Rectangle;
import java.awt.Robot;
import java.awt.Toolkit;
import java.awt.dnd.DragSource;
import java.awt.dnd.DragSourceAdapter;
import java.awt.dnd.DragSourceDragEvent;
import java.awt.event.AWTEventListener;
import java.awt.event.InputEvent;
import java.awt.event.KeyEvent;
import java.awt.event.MouseEvent;
import java.awt.event.MouseWheelEvent;
import java.awt.image.BufferedImage;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import java.util.function.LongConsumer;
import java.util.function.LongSupplier;
import java.util.function.Predicate;
import org.jspecify.annotations.Nullable;

/**
 * Real input through {@link Robot}: the operating system moves the pointer and presses the keys.
 *
 * <p>Robot reports nothing back. If the window is covered, or the OS withholds input permission,
 * the input goes elsewhere or nowhere and Robot returns normally. So every action here watches the
 * JVM's own event stream for the events the input should produce, and fails with {@link
 * Code#INPUT_NOT_DELIVERED} when they don't arrive.
 *
 * <p>Call from a server thread, never the event dispatch thread: the watching needs that thread
 * free.
 */
final class RobotInput implements RealInput {

  private static final int STEP_DELAY_MS = 40;

  /**
   * In how many steps a drag goes its way, how long each takes, and how long the pointer rests
   * before it lets go.
   */
  private static final int DRAG_STEPS = 12;

  private static final int DRAG_STEP_DELAY_MS = 30;
  private static final int DRAG_REST_MS = 150;

  /**
   * How far past the distance at which a drag begins the first move of a drag goes, how long a drag
   * event is then waited for before the pointer goes a pixel further, and how often it does.
   */
  private static final int PAST_THE_THRESHOLD = 3;

  private static final int MOVED_AGAIN_AFTER_MS = 6;
  private static final int MOVED_AGAIN = 4;

  /** The pause after each character typed. */
  private static final int TYPING_DELAY_MS = STEP_DELAY_MS / 2;

  /** How long real input is waited for: at least this, where the call has as much left. */
  private static final long DELIVERY_TIMEOUT_MS = 1500;

  /**
   * How many turns of the event thread a press that arrived consumed is held for, at the most, for
   * the application to dispatch it again.
   */
  private static final int TURNS_TO_TAKE_A_PRESS_AGAIN = 2;

  /**
   * How much of the call's time the wait for a click's first press leaves for the rest of the
   * click: a tenth, and at least this.
   */
  private static final long LEAST_LEFT_FOR_THE_REST_MS = 500;

  /**
   * How long after it was sent the toolkit is allowed, at least, to hand over what the display
   * sent, before what has not come is taken not to be coming: a fifth of the call's time where that
   * is more.
   */
  private static final long LEAST_ALLOWANCE_MS = 2000;

  /**
   * How far the pointer may move from a press, in pixels, and the display still count the next
   * press on from it: AWT's {@code XWindow.AWT_MULTICLICK_SMUDGE} on X11.
   */
  private static final int MULTICLICK_SMUDGE = 4;

  /** AWT's own double-click time on X11, where the display sets none. */
  private static final int DEFAULT_MULTICLICK_MS = 500;

  /** How much longer than the display's double-click time a click waits after the last press. */
  private static final int WAIT_MARGIN_MS = 50;

  /**
   * How far a delivered mouse event may land from where Robot aimed, to allow for display scaling.
   */
  private static final int AIM_TOLERANCE = 3;

  private static final String SHIFTED_SYMBOLS = "~!@#$%^&*()_+{}|:\"<>?";
  private static final String UNSHIFTED_SYMBOLS = "`1234567890-=[]\\;',./";

  private @Nullable Robot robot;

  /**
   * The button a click holds down at the moment, as {@link InputEvent#getMaskForButton} gives it,
   * or 0. A JVM that ends lets it go: the next application on the display would have it held.
   */
  private volatile int buttonDown;

  /**
   * How much longer than a hand would, the pointer rests between the presses of a multiple click. A
   * test sets it, to have the presses arrive as far apart as a busy machine has them. Nothing else
   * can.
   */
  private final int heldApartMs;

  RobotInput() {
    this(0);
  }

  /**
   * Real input whose multiple clicks are held apart, for a test.
   *
   * @param heldApartMs how much longer the pointer rests between the presses of a multiple click.
   */
  RobotInput(int heldApartMs) {
    this.heldApartMs = heldApartMs;
  }

  /** The pause after each press of a multiple click but the last, once its button is let go. */
  @FunctionalInterface
  interface BetweenPresses {
    void pause(Robot robot, Deadline deadline);
  }

  private volatile BetweenPresses betweenPresses = this::restBetweenPresses;

  /**
   * The clock by which a click tells how long ago this agent last pressed, in nanoseconds. A test
   * holds it still.
   */
  private volatile LongSupplier pressClock = System::nanoTime;

  /** The pause between two presses as a hand makes it, held apart where a test says. */
  private void restBetweenPresses(Robot robot, Deadline deadline) {
    robot.delay(STEP_DELAY_MS + heldApartMs);
  }

  /** Has the pause between the presses of a multiple click be another, for a test. */
  void pauseBetweenPresses(BetweenPresses pause) {
    betweenPresses = pause;
  }

  /** Has a click tell how long ago this agent last pressed by another clock, for a test. */
  void clockForTheLastPress(LongSupplier clock) {
    pressClock = clock;
  }

  /** Whom to tell when the next action's first input is sent, or null. */
  private volatile @Nullable LongConsumer toldOfTheFirstInput;

  @Override
  public void tellTheFirstInput(@Nullable LongConsumer told) {
    toldOfTheFirstInput = told;
  }

  /** Tells whoever asked, once, that an action's first input goes to the display now. */
  private void firstInputNow() {
    LongConsumer told = toldOfTheFirstInput;

    if (told != null) {
      toldOfTheFirstInput = null;
      told.accept(System.nanoTime());
    }
  }

  /**
   * Where and when this agent last pressed a button, to tell a click that comes after it too soon.
   * Guarded by this.
   */
  private @Nullable Point lastPressAt;

  private int lastPressButton;
  private long lastPressNanos;

  /**
   * Clicks, holds the last press until the application has taken it, and watches what each press
   * arrives as.
   *
   * <p><b>The press comes once the event thread has taken what the pointer's arrival set off.</b>
   * The move makes the application repaint what is under the pointer, and the press would wait for
   * that. A mitigation, not a rule: it makes a busy event thread at the press rarer, and no test
   * holds it.
   *
   * <p><b>The last press is held until the application has taken it</b>: until it has been
   * dispatched, and where it arrived consumed, until it has been dispatched again not consumed. An
   * application may consume a press and dispatch it again later: some docking frameworks do so with
   * a press into a part that has not the focus, once the focus has come, and never hold back a
   * release. A release sent a fixed time after the press was on the event queue before the press
   * was dispatched again whenever the event thread was busy for longer than that, and what acts on
   * a release after its press heard them the wrong way round. The hold is bounded, by {@link
   * #holdUntilTaken}: the button is never down for longer than {@value #DELIVERY_TIMEOUT_MS} ms and
   * the {@value #STEP_DELAY_MS} ms after it, and whatever is thrown between a press and its
   * release, the release is sent. The presses of a multiple click before the last are not held: a
   * press held delays the next, and the display would count them apart.
   *
   * <p><b>A press the application took only after its release is said</b>, in {@link
   * RealInput.ReleasedFirst}, whichever press of the click it was. It is looked for where a press
   * arrived consumed, until one turn of the event thread after the last release: a press dispatched
   * again later, as on a focus change that the window system has to make first, is not seen.
   *
   * <p>The presses of a multiple click are sent a moment apart, and the display decides by the time
   * between them whether they are one click: on X11, AWT counts a press on from the one before it
   * where it came less than the display's double-click time after it, by the display's own clock. A
   * thread that is not run for half a second between the two makes them two clicks. So this reads
   * the click count each press arrived with, and says where the display counted them apart.
   *
   * <p>The same rule makes two clicks a double click where they come too close together. So a click
   * at the point this agent last pressed, with the same button, waits out the display's time first.
   */
  @Override
  public RealInput.Clicked click(Point screen, int button, int clicks, Deadline deadline)
      throws ToolException {
    Robot robot = robot();
    int mask = InputEvent.getMaskForButton(button);

    waitOutTheLastPress(screen, button, deadline);

    Arrivals arrivals = new Arrivals(screen, button);
    Toolkit.getDefaultToolkit().addAWTEventListener(arrivals, AWTEvent.MOUSE_EVENT_MASK);

    try {
      robot.mouseMove(screen.x, screen.y);
      robot.delay(STEP_DELAY_MS);

      awaitTheEventThread(deadline);

      // How long the button was down for each press, by its number, and when the last was sent.
      long[] downMs = new long[clicks + 1];
      long lastPressNanos = 0;

      for (int click = 1; click <= clicks; click++) {
        // No press is sent once the call's time is up: what was sent is what the answer says.
        if (deadline.hasPassed()) {
          throw cutOff(clicks, click - 1);
        }

        firstInputNow();
        long pressedNanos = System.nanoTime();
        lastPressNanos = pressedNanos;
        press(robot, mask);
        pressed(screen, button);

        // Only the last press is held: a press held delays the next, and the display counts the
        // presses of a multiple click apart by the time between them.
        if (click == clicks) {
          holdUntilTaken(arrivals, clicks, deadline);
        }

        robot.delay(STEP_DELAY_MS);
        letGo(robot, mask);
        downMs[click] = (System.nanoTime() - pressedNanos) / 1_000_000;

        if (click < clicks) {
          betweenPresses.pause(robot, deadline);
        } else {
          robot.delay(STEP_DELAY_MS);
        }
      }

      long sentNanos = System.nanoTime();

      // The first press is waited for as long as the call can, and still leave time for the rest.
      // Where none comes, the input went elsewhere or nowhere, or comes after the call has ended.
      if (!arrivals.await(() -> arrivals.pressCount() > 0, firstPressWaitMs(deadline))) {
        throw notDelivered("mouse press at " + screen.x + "," + screen.y, clicks, 0)
            .with("started", true);
      }

      // The toolkit's allowance counts from when the presses were sent, not from the end of a hold.
      awaitTheRest(arrivals, clicks, lastPressNanos, deadline);

      RealInput.ReleasedFirst releasedFirst = heardOutOfOrder(arrivals, clicks, downMs, deadline);

      List<RealInput.Apart.Press> presses = arrivals.presses().subList(0, clicks);

      if (presses.get(clicks - 1).clickCount() >= clicks) {
        return new RealInput.Clicked(null, releasedFirst);
      }

      // Counted apart. Whatever is done about it must come after all of the last click: its
      // release, and its click, which the toolkit posts just after the release, and which AWT drops
      // where something else has come under the pointer since the press.
      Arrived lastClick =
          awaitFromTheDisplay(
              arrivals, () -> arrivals.released() && arrivals.clicked(), sentNanos, deadline);

      if (lastClick == Arrived.OUT_OF_TIME) {
        throw new ToolException(
                Code.EDT_TIMEOUT,
                "the "
                    + clicks
                    + " presses arrived and the application had them, and the event thread had not"
                    + " dispatched the last one's release and click when "
                    + deadline.budgetMs()
                    + " ms were up. Look before trying again: a call made again presses again.")
            .with("started", true)
            .with(Fields.EXPECTED, clicks)
            .with("received", clicks)
            .with("stuckAt", Edt.whereTheEventThreadIs());
      }

      return new RealInput.Clicked(
          new RealInput.Apart(presses, lastClick == Arrived.YES, multiClickMs()), releasedFirst);
    } finally {
      // Whatever was thrown between a press and its release, no button stays down.
      letGoOfAnyButton();

      Toolkit.getDefaultToolkit().removeAWTEventListener(arrivals);
    }
  }

  /**
   * Holds the last press of a click, with its button down, until the application has taken it:
   * until it has been dispatched, and where it arrived consumed, until it has been dispatched again
   * not consumed. Never longer than {@value #DELIVERY_TIMEOUT_MS} ms from the press, the time any
   * real input is given to arrive: where the press has not arrived by then, it went elsewhere or
   * the event thread is stalled, and it is let go and waited for as any press is.
   *
   * <p>An application that dispatches a press again once the focus it asked for has come does so
   * before the event thread has twice caught up with what was waiting for it, as such a docking
   * framework does; one that consumed the press for good never does, as a component's popup menu
   * does with the press that brings it up. So a consumed press is held for {@value
   * #TURNS_TO_TAKE_A_PRESS_AGAIN} turns of the event thread at the most, each asked for once the
   * last was taken.
   */
  private static void holdUntilTaken(Arrivals arrivals, int clicks, Deadline deadline) {
    long until = System.nanoTime() + deadline.atMost(DELIVERY_TIMEOUT_MS) * 1_000_000;

    if (arrivals.await(() -> arrivals.pressCount() >= clicks, millisUntil(until))) {
      awaitWithinTurns(
          arrivals, () -> arrivals.taken(clicks), TURNS_TO_TAKE_A_PRESS_AGAIN, millisUntil(until));
    }
  }

  /**
   * Which press of a click, if any, the application took only after its release, once every press
   * has arrived. Only where a press arrived consumed is anything waited for: the last release, as
   * any press is held for ({@link #holdUntilTaken}), and then one turn of the event thread more, in
   * which what dispatches a press again at its release has done so.
   *
   * @param downMs how long the button was down for each press, by its number.
   * @return null where the application took every press before its release, or never took it.
   */
  private static RealInput.@Nullable ReleasedFirst heardOutOfOrder(
      Arrivals arrivals, int clicks, long[] downMs, Deadline deadline) {

    if (!arrivals.anyArrivedConsumed()) {
      return null;
    }

    long until = System.nanoTime() + deadline.atMost(DELIVERY_TIMEOUT_MS) * 1_000_000;

    if (awaitWithinTurns(
        arrivals,
        () -> arrivals.released(clicks),
        TURNS_TO_TAKE_A_PRESS_AGAIN,
        millisUntil(until))) {
      awaitWithinTurns(arrivals, () -> false, 1, millisUntil(until));
    }

    int press = arrivals.firstTakenOnlyAfterItsRelease();

    return press == 0 ? null : new RealInput.ReleasedFirst(press, downMs[press]);
  }

  /** How many milliseconds are left until a moment by {@link System#nanoTime()}, at least none. */
  private static long millisUntil(long nanos) {
    return Math.max(0, (nanos - System.nanoTime()) / 1_000_000);
  }

  /**
   * Waits until a condition holds, or the event thread has taken a number of turns without its
   * holding, each asked for once the one before was taken; and never longer than a while.
   *
   * @return whether the condition holds.
   */
  private static boolean awaitWithinTurns(
      Arrivals arrivals, BooleanSupplier condition, int turns, long millis) {

    long until = System.nanoTime() + millis * 1_000_000;

    for (int taken = 0; taken < turns && !condition.getAsBoolean(); taken++) {
      long turn = arrivals.askForATurn();
      long leftMs = millisUntil(until);

      if (leftMs <= 0
          || !arrivals.await(() -> condition.getAsBoolean() || arrivals.hasTaken(turn), leftMs)) {
        break;
      }
    }

    return condition.getAsBoolean();
  }

  /**
   * Presses a button, and notes it as down first: a JVM that ends with it noted lets it go, and so
   * does a click that fails.
   */
  private void press(Robot robot, int mask) {
    buttonDown = mask;
    robot.mousePress(mask);
  }

  /** Lets a button go, and notes that none is down. */
  private void letGo(Robot robot, int mask) {
    robot.mouseRelease(mask);
    buttonDown = 0;
  }

  /** Lets go of the button this agent holds down, if it holds one. */
  private void letGoOfAnyButton() {
    int mask = buttonDown;
    Robot held = robot;

    if (mask != 0 && held != null) {
      letGo(held, mask);
    }
  }

  /**
   * The failure of a click whose time was up before all of its presses were sent. The call's work
   * had begun all the same, as {@code started} says: the window was raised and the item brought
   * into view before the first press. How many presses were sent is {@code sent}.
   */
  private static ToolException cutOff(int clicks, int sent) {
    return new ToolException(
            Code.EDT_TIMEOUT,
            (sent == 0
                    ? "the call's time was up before the first press, and none was sent"
                    : "the call's time was up after "
                        + sent
                        + " of "
                        + clicks
                        + " presses, and no more were sent")
                + ". Look before trying again.")
        .with("started", true)
        .with(Fields.EXPECTED, clicks)
        .with(Fields.SENT, sent)
        .with("stuckAt", Edt.whereTheEventThreadIs());
  }

  /**
   * How long the first press of a click is waited for: until a tenth of the call's time is left, or
   * half a second where that is more, so that the rest of the click has time to come. Never less
   * than the second and a half real input has always had, or what is left of the call where that is
   * less.
   */
  static long firstPressWaitMs(Deadline deadline) {
    long left = deadline.remainingMs();
    long forTheRest = Math.max(LEAST_LEFT_FOR_THE_REST_MS, deadline.budgetMs() / 10);

    return Math.max(Math.min(DELIVERY_TIMEOUT_MS, left), left - forTheRest);
  }

  /**
   * How long after they were sent the toolkit is allowed to hand over the display's events before
   * those that have not come are taken not to be coming: a fifth of the call's time, and two
   * seconds at least.
   */
  static long allowanceMs(Deadline deadline) {
    return Math.max(LEAST_ALLOWANCE_MS, deadline.budgetMs() / 5);
  }

  /**
   * Waits for the rest of a click's presses once the first has come: see {@link
   * #awaitFromTheDisplay}. What the first press did may have taken the pointer, as a drag that
   * begins at a press does, and then the rest never come.
   *
   * @throws ToolException {@code input_not_delivered} where the rest are not coming; {@code
   *     edt_timeout}, where the call's time ran out first. Either says {@code "started": true}.
   */
  private static void awaitTheRest(Arrivals arrivals, int clicks, long sentNanos, Deadline deadline)
      throws ToolException {

    switch (awaitFromTheDisplay(
        arrivals, () -> arrivals.pressCount() >= clicks, sentNanos, deadline)) {
      case YES -> {}

      case NOT_COMING ->
          throw new ToolException(
                  Code.INPUT_NOT_DELIVERED,
                  "the first of "
                      + clicks
                      + " presses arrived and the application had it, and the rest did not come:"
                      + " the event thread took a turn "
                      + allowanceMs(deadline)
                      + " ms after they were sent, and they were not there. What the first press"
                      + " did may have taken the pointer, as a drag that begins at a press does."
                      + " Look before trying again: a call made again presses again.")
              .with("started", true)
              .with(Fields.EXPECTED, clicks)
              .with("received", arrivals.pressCount());

      case OUT_OF_TIME ->
          throw new ToolException(
                  Code.EDT_TIMEOUT,
                  "the first of "
                      + clicks
                      + " presses arrived and the application had it, and the event thread had"
                      + " not dispatched the rest when "
                      + deadline.budgetMs()
                      + " ms were up. Look before trying again: a call made again presses again.")
              .with("started", true)
              .with(Fields.EXPECTED, clicks)
              .with("received", arrivals.pressCount())
              .with("stuckAt", Edt.whereTheEventThreadIs());
    }
  }

  /** How a wait for what the display sent ended. */
  private enum Arrived {
    YES,
    NOT_COMING,
    OUT_OF_TIME
  }

  /**
   * Waits for what the display sent to have arrived, however long a busy event thread takes to
   * dispatch it. It has, or it is not coming: the toolkit's allowance has passed since it was sent
   * (see {@link #allowanceMs}), and the event thread has then taken a turn, which comes after
   * whatever the toolkit had handed over by then. Or the call's time is up first, where the event
   * thread did not take that turn in time.
   */
  private static Arrived awaitFromTheDisplay(
      Arrivals arrivals, BooleanSupplier arrived, long sentNanos, Deadline deadline) {

    long turnAtNanos = sentNanos + allowanceMs(deadline) * 1_000_000;
    long turn = 0;

    while (true) {
      if (arrived.getAsBoolean()) {
        return Arrived.YES;
      }

      if (turn != 0 && arrivals.hasTaken(turn)) {
        return arrived.getAsBoolean() ? Arrived.YES : Arrived.NOT_COMING;
      }

      if (deadline.hasPassed()) {
        return Arrived.OUT_OF_TIME;
      }

      long now = System.nanoTime();

      if (turn == 0 && now - turnAtNanos >= 0) {
        turn = arrivals.askForATurn();
      }

      long asked = turn;
      long waitMs =
          asked != 0
              ? deadline.remainingMs()
              : Math.min(deadline.remainingMs(), (turnAtNanos - now) / 1_000_000 + 1);

      arrivals.await(
          () -> arrived.getAsBoolean() || (asked != 0 && arrivals.hasTaken(asked)), waitMs);
    }
  }

  /**
   * How long a click waits before it presses where this agent last pressed the same button, less
   * than the display's double-click time ago: the display would count the press on from the last,
   * and two clicks would be a double click. A point a few pixels away needs no wait, since the
   * pointer's move there starts the display's count again.
   */
  private long waitBeforePressingMs(Point screen, int button) {
    long sinceMs;

    synchronized (this) {
      if (lastPressAt == null
          || lastPressButton != button
          || Math.abs(lastPressAt.x - screen.x) >= MULTICLICK_SMUDGE
          || Math.abs(lastPressAt.y - screen.y) >= MULTICLICK_SMUDGE) {
        return 0;
      }

      sinceMs = (pressClock.getAsLong() - lastPressNanos) / 1_000_000;
    }

    Integer multiClickMs = multiClickMs();

    return Math.max(
        0,
        (multiClickMs != null ? multiClickMs : DEFAULT_MULTICLICK_MS) + WAIT_MARGIN_MS - sinceMs);
  }

  /**
   * Waits out the display's double-click time where this agent last pressed there: see {@link
   * #waitBeforePressingMs}. A wait that the call's time can't hold sends nothing and is refused, as
   * text that could not be typed in time is.
   */
  private void waitOutTheLastPress(Point screen, int button, Deadline deadline)
      throws ToolException {
    long waitMs = waitBeforePressingMs(screen, button);

    if (waitMs == 0) {
      return;
    }

    if (waitMs >= deadline.remainingMs()) {
      throw new ToolException(
              Code.INVALID_ARGUMENT,
              "this point was pressed with the same button "
                  + "less than the display's double-click time ago, so a click waits "
                  + waitMs
                  + " ms before it presses, or the display would count it on from that press; the"
                  + " call has "
                  + deadline.remainingMs()
                  + " ms left. Nothing was sent. Raise timeout_ms.")
          .with("neededMs", waitMs)
          .with(Fields.SENT, false);
    }

    try {
      Thread.sleep(waitMs);
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
    }
  }

  /** Writes down a press this agent just sent. */
  private synchronized void pressed(Point screen, int button) {
    lastPressAt = new Point(screen);
    lastPressButton = button;
    lastPressNanos = pressClock.getAsLong();
  }

  /** The failure of input of which nothing, or not all, reached this JVM. */
  private static ToolException notDelivered(String what, int expected, int received) {
    return new ToolException(
            Code.INPUT_NOT_DELIVERED,
            "java.awt.Robot sent input, but this JVM did not receive the expected "
                + what
                + ". The window may be covered or unfocused, or the OS may be withholding"
                + " input permission. Method events does not depend on either.")
        .with(Fields.EXPECTED, expected)
        .with("received", received);
  }

  /**
   * The display's double-click time, as the toolkit says it. On X11 AWT reads it from the X
   * resource {@code *multiClickTime}, then from {@code OpenWindows.MultiClickTimeout} in tenths of
   * a second, and takes 500 ms where neither is set.
   */
  private static @Nullable Integer multiClickMs() {
    return Toolkit.getDefaultToolkit().getDesktopProperty("awt.multiClickInterval")
            instanceof Integer milliseconds
        ? milliseconds
        : null;
  }

  @Override
  public void key(Keys.Stroke stroke, Deadline deadline) throws ToolException {
    Robot robot = robot();

    try (Delivery delivery =
        Delivery.of(AWTEvent.KEY_EVENT_MASK, 1, event -> isPressOf(event, stroke.keyCode()))) {

      List<Integer> held = new ArrayList<>();

      try {
        firstInputNow();

        for (int modifier : stroke.modifierKeyCodes()) {
          robot.keyPress(modifier);
          held.add(0, modifier);
        }

        robot.keyPress(stroke.keyCode());
        robot.delay(STEP_DELAY_MS);
        robot.keyRelease(stroke.keyCode());
      } catch (IllegalArgumentException e) {
        throw new ToolException(
                Code.UNSUPPORTED,
                "java.awt.Robot can't press that key on this keyboard; method events does not need"
                    + " one")
            .with(Fields.ABOUT, Fields.METHOD);
      } finally {
        // Whatever went wrong, no modifier stays held down on the user's keyboard.
        held.forEach(robot::keyRelease);
      }

      delivery.await("key press", deadline);
    }
  }

  /**
   * Types US-ASCII text key by key. Robot presses keys, not characters, so this assumes a US
   * keyboard layout.
   */
  @Override
  public void type(String text, Deadline deadline) throws ToolException {
    Robot robot = robot();

    for (char character : text.toCharArray()) {
      if (keyCodeFor(character) == KeyEvent.VK_UNDEFINED) {
        throw new ToolException(
                Code.UNSUPPORTED,
                "Robot can only type US-ASCII; use method component or events for \""
                    + character
                    + "\"")
            .with(Fields.ABOUT, Fields.METHOD);
      }
    }

    try (Delivery delivery =
        Delivery.of(AWTEvent.KEY_EVENT_MASK, text.length(), RobotInput::isTyped)) {
      firstInputNow();

      for (char character : text.toCharArray()) {
        boolean shift = Character.isUpperCase(character) || SHIFTED_SYMBOLS.indexOf(character) >= 0;

        if (shift) {
          robot.keyPress(KeyEvent.VK_SHIFT);
        }

        robot.keyPress(keyCodeFor(character));
        robot.keyRelease(keyCodeFor(character));

        if (shift) {
          robot.keyRelease(KeyEvent.VK_SHIFT);
        }

        robot.delay(TYPING_DELAY_MS);
      }

      delivery.await("typed characters", deadline);
    }
  }

  @Override
  public long typingMs(String text) {
    return (long) text.length() * TYPING_DELAY_MS;
  }

  @Override
  public BufferedImage capture(Rectangle screenArea) throws ToolException {
    return robot().createScreenCapture(screenArea);
  }

  @Override
  public boolean canBeSent() {
    try {
      robot();

      return true;
    } catch (ToolException e) {
      // Headless, or no Robot to be had: real input would be refused when it came to it.
      return false;
    }
  }

  private synchronized Robot robot() throws ToolException {
    if (robot == null) {
      if (GraphicsEnvironment.isHeadless()) {
        throw new ToolException(
            Code.ROBOT_UNAVAILABLE, "this JVM is headless; java.awt.Robot has no display");
      }

      try {
        robot = new Robot();
      } catch (AWTException | SecurityException e) {
        throw new ToolException(
            Code.ROBOT_UNAVAILABLE, "java.awt.Robot is not available: " + e.getMessage());
      }

      // A JVM that ends while a click holds a button down lets it go. One that is killed can't.
      try {
        Runtime.getRuntime()
            .addShutdownHook(new Thread(this::letGoOfAnyButton, "swing-agent-lets-go"));
      } catch (IllegalStateException alreadyEnding) {
        // The JVM is ending: no click is sent now.
      }
    }

    return robot;
  }

  @Override
  public void move(Point screen, Deadline deadline) throws ToolException {
    Robot robot = robot();

    try (Delivery delivery =
        Delivery.of(AWTEvent.MOUSE_MOTION_EVENT_MASK, 1, event -> isMoveTo(event, screen))) {
      // From one pixel off: a pointer that is there already makes no event by being put there
      // again.
      firstInputNow();
      robot.mouseMove(screen.x + 1, screen.y + 1);
      robot.delay(STEP_DELAY_MS);
      robot.mouseMove(screen.x, screen.y);
      robot.delay(STEP_DELAY_MS);

      delivery.await("the pointer moving to " + screen.x + "," + screen.y, deadline);
    }
  }

  @Override
  public void wheel(Point screen, int notches, boolean sideways, Deadline deadline)
      throws ToolException {
    Robot robot = robot();

    try (Delivery delivery =
        Delivery.of(
            AWTEvent.MOUSE_WHEEL_EVENT_MASK, 1, event -> event instanceof MouseWheelEvent)) {
      robot.mouseMove(screen.x, screen.y);
      robot.delay(STEP_DELAY_MS);

      firstInputNow();

      if (sideways) {
        robot.keyPress(KeyEvent.VK_SHIFT);
      }

      try {
        robot.mouseWheel(notches);
        robot.delay(STEP_DELAY_MS);
      } finally {
        if (sideways) {
          robot.keyRelease(KeyEvent.VK_SHIFT);
        }
      }

      delivery.await("the wheel turning at " + screen.x + "," + screen.y, deadline);
    }
  }

  /**
   * Presses, moves and rests as a drag needs it, and paces itself by what the application has
   * heard.
   *
   * <p><b>The first move follows the press at once</b>, and goes just past the distance at which a
   * drag begins. What a press sets up in an application, such as the selection that a drag is to
   * carry, lasts only until the application's next work undoes it. A drag that begins a moment
   * later then finds nothing to carry, and Swing starts no drag and drop and tells nobody.
   *
   * <p>Measured in a container on a loaded machine, forty drags each way, by a program of its own
   * that sends this gesture: with the press held for a step first, as it was, the first drag event
   * was dispatched 31 ms after the press at the median and 60 ms at the most. Sent at once, 0.3 ms
   * at the median, 14 ms for nine in ten, and 59 ms at the most. The toolkit's own thread looks at
   * what it has read only now and then, so while no drag event has been dispatched the pointer goes
   * a pixel further, a few times, which has it look: without that, four drags in ten took as long
   * as before.
   *
   * <p><b>The way is gone only once the application has been told of the drag</b>: a drag event was
   * dispatched, or drag and drop said that the pointer moved. That is waited for as long as a press
   * is, with the pointer kept moving a pixel on and back. A drag that the system carries, as drag
   * and drop is, finds its target by the moves that follow its beginning. With the event thread
   * kept for longer than the way takes, every move was over before the drag began, the far end
   * heard nothing of it, and the drop was not taken: measured, every time.
   *
   * <p><b>The rest begins once the event thread has caught up</b> with what was waiting for it when
   * the pointer arrived, the pointer has then gone a pixel on and back, and the event thread has
   * caught up again. A source that takes its time to say what it hands over has drag and drop begin
   * only when it has said so, and by then every move is over: whatever takes the drop has heard of
   * no pointer over it, and takes none. The move after the wait is one it does hear of. Measured in
   * a container, with a list whose handler takes 600 ms: without it the drop was not taken, and
   * with it it was.
   */
  @Override
  public void dragTo(Point from, Point to, Deadline deadline) throws ToolException {
    Robot robot = robot();
    int mask = InputEvent.getMaskForButton(MouseEvent.BUTTON1);

    try (Delivery pressed =
            Delivery.of(AWTEvent.MOUSE_EVENT_MASK, 1, event -> isPressAt(event, from));
        DragHeard dragged = DragHeard.listening()) {
      robot.mouseMove(from.x, from.y);
      robot.delay(STEP_DELAY_MS);
      firstInputNow();
      robot.mousePress(mask);

      boolean held = false;

      try {
        Point begun = beginTheDrag(robot, from, to, dragged);

        robot.delay(DRAG_STEP_DELAY_MS);

        pressed.await("mouse press at " + from.x + "," + from.y, deadline);

        // A busy application is waited for here, and is failed for nothing: the way is gone
        // whether or not it has heard the drag by then.
        if (!begun.equals(from)) {
          awaitTheDrag(robot, begun, to, dragged, deadline);
        }

        for (int step = 1; step <= DRAG_STEPS; step++) {
          robot.mouseMove(
              begun.x + (to.x - begun.x) * step / DRAG_STEPS,
              begun.y + (to.y - begun.y) * step / DRAG_STEPS);
          robot.delay(DRAG_STEP_DELAY_MS);
        }

        // A last small move where it lets go, which is what tells a drop target that the pointer is
        // over it.
        robot.mouseMove(to.x + 1, to.y + 1);
        robot.delay(DRAG_STEP_DELAY_MS);
        robot.mouseMove(to.x, to.y);

        awaitTheEventThread(deadline);

        // Drag and drop may have taken the drag up only now: a source that takes its time to say
        // what it hands over begins the drag after every move was sent, and what takes the drop
        // has heard of no pointer over it. One move more, a pixel on and back, is a move it does
        // hear of, and the event thread is given the time to answer it.
        robot.mouseMove(to.x + 1, to.y + 1);
        robot.delay(1);
        robot.mouseMove(to.x, to.y);

        awaitTheEventThread(deadline);

        robot.delay(DRAG_REST_MS);

        held = true;
      } finally {
        // A press that came to nothing is let go where it is: no button stays held.
        if (!held) {
          robot.mouseRelease(mask);
          robot.delay(DRAG_STEP_DELAY_MS);
        }
      }
    }
  }

  /**
   * The first move of a drag, at once after the press: just past the distance at which a drag
   * begins, towards where the drag goes, and a pixel further each time no drag has come of it yet.
   *
   * @return where the pointer is now: where it was pressed, if the whole way is too short for this.
   */
  private static Point beginTheDrag(Robot robot, Point from, Point to, DragHeard dragged) {
    int reach = DragSource.getDragThreshold() + PAST_THE_THRESHOLD;

    // A way that short is gone in its steps, as it always was.
    if (Math.max(Math.abs(to.x - from.x), Math.abs(to.y - from.y)) <= reach + MOVED_AGAIN + 1) {
      return from;
    }

    Point at = from;

    for (int again = 0; again <= MOVED_AGAIN; again++) {
      at = towards(from, to, reach + again);

      robot.mouseMove(at.x, at.y);

      if (dragged.within(MOVED_AGAIN_AFTER_MS)) {
        break;
      }
    }

    return at;
  }

  /**
   * Waits until the application has been told of the drag, for as long as a press is waited for and
   * no longer, and keeps the pointer moving meanwhile, a pixel on and a pixel back. A component
   * that begins drag and drop on the press is sent no drag event: once the system has the drag,
   * only a move after that says so, and the moves before it are thrown away.
   *
   * @param begun where the first move left the pointer, which is where this leaves it.
   */
  private static void awaitTheDrag(
      Robot robot, Point begun, Point to, DragHeard dragged, Deadline deadline) {

    long until = System.nanoTime() + deadline.atMost(DELIVERY_TIMEOUT_MS) * 1_000_000;
    Point on = towards(begun, to, 1);

    while (!dragged.within(DRAG_STEP_DELAY_MS) && System.nanoTime() < until) {
      robot.mouseMove(on.x, on.y);
      robot.delay(1);
      robot.mouseMove(begun.x, begun.y);
    }
  }

  /** The point a number of pixels along the longer side of the way from one point to another. */
  private static Point towards(Point from, Point to, int far) {
    int dx = to.x - from.x;
    int dy = to.y - from.y;
    int longer = Math.max(Math.abs(dx), Math.abs(dy));

    return new Point(from.x + dx * far / longer, from.y + dy * far / longer);
  }

  /**
   * Waits until the event thread has run what was waiting for it at this moment, for as long as a
   * press is waited for and no longer. Whatever comes of the wait, the drag goes on.
   *
   * <p>A wait of its own, and no call that can run out: a busy application is no fault here, and
   * nothing that is told of a call that ran out is told of this.
   */
  private static void awaitTheEventThread(Deadline deadline) {
    // An event thread is running: it has just dispatched the press.
    if (!Edt.isRunning()) {
      return;
    }

    CountDownLatch caughtUp = new CountDownLatch(1);

    EventQueue.invokeLater(caughtUp::countDown);

    try {
      caughtUp.await(deadline.atMost(DELIVERY_TIMEOUT_MS), TimeUnit.MILLISECONDS);
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
    }
  }

  @Override
  public DragWatch watchADrag(@Nullable Component pressed, Point farEnd, Set<DragSource> sources) {
    return GraphicsEnvironment.isHeadless()
        ? DragWatch.deaf()
        : DragWatch.listening(pressed, farEnd, sources);
  }

  @Override
  public void release() {
    Robot held = robot;

    // One call to the display, and nothing after it: this runs on the event thread.
    if (held != null) {
      held.mouseRelease(InputEvent.getMaskForButton(MouseEvent.BUTTON1));
    }
  }

  @Override
  public void giveUp(Point back, boolean escape, Deadline deadline) throws ToolException {
    Robot robot = robot();

    if (escape) {
      robot.keyPress(KeyEvent.VK_ESCAPE);
      robot.keyRelease(KeyEvent.VK_ESCAPE);
      robot.delay(DRAG_STEP_DELAY_MS);
    }

    robot.mouseMove(back.x, back.y);
    robot.delay(DRAG_STEP_DELAY_MS);
    robot.mouseRelease(InputEvent.getMaskForButton(MouseEvent.BUTTON1));
    robot.delay(DRAG_STEP_DELAY_MS);
  }

  private static boolean isMoveTo(AWTEvent event, Point screen) {
    return event instanceof MouseEvent mouse
        && (mouse.getID() == MouseEvent.MOUSE_MOVED || mouse.getID() == MouseEvent.MOUSE_ENTERED)
        && Math.abs(mouse.getXOnScreen() - screen.x) <= AIM_TOLERANCE
        && Math.abs(mouse.getYOnScreen() - screen.y) <= AIM_TOLERANCE;
  }

  private static boolean isPressAt(AWTEvent event, Point screen) {
    return event instanceof MouseEvent mouse
        && mouse.getID() == MouseEvent.MOUSE_PRESSED
        && Math.abs(mouse.getXOnScreen() - screen.x) <= AIM_TOLERANCE
        && Math.abs(mouse.getYOnScreen() - screen.y) <= AIM_TOLERANCE;
  }

  private static boolean isPressOf(AWTEvent event, int keyCode) {
    return event instanceof KeyEvent key
        && key.getID() == KeyEvent.KEY_PRESSED
        && key.getKeyCode() == keyCode;
  }

  private static boolean isTyped(AWTEvent event) {
    return event.getID() == KeyEvent.KEY_TYPED;
  }

  private static int keyCodeFor(char character) {
    if (character > 126 || (character < ' ' && character != '\n' && character != '\t')) {
      return KeyEvent.VK_UNDEFINED;
    }

    int shifted = SHIFTED_SYMBOLS.indexOf(character);
    char base = shifted >= 0 ? UNSHIFTED_SYMBOLS.charAt(shifted) : character;

    return KeyEvent.getExtendedKeyCodeForChar(base);
  }

  /**
   * Hears that the application has been told of a drag: a drag event was dispatched to a component,
   * or drag and drop said that the pointer moved. A component that begins drag and drop on the
   * press itself is sent no drag event at all: the system has the drag by then, and tells the drag
   * source.
   */
  private static final class DragHeard extends DragSourceAdapter
      implements AWTEventListener, AutoCloseable {

    private final CountDownLatch heard = new CountDownLatch(1);

    static DragHeard listening() {
      DragHeard listener = new DragHeard();

      Toolkit.getDefaultToolkit().addAWTEventListener(listener, AWTEvent.MOUSE_MOTION_EVENT_MASK);
      DragSource.getDefaultDragSource().addDragSourceMotionListener(listener);

      return listener;
    }

    @Override
    public void eventDispatched(AWTEvent event) {
      if (event.getID() == MouseEvent.MOUSE_DRAGGED) {
        heard.countDown();
      }
    }

    @Override
    public void dragMouseMoved(DragSourceDragEvent event) {
      heard.countDown();
    }

    /** Whether it was heard within a while. Nothing fails where it was not. */
    boolean within(long millis) {
      try {
        return heard.await(millis, TimeUnit.MILLISECONDS);
      } catch (InterruptedException e) {
        Thread.currentThread().interrupt();

        return false;
      }
    }

    @Override
    public void close() {
      Toolkit.getDefaultToolkit().removeAWTEventListener(this);
      DragSource.getDefaultDragSource().removeDragSourceMotionListener(this);
    }
  }

  /** Counts the events Robot's input should produce as the JVM dispatches them. */
  private static final class Delivery implements AWTEventListener, AutoCloseable {

    private final Predicate<AWTEvent> expected;
    private final CountDownLatch pending;
    private final int count;

    private Delivery(int count, Predicate<AWTEvent> expected) {
      this.count = count;
      this.expected = expected;
      this.pending = new CountDownLatch(count);
    }

    static Delivery of(long eventMask, int count, Predicate<AWTEvent> expected) {
      Delivery delivery = new Delivery(count, expected);
      Toolkit.getDefaultToolkit().addAWTEventListener(delivery, eventMask);

      return delivery;
    }

    @Override
    public void eventDispatched(AWTEvent event) {
      if (expected.test(event)) {
        pending.countDown();
      }
    }

    /** Waits for the expected events, and fails the call if they don't all come. */
    void await(String what, Deadline deadline) throws ToolException {
      try {
        if (pending.await(deadline.atMost(DELIVERY_TIMEOUT_MS), TimeUnit.MILLISECONDS)) {
          return;
        }
      } catch (InterruptedException e) {
        Thread.currentThread().interrupt();
      }

      throw notDelivered(what, count, (int) (count - pending.getCount()));
    }

    @Override
    public void close() {
      Toolkit.getDefaultToolkit().removeAWTEventListener(this);
    }
  }
}
