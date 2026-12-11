package com.digitalpetri.swingagent.ui;

import java.awt.Component;
import java.awt.Point;
import java.awt.Rectangle;
import java.awt.dnd.DragSource;
import java.awt.image.BufferedImage;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.LongConsumer;
import org.jspecify.annotations.Nullable;

/**
 * Real input and real pixels: what the operating system delivers and shows, as {@link
 * java.awt.Robot} reaches it.
 *
 * <p>An interface so that what the agent does around real input, such as looking again before it
 * sends any, can be tested where no display exists.
 */
interface RealInput {

  /**
   * The setting with which whoever launches the application says whose display it is on. One
   * setting for input and pixels both, because it is one judgement: a display is the application's
   * own, or it may be a person's.
   */
  String SETTING = "SWING_AGENT_OWN_DISPLAY";

  /**
   * No real input and no real pixels: every use of it is refused, and says which setting would
   * allow it.
   *
   * <p>This is what an application has unless its launcher says that the display is the
   * application's own. Real input moves the pointer and presses the keys of whatever display the
   * application is on, and real pixels are everything that display shows. On a developer's desktop
   * all of it is the developer's. In a container the display is the application's own, and the
   * container's image says so.
   */
  RealInput WITHHELD =
      new RealInput() {

        @Override
        public void requireOwnDisplay(String otherwise) throws ToolException {
          throw new ToolException(
                  ToolException.Code.ROBOT_UNAVAILABLE,
                  "this display may be a person's own, so the agent does not move its pointer,"
                      + " press its keys or read its screen. Whoever launches the application says"
                      + " that the display is the application's own with "
                      + SETTING
                      + "=yes, as a"
                      + " container's image does. "
                      + otherwise)
              .with("setting", SETTING);
        }

        @Override
        public boolean canBeSent() {
          return false;
        }

        @Override
        public Clicked click(Point screen, int button, int clicks, Deadline deadline)
            throws ToolException {
          requireOwnDisplay("");

          return Clicked.WHOLE;
        }

        @Override
        public void key(Keys.Stroke stroke, Deadline deadline) throws ToolException {
          requireOwnDisplay("");
        }

        @Override
        public void type(String text, Deadline deadline) throws ToolException {
          requireOwnDisplay("");
        }

        @Override
        public long typingMs(String text) {
          return 0;
        }

        @Override
        public void move(Point screen, Deadline deadline) throws ToolException {
          requireOwnDisplay("");
        }

        @Override
        public void wheel(Point screen, int notches, boolean sideways, Deadline deadline)
            throws ToolException {
          requireOwnDisplay("");
        }

        @Override
        public void dragTo(Point from, Point to, Deadline deadline) throws ToolException {
          requireOwnDisplay("");
        }

        @Override
        public void release() {}

        @Override
        public void giveUp(Point back, boolean escape, Deadline deadline) throws ToolException {
          requireOwnDisplay("");
        }

        @Override
        public BufferedImage capture(Rectangle screenArea) throws ToolException {
          requireOwnDisplay("");

          throw new IllegalStateException("real pixels are withheld, and said otherwise");
        }
      };

  /**
   * Passes if the display is the application's own, before anything is done towards sending it
   * input or reading it.
   *
   * @param otherwise what a caller can do instead, to end the refusal with.
   * @throws ToolException {@code robot_unavailable} if the display may be a person's.
   */
  default void requireOwnDisplay(String otherwise) throws ToolException {}

  /**
   * Whether real input can be sent at all: the display is the application's own, and there is one.
   * Asked where the agent would choose real input of its own accord, so that it never chooses what
   * is then refused.
   */
  default boolean canBeSent() {
    return true;
  }

  /**
   * Has the moment the next action's first input is sent told, once: the first press of a button or
   * a key, or turn of the wheel, and for a move that presses nothing, the pointer's first move. A
   * move that only brings the pointer to where a button is then pressed is no such input. Told by
   * {@link System#nanoTime()}, just before the input goes to the display.
   *
   * @param told whom to tell, or null to tell nobody of input that has not been sent yet.
   */
  default void tellTheFirstInput(@Nullable LongConsumer told) {}

  /**
   * Moves the pointer to a point on screen and clicks. The last press is held until the application
   * has taken it, or plainly will not, and never longer than real input is given to arrive.
   *
   * @param clicks how many times: 2 is a double click. Whether two presses are one double click is
   *     the display's to say, by the time between them, and it says so in the click count it gives
   *     each press.
   * @return what the presses arrived as: {@link Clicked#WHOLE} where they arrived as the one click
   *     asked for, and none was taken after its release.
   * @throws ToolException {@code input_not_delivered}, with {@code "started": true}, if no press
   *     reached this JVM in time, or the first did and the rest are not coming; {@code
   *     edt_timeout}, with {@code "started": true}, if the first did and the rest, or the last
   *     one's release and click, had not been dispatched when the call's time ran out, or the time
   *     ran out before a press, with {@code sent}, how many were; {@code invalid_argument} if the
   *     click would have to wait out the display's double-click time after the last press at that
   *     point, and the call's time can't hold the wait.
   */
  Clicked click(Point screen, int button, int clicks, Deadline deadline) throws ToolException;

  /**
   * What became of a click's presses, where anything is to be said of them.
   *
   * @param apart what the presses arrived as, where the display counted them apart; or null.
   * @param releasedFirst the press whose release the application had before it took the press; or
   *     null.
   */
  record Clicked(@Nullable Apart apart, @Nullable ReleasedFirst releasedFirst) {

    /** The presses arrived as the one click asked for, and none was taken after its release. */
    static final Clicked WHOLE = new Clicked(null, null);
  }

  /**
   * A press of a click that the application took only after its release: it consumed the press, and
   * dispatched it again once the button was let go. What acts on a release after its press then did
   * nothing, or acted where an earlier press was. Nothing is sent again: on a component pressed
   * before, a click heard the wrong way round is not always nothing.
   *
   * @param press which press of the click, from 1.
   * @param heldMs how long the button was down for that press.
   */
  record ReleasedFirst(int press, long heldMs) {

    /** What the answer says of it. */
    Map<String, Object> toJson() {
      Map<String, Object> json = new LinkedHashMap<>();
      json.put("press", press);
      json.put("heldMs", heldMs);

      return json;
    }
  }

  /**
   * The presses of a multiple click that the display counted apart: it gave the last of them a
   * lower click count than the click has, so the application had them as more than one click.
   *
   * @param presses each press of the display's, in the order this JVM dispatched them.
   * @param finished whether the last press's release and then its click were dispatched, which is
   *     the last event of a click: whatever is put on the event queue after that comes after all of
   *     it.
   * @param multiClickMs the display's double-click time, as the toolkit says it; null where it does
   *     not say.
   */
  record Apart(List<Press> presses, boolean finished, @Nullable Integer multiClickMs) {

    /**
     * One press of the display's, as it arrived.
     *
     * @param clickCount the click count the display gave it.
     * @param receivedMs when this JVM received it, in the time of {@link
     *     System#currentTimeMillis()}. The display judges by its own clock, which this JVM can't
     *     read, so this is near that time and not it.
     * @param taker the component that took it.
     * @param at where, in the taker's coordinates.
     * @param passedTo the components the press was sent on to, in its handling, at the same point:
     *     a table's cell editor, for one.
     */
    record Press(
        int clickCount, long receivedMs, Component taker, Point at, List<Component> passedTo) {}

    /** The click count of the last press: as many clicks as the application has had at the end. */
    int lastClickCount() {
      return presses.get(presses.size() - 1).clickCount();
    }

    /** The time between each press and the next, as this JVM received them. */
    List<Long> gapsMs() {
      List<Long> gaps = new ArrayList<>();

      for (int i = 1; i < presses.size(); i++) {
        gaps.add(presses.get(i).receivedMs() - presses.get(i - 1).receivedMs());
      }

      return gaps;
    }

    /**
     * The time before each press that the display counted from one again, as this JVM received
     * them: where the display started its count again, for a reason that is to be told.
     */
    List<Long> restartGapsMs() {
      List<Long> gaps = new ArrayList<>();

      for (int i = 1; i < presses.size(); i++) {
        if (presses.get(i).clickCount() != presses.get(i - 1).clickCount() + 1) {
          gaps.add(presses.get(i).receivedMs() - presses.get(i - 1).receivedMs());
        }
      }

      return gaps;
    }

    /**
     * What the answer says of it: each press's click count, the gaps between them, and the time.
     */
    Map<String, Object> toJson() {
      List<Integer> clickCounts = new ArrayList<>();

      for (Press press : presses) {
        clickCounts.add(press.clickCount());
      }

      Map<String, Object> json = new LinkedHashMap<>();
      json.put("clickCounts", clickCounts);
      json.put("gapsMs", gapsMs());

      if (multiClickMs != null) {
        json.put("multiClickMs", multiClickMs);
      }

      return json;
    }
  }

  /** Presses and releases a key with its modifiers. */
  void key(Keys.Stroke stroke, Deadline deadline) throws ToolException;

  /** Types text key by key. */
  void type(String text, Deadline deadline) throws ToolException;

  /**
   * How long typing a text takes, at the least: the pauses between its keys. A text that could not
   * be typed within a call's time is refused before the first key is sent.
   */
  long typingMs(String text);

  /**
   * Moves the pointer to a point on screen and leaves it there.
   *
   * @throws ToolException {@code input_not_delivered} if no mouse event reached this JVM in time.
   */
  void move(Point screen, Deadline deadline) throws ToolException;

  /**
   * Turns the wheel with the pointer at a point on screen.
   *
   * @param notches how far: down for a positive number, up for a negative one.
   * @param sideways whether shift is held meanwhile, which is how a wheel scrolls to the right and
   *     to the left.
   */
  void wheel(Point screen, int notches, boolean sideways, Deadline deadline) throws ToolException;

  /**
   * The first half of a drag: presses the left button at one point on screen, moves to another in
   * steps, and rests there with the button held. Where the press comes to nothing the button is let
   * go before this throws.
   */
  void dragTo(Point from, Point to, Deadline deadline) throws ToolException;

  /**
   * Lets the left button go where the pointer is. It waits for nothing and sleeps for nothing, so
   * that it can be the last statement of the turn of the event thread that looked at where the drop
   * goes.
   */
  void release();

  /**
   * Gives a held drag up: presses Escape where asked, which is how a drag and drop is cancelled,
   * takes the pointer back to a point and lets the button go there.
   *
   * @param escape whether to press Escape. Only where a drag and drop is in fact under way:
   *     anywhere else the key goes to whatever has the focus.
   */
  void giveUp(Point back, boolean escape, Deadline deadline) throws ToolException;

  /**
   * Begins to hear what becomes of a drag, before its press is sent: whether drag and drop takes it
   * up, and how it ends. Where nothing can be heard, as with no display, the watch says that it
   * listens to nothing.
   *
   * <p>Handed over here, with the input it is the other half of, so that what the agent does with
   * what a watch heard can be tested where no display exists.
   *
   * @param pressed the component that takes the press, if anything does.
   * @param farEnd where on screen the button is to be let go.
   * @param sources drag sources beside the default one that may carry the drag.
   */
  default DragWatch watchADrag(@Nullable Component pressed, Point farEnd, Set<DragSource> sources) {
    return DragWatch.deaf();
  }

  /** The pixels of an area of the screen, as a user sees them. */
  BufferedImage capture(Rectangle screenArea) throws ToolException;
}
