package com.digitalpetri.swingagent.ui;

import com.digitalpetri.swingagent.protocol.Fields;
import com.digitalpetri.swingagent.ui.PerformContext.Aim;
import com.digitalpetri.swingagent.ui.PerformContext.Sight;
import com.digitalpetri.swingagent.ui.PerformRequest.Drop;
import com.digitalpetri.swingagent.ui.PerformRequest.Seen;
import com.digitalpetri.swingagent.ui.Performer.Method;
import com.digitalpetri.swingagent.ui.Performer.Plan;
import com.digitalpetri.swingagent.ui.Performer.RealStep;
import com.digitalpetri.swingagent.ui.ToolException.Code;
import java.awt.Component;
import java.awt.Container;
import java.awt.Dimension;
import java.awt.HeadlessException;
import java.awt.Point;
import java.awt.Rectangle;
import java.awt.Toolkit;
import java.awt.dnd.InvalidDnDOperationException;
import java.awt.image.BufferedImage;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import javax.swing.JComponent;
import javax.swing.JList;
import javax.swing.JTable;
import javax.swing.JTree;
import javax.swing.RepaintManager;
import javax.swing.SwingUtilities;
import javax.swing.text.JTextComponent;
import org.jspecify.annotations.Nullable;

/**
 * Drag planning, drop-target verification, real drag execution, and drag-and-drop retry for {@link
 * Performer}.
 */
final class DragPerformer {

  /**
   * How long drag and drop is waited for to say how a drag ended; and how long the release of a
   * drag is waited for where hearing it decides something: the drag was to be drag and drop, and
   * the component that was pressed followed it to the far end.
   */
  private static final long DROP_END_WAIT_MS = 3000;

  /** How long the release of any other drag is waited for, as it always was. */
  private static final long DROP_BEGIN_WAIT_MS = 300;

  /**
   * How long the agent waits, at the most, for a quiet moment after a drag that drag and drop did
   * not take up, before the drag is sent once more, and the pause between the two looks that both
   * find nothing waiting for the event thread. It is a wait and no condition: when it is over the
   * drag is sent, quiet or not.
   */
  private static final long ONCE_MORE_SETTLE_MS = 1000;

  private static final long ONCE_MORE_QUIET_MS = 150;

  /**
   * How often the last look gives other work that is waiting for the event thread the chance to run
   * first.
   */
  private static final int LAST_LOOKS = 3;

  /**
   * How often a region is given the chance to paint what is waiting to be painted, before it is
   * called restless.
   */
  private static final int PAINTS_BEFORE_THE_LAST_LOOK = 3;

  /**
   * Why a drag that was not taken up was not sent again. The wire form is the lower-case name.
   *
   * <p>Two of them are about time, and are told apart: a reader who is told that the call's time
   * was too short raises it, and against an event thread that does not answer that helps nothing.
   */
  private enum NotSentAgain {
    /** What was left of the call's time does not hold the gesture again. */
    OUT_OF_TIME("the call's time does not hold a second gesture"),

    /** The event thread did not answer the agent's own questions before the call's time ended. */
    EVENT_THREAD_BUSY(
        "the application's event thread did not answer in what was left of the call's time, so"
            + " the agent could not look at what is there now"),

    /** Real input would go to another window. */
    WINDOW_NOT_ACTIVE("the window the drag began in is no longer the active window");

    private final String inWords;

    NotSentAgain(String inWords) {
      this.inWords = inWords;
    }
  }

  /**
   * What became of one gesture of a real drag, as its watch heard it.
   *
   * @param takenUp whether drag and drop said anything of the drag.
   * @param notTakenUp whether drag and drop did not take the drag up, as {@link DragWatch} says it.
   *     Neither of the two is a drag of which the agent heard too little to say.
   * @param dragsHeard how many drag events the component that was pressed was sent.
   * @param tookMs how long the gesture took, from before the press until what was heard of its end.
   * @param facts what the answer says of the gesture, under {@code dropped}.
   */
  private record Heard(
      boolean takenUp,
      boolean notTakenUp,
      int dragsHeard,
      long tookMs,
      Map<String, Object> facts) {}

  /**
   * What a drag's far end is, once it has been judged: found, counted, of the size it is to have,
   * the point showing with nothing in the way, and showing what was seen.
   */
  private record FarEnd(UiNode onto, Point release, Map<String, Object> dropped) {}

  /**
   * A real drag, planned: one gesture of it can be sent, and sent again.
   *
   * <p>Beside what the gesture needs it holds what a second gesture is held to. A drag is sent
   * again only where the same component takes the press and the agent judges it as it did: the
   * first gesture may have moved what was under the pointer, and then the same point is a press on
   * something else.
   */
  final class DragStep implements RealStep {

    private final Point from;
    private final Point to;
    private final Drop drop;
    private final Map<String, Object> dropped;
    private final @Nullable Component sourceTop;

    /** The component that takes the press, if anything does. */
    private final @Nullable Component pressed;

    /** How the agent tells that drag and drop stands ready there, or null where it can't. */
    private final DragStarts.@Nullable Ready ready;

    /** Whether the caller says that the drag was drag and drop before. */
    private final boolean known;

    DragStep(
        Point from,
        Point to,
        Drop drop,
        Map<String, Object> dropped,
        @Nullable Component sourceTop,
        @Nullable Component pressed,
        DragStarts.@Nullable Ready ready,
        boolean known) {

      this.from = from;
      this.to = to;
      this.drop = drop;
      this.dropped = dropped;
      this.sourceTop = sourceTop;
      this.pressed = pressed;
      this.ready = ready;
      this.known = known;
    }

    DragStarts.@Nullable By readyBy() {
      return ready != null ? ready.by() : null;
    }

    /** Sends the gesture once, and says what was heard of it. */
    Heard send(RealInput input, Deadline deadline) throws ToolException {
      return dragAndWatch(input, this, deadline);
    }

    @Override
    public void run(RealInput input, Deadline deadline) throws ToolException {
      send(input, deadline);
    }
  }

  private final Performer performer;
  private final Refs refs;
  private final Roots roots;
  private final RealInput input;

  DragPerformer(Performer performer, Refs refs, Roots roots, RealInput input) {
    this.performer = performer;
    this.refs = refs;
    this.roots = roots;
    this.input = input;
  }

  /**
   * Plans a drag: a press on the target, or on an item of it or a point in it, the way to where it
   * is dropped with the button held, and the release there. Where it is dropped is a target like
   * any other, an item of it, or a point in it given from its corner: a component the agent can't
   * see into, such as one that draws a page, takes a drop at a point.
   *
   * <p>A drag is input or nothing. Synthesized events make the drag a component follows with its
   * own mouse listeners. The drag that the system carries, which is what Swing's drag and drop is,
   * they can't begin: that takes real input.
   */
  Plan planDrag(PerformRequest request, PerformContext ctx) throws ToolException {
    Drop to = request.to();

    if (to == null) {
      throw new ToolException(Code.INVALID_ARGUMENT, "drag needs to: where to drop");
    }

    boolean addressesItem = !request.item().isEmpty();
    boolean dropsOnItem = !to.item().isEmpty();

    if (addressesItem && request.at() != null || dropsOnItem && to.at() != null) {
      throw new ToolException(Code.INVALID_ARGUMENT, "give an item or a point, not both");
    }

    if (request.method() == Method.COMPONENT) {
      throw new ToolException(
              Code.UNSUPPORTED,
              "a drag has no component-level equivalent; use method robot or events")
          .with(Fields.ABOUT, Fields.METHOD);
    }

    UiNode source = performer.target(request, ctx);
    if (request.method() == Method.EVENTS && startsDragAndDrop(source.component)) {
      throw dragAndDropNeedsRealInput(source);
    }

    if (request.method() != Method.EVENTS) {
      input.requireOwnDisplay(
          "A drag that a component follows with its own mouse listeners can be made with"
              + " method events. Drag and drop can't: it takes real input.");
    }

    Method method = request.method() == Method.EVENTS ? Method.EVENTS : Method.ROBOT;

    FarEnd far = judgeFarEnd(to, false, ctx);

    UiNode onto = far.onto();
    Point release = far.release();
    Map<String, Object> dropped = far.dropped();

    // Only now is where the drag starts touched: its item scrolled to, a tree's nodes expanded on
    // the way. The far end has been judged, so a drop that is refused for its far end leaves the
    // source as it was.
    Items.Target item = addressesItem ? Performer.enabledItem(source, request.item()) : null;
    Point from =
        request.at() != null ? Performer.aimAt(source, request.at()) : Performer.aim(source, item);

    Map<String, Object> result =
        performer.result(
            request,
            source,
            item,
            method,
            method == Method.EVENTS
                ? "MouseEvent.MOUSE_PRESSED, MOUSE_DRAGGED and MOUSE_RELEASED dispatched to the"
                    + " component"
                : "Robot.mousePress(), mouseMove() and mouseRelease()",
            ctx);

    result.put(Fields.DROPPED, dropped);

    Component pressed = source.component;
    Component released = onto.component;

    if (method == Method.EVENTS) {
      return Plan.onEdt(
          result,
          () -> {
            try {
              // The far end is looked at once more between the last move and the release: what the
              // source's own listeners did on the press and the moves has happened by then.
              EventInput.drag(pressed, from, released, release, () -> lastLook(to, dropped));
            } catch (EventInput.DragGivenUp givenUp) {
              throw givenUp
                  .refusal()
                  .with(Fields.SENT, givenUp.sent())
                  .with(Fields.ESCAPE, false)
                  .with(Fields.LAST_LOOK, true);
            } catch (EventInput.DragCutShort cut) {
              // A listener threw. The press it had been sent was followed by a release all the
              // same, and the answer says what was sent: the source heard that much.
              if (cut.getCause() instanceof InvalidDnDOperationException
                  || cut.getCause() instanceof HeadlessException) {
                // One of the component's own listeners answered the drag by starting drag and drop.
                throw dragAndDropNeedsRealInput(source).with(Fields.SENT, cut.sent());
              }

              throw ToolException.internal(cut.getCause()).with(Fields.SENT, cut.sent());
            }

            return null;
          });
    }

    Point fromScreen = new Point(from);
    SwingUtilities.convertPointToScreen(fromScreen, pressed);

    Point toScreen = new Point(release);
    SwingUtilities.convertPointToScreen(toScreen, released);

    // Which component takes the press, and whether drag and drop stands ready there: told now,
    // from the component alone, since a drag that is not taken up says nothing of itself.
    Component taker = EventInput.takerAt(pressed, from, true);
    Component under = SwingUtilities.getDeepestComponentAt(released, release.x, release.y);

    DragStarts.Ready ready =
        taker == null
            ? null
            : DragStarts.at(
                taker,
                SwingUtilities.convertPoint(pressed, from, taker),
                under != null ? under : released);

    // Said of every real drag for which it holds, so that whoever reads the answer can see how
    // the agent judged the component.
    if (ready != null) {
      dropped.put("readyBy", ready.by().wire());
    }

    return new Plan(
            result,
            () -> Performer.bringToFront(source.window()),
            new DragStep(
                fromScreen,
                toScreen,
                to,
                dropped,
                source.top,
                taker,
                ready,
                request.wasDragAndDrop()),
            source.top,
            new Aim(
                source.ref,
                List.of(item != null ? item.description() : "", onto.ref, toScreen),
                fromScreen))
        .then((json, deadline) -> {
          // What the drag came to, from the gesture that was carried out last: the answer is this
          // plan's, which was made before the window was raised.
          Map<String, Object> said = ctx.whatTheDragCameTo.getAndSet(null);

          if (said != null) {
            dropped.putAll(said);
          }
        });
  }

  /**
   * Sends a real drag, and says in the answer what was heard of it. Where its caller says that the
   * drag was drag and drop before, and drag and drop does not take it up, sends the same gesture
   * once more, and never a third time.
   *
   * <p><b>What the agent judges is said, and nothing is done for it.</b> Where the agent tells from
   * the component that drag and drop stands ready, and the drag is not taken up, the answer says
   * so: {@code takenUp: false}. The judgement can be wrong, and a component that follows a drag
   * itself has then done with it whatever it does. So nothing more is sent.
   *
   * <p><b>A second gesture needs the caller's word</b> that the drag was drag and drop when it was
   * made before, which only a caller that kept it knows and no component says. A busy application
   * now and then lets such a drag come to nothing: what its press set up is undone before the drag
   * begins, and Swing then starts no drag and drop and tells nobody. A person drags again, and so
   * does the agent, <b>where it is the same gesture</b>: with time left for it, with the window
   * still the active one, and with a plan made anew in which the same component takes the press,
   * the agent judges it as it did, and the item, the points and the far end are what they were.
   *
   * <ul>
   *   <li>No time left, the event thread not answering, or the window no longer active: {@code
   *       drag_not_taken_up}, with {@code attempts: 1} and why. The drag is known to have been
   *       lost, and nothing can be done.
   *   <li>Another plan: nothing more is sent, and the answer is the first gesture's, with {@code
   *       takenUp: false}. What changed under the first gesture may be what it did.
   * </ul>
   *
   * @param forTheFirst the time the first gesture has: the call's, or half of it where the call
   *     says by its arguments that it may send the drag twice.
   * @param deadline the call's time, which the second gesture has what is left of.
   * @throws ToolException {@code drag_not_taken_up} as above, or with {@code attempts: 2} where the
   *     second gesture was not taken up either. Whatever else the second gesture fails with, as any
   *     drag does, says that it was the second. And {@code edt_timeout} with {@code released} where
   *     the application had not taken a gesture's release when the call's time ended: see {@link
   *     #releaseNotHeard}.
   */
  void sendADrag(
      PerformRequest request,
      Plan plan,
      DragStep first,
      PerformContext ctx,
      Deadline forTheFirst,
      Deadline deadline)
      throws ToolException {

    Heard heard = first.send(input, forTheFirst);

    Map<String, Object> said = new LinkedHashMap<>(heard.facts());

    ctx.whatTheDragCameTo.set(said);

    // Taken up, or a drag of which nothing was to be expected, or one of which too little was
    // heard to say: answered as it is.
    if (!heard.notTakenUp() || !(first.known || first.ready != null)) {
      return;
    }

    said.put(Fields.TAKEN_UP, false);
    said.put("dragsHeard", List.of(heard.dragsHeard()));

    if (!first.known) {
      return;
    }

    DragStep second = theSameDragAgain(request, plan, first, heard, deadline);

    if (second == null) {
      return;
    }

    Heard again;

    try {
      again = second.send(input, deadline);
    } catch (ToolException e) {
      throw e.with(Fields.ATTEMPTS, 2);
    }

    if (again.notTakenUp()) {
      throw notTakenUp(first, List.of(heard.dragsHeard(), again.dragsHeard()), null);
    }

    // Taken up at the second attempt only where its watch heard drag and drop: the answer says
    // which, and where neither was heard it says that the drag was sent twice and no more.
    Map<String, Object> after = new LinkedHashMap<>(again.facts());

    after.put(Fields.ATTEMPTS, 2);
    after.put("dragsHeard", List.of(heard.dragsHeard()));

    ctx.whatTheDragCameTo.set(after);
  }

  /**
   * The same drag, planned anew for a second gesture; null where what is there now is not what the
   * first gesture was planned on, so that nothing more is sent.
   *
   * @throws ToolException {@code drag_not_taken_up} with {@code attempts: 1} where the same gesture
   *     can't be sent: for want of time, because the event thread does not answer, or because the
   *     window is no longer the active one.
   */
  private @Nullable DragStep theSameDragAgain(
      PerformRequest request, Plan plan, DragStep first, Heard heard, Deadline deadline)
      throws ToolException {

    List<Integer> dragsHeard = List.of(heard.dragsHeard());
    Plan again;

    try {
      awaitAQuietMoment(deadline);

      // The same gesture takes as long again, and a call that runs out in the middle of it has
      // left a button down for nothing.
      if (deadline.remainingMs() < heard.tookMs() + ONCE_MORE_QUIET_MS) {
        throw notTakenUp(first, dragsHeard, NotSentAgain.OUT_OF_TIME);
      }

      if (!Edt.call(() -> roots.isActive(plan.top()), deadline)) {
        throw notTakenUp(first, dragsHeard, NotSentAgain.WINDOW_NOT_ACTIVE);
      }

      again = Edt.call(() -> performer.planOnEdt(request, new PerformContext()), deadline);
    } catch (ToolException e) {
      if (e.code() == Code.DRAG_NOT_TAKEN_UP) {
        throw e;
      }

      // The event thread did not answer in what was left of the time. The drag is known to be
      // lost all the same, and that is what the call says: not that a question of its own went
      // unanswered. It says where the event thread was kept, as the timeout did.
      if (e.code() == Code.EDT_TIMEOUT) {
        throw notTakenUp(first, dragsHeard, NotSentAgain.EVENT_THREAD_BUSY)
            .with("stuckAt", e.detail("stuckAt"));
      }

      // What is there now is not what the first gesture was planned on.
      return null;
    }

    if (!again.aim().equals(plan.aim())
        || !(again.realInput() instanceof DragStep second)
        || second.pressed != first.pressed
        || second.readyBy() != first.readyBy()) {
      return null;
    }

    return second;
  }

  /**
   * Sends one gesture of a drag as real input and hears what becomes of it: from drag and drop, if
   * drag and drop took it up, whether the drop was accepted. Swing's drag and drop tells its drag
   * source when a drag has ended and how.
   *
   * @return what was heard, and what the answer says of it under {@code dropped}: {@code seen},
   *     {@code workWaiting} and {@code takenAfterMs} as the last look and the release left them;
   *     {@code takenUp: true} where drag and drop said anything; and {@code accepted} where it said
   *     how the drag ended.
   */
  private Heard dragAndWatch(RealInput input, DragStep drag, Deadline deadline)
      throws ToolException {

    Map<String, Object> dropped = drag.dropped;
    long began = System.nanoTime();

    try (DragWatch watch =
        input.watchADrag(
            drag.pressed, drag.to, drag.ready != null ? drag.ready.sources() : Set.of())) {

      // The first half: the press, the moves, and the rest over the far end with the button held.
      input.dragTo(drag.from, drag.to, deadline);

      try {
        lastLookAndRelease(input, drag.drop, dropped, drag.sourceTop, watch, deadline);
      } catch (ToolException refused) {
        // Nothing was let go. The drag is given up as a person gives one up: with Escape where drag
        // and drop is in fact under way, which its own listener says, and with no key anywhere
        // else, where Escape would go to whatever has the focus. Then the button is let go where
        // it was pressed.
        boolean escape = watch.takenUp();

        input.giveUp(drag.from, escape, deadline);

        List<Object> sent = new ArrayList<>();
        sent.add(Map.of("press", List.of(drag.from.x, drag.from.y)));
        sent.add(Map.of("moveTo", List.of(drag.to.x, drag.to.y)));

        if (escape) {
          sent.add(Map.of(Fields.KEY, "Escape"));
        }

        sent.add(Map.of("moveTo", List.of(drag.from.x, drag.from.y)));
        sent.add(Map.of("release", List.of(drag.from.x, drag.from.y)));

        throw refused
            .with(Fields.SENT, sent)
            .with(Fields.ESCAPE, escape)
            .with(Fields.LAST_LOOK, true);
      }

      if (watch.listens()) {
        // The end is told on the event thread, a little after the button is let go. If drag and
        // drop never took the drag up, nothing is told at all, and then the release itself is
        // what is heard, for a moment's wait.
        //
        // Longer only where it decides something and is on its way: drag and drop was to carry
        // the drag, and the component that was pressed followed it to the far end, so the system
        // does not have it and a busy application has yet to hear the release. A drag that a drag
        // source nobody listens to carries has neither, and is waited for no longer than ever.
        if (!watch.takenUp()) {
          boolean decides = (drag.known || drag.ready != null) && watch.heardToTheFarEnd();

          // With the caller's word that the drag was drag and drop before, the release is waited
          // for as long as the call has. Given up on sooner, a drag that is lost for all that was
          // heard would be answered as one of which too little was heard, with nothing said.
          long patience =
              !decides
                  ? DROP_BEGIN_WAIT_MS
                  : drag.known ? deadline.remainingMs() : DROP_END_WAIT_MS;

          watch.awaitWhatWasLetGo(deadline.atMost(patience));

          if (drag.known && decides && !watch.takenUp() && !watch.releaseHeard()) {
            throw releaseNotHeard(drag, watch.dragsHeard(), deadline);
          }
        }

        if (watch.takenUp()) {
          watch.awaitTheEnd(deadline.atMost(DROP_END_WAIT_MS));
        }

        // How long the application took to take what was let go: the time in which what another
        // thread or a timer posts runs before the drop.
        if (watch.takenAfterMs() != null && dropped.get(Fields.SEEN) instanceof Map<?, ?>) {
          dropped.put(Fields.TAKEN_AFTER_MS, watch.takenAfterMs());
        }
      }

      Map<String, Object> facts = new LinkedHashMap<>();

      for (String fact : List.of(Fields.SEEN, Fields.WORK_WAITING, Fields.TAKEN_AFTER_MS)) {
        if (dropped.containsKey(fact)) {
          facts.put(fact, dropped.get(fact));
        }
      }

      // Known only where drag and drop carried the drag. A drag by mouse listeners has nobody to
      // ask.
      if (watch.takenUp()) {
        facts.put(Fields.TAKEN_UP, true);
      }

      if (watch.accepted() != null) {
        facts.put("accepted", watch.accepted());
      }

      return new Heard(
          watch.takenUp(),
          watch.notTakenUp(),
          watch.dragsHeard(),
          (System.nanoTime() - began) / 1_000_000,
          facts);
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();

      throw new ToolException(Code.INTERNAL, "interrupted");
    }
  }

  /**
   * The last look at where a real drag is to be dropped, and the release, as one turn of the event
   * thread: the button is let go as the turn's last statement, so nothing can repaint between the
   * look and the release.
   *
   * <p>Where other work is waiting for the event thread, it is let run and the look is made again,
   * a few times. Where work is still waiting then, the button is let go all the same and the answer
   * says so: a busy application's queue is rarely empty, and a drop is not refused for that.
   *
   * @throws ToolException whatever the far end is refused for; nothing has been let go then.
   */
  private void lastLookAndRelease(
      RealInput input,
      Drop drop,
      Map<String, Object> dropped,
      @Nullable Component sourceTop,
      DragWatch watch,
      Deadline deadline)
      throws ToolException {

    for (int look = 1; ; look++) {
      boolean isLast = look == LAST_LOOKS;

      boolean letGo =
          Edt.call(
              () -> {
                // Real input goes to whatever window is active, as it did before the press.
                if (!roots.isActive(sourceTop)) {
                  throw new ToolException(
                      Code.INPUT_NOT_DELIVERED,
                      "the window the drag began in is no longer the active window, so the button"
                          + " was not let go over the target");
                }

                lastLook(drop, dropped);

                boolean workWaits =
                    Toolkit.getDefaultToolkit().getSystemEventQueue().peekEvent() != null;

                if (workWaits && !isLast) {
                  return false;
                }

                if (workWaits) {
                  dropped.put(Fields.WORK_WAITING, true);
                }

                watch.released();

                // The last statement of the turn that looked. It waits for nothing and sleeps for
                // nothing.
                input.release();

                return true;
              },
              deadline);

      if (letGo) {
        return;
      }
    }
  }

  /**
   * Judges the far end once more, with the button held, and notes what it showed at that moment
   * beside what it showed before the press. Call on the event thread.
   */
  private void lastLook(Drop drop, Map<String, Object> dropped) throws ToolException {
    FarEnd now = judgeFarEnd(drop, true, new PerformContext());

    if (now.dropped().get(Fields.SEEN) instanceof Map<?, ?> atRelease
        && dropped.get(Fields.SEEN) instanceof Map<?, ?> beforeThePress) {

      Map<String, Object> both = new LinkedHashMap<>();
      both.put(Fields.REGION, beforeThePress.get(Fields.REGION));
      both.put(Fields.HASH, beforeThePress.get(Fields.HASH));
      both.put(Fields.AT_RELEASE, atRelease.get(Fields.HASH));

      dropped.put(Fields.SEEN, both);
    }
  }

  /**
   * Judges where a drag is to be dropped, and touches nothing of where it starts. Asked when the
   * drag is planned, and asked again in the last look, with the button held, just before it is let
   * go.
   *
   * @param atRelease whether this is the last look: what was seen is then held to the picture the
   *     caller gave for that moment, where it gave one.
   */
  private FarEnd judgeFarEnd(Drop to, boolean atRelease, PerformContext ctx) throws ToolException {
    boolean dropsOnItem = !to.item().isEmpty();

    UiNode onto =
        Performer.asPart(
            Fields.TO, () -> performer.target(to.ref(), to.query(), to.matches(), "to", ctx));
    Integer ontoMatches = ctx.counted;

    // Where the far end is before it is aimed at, which may scroll it: a mark is drawn there too.
    if (!atRelease) {
      ctx.farEndAt = Sight.of(onto);
    }

    Performer.requireItems(onto, to.itemCount(), "to.item");
    Performer.requireColumns(onto, to.columnCount(), "to.item");
    requireSize(onto, to.size());

    Items.Target ontoItem =
        dropsOnItem ? Performer.asPart("to.item", () -> Items.locate(onto, to.item())) : null;
    Point release =
        to.at() != null ? Performer.aimAt(onto, to.at()) : Performer.aim(onto, ontoItem);

    // Where it lets go: the component, the point in that component's own units, and the item if one
    // was named.
    Map<String, Object> dropped = new LinkedHashMap<>();
    dropped.put(Fields.TARGET, performer.describe(onto));

    if (ontoMatches != null) {
      dropped.put(Fields.MATCH_COUNT, ontoMatches);
    }

    dropped.put(Fields.AT, List.of(release.x, release.y));

    // The component's own size, which a point in it is a place of: what a caller gives back as
    // to.size.
    dropped.put(Fields.SIZE, List.of(onto.component.getWidth(), onto.component.getHeight()));

    if (ontoItem != null) {
      dropped.put(Fields.ITEM, performer.describe(onto, ontoItem));
    }

    // Among how many it was dropped, an item named or not: on a table with no rows there is none to
    // name, and that it had none is what a caller that makes the drop again holds it to.
    Integer ontoItems = Items.count(onto);

    if (ontoItems != null) {
      dropped.put(Fields.ITEM_COUNT, ontoItems);
    }

    if (onto.component instanceof JTable table) {
      dropped.put(Fields.COLUMN_COUNT, table.getColumnCount());
    }

    // Which component is under that point, and so takes the drop: for one the agent can see into, a
    // child.
    Component under = SwingUtilities.getDeepestComponentAt(onto.component, release.x, release.y);
    UiNode took = under != null ? Snapshot.capture(refs, roots).nodeOf(under) : null;

    if (took != null) {
      dropped.put(Fields.ON, took.describe());
    }

    if (to.size() != null || to.seen() != null) {
      // A caller that gives the size, or what it saw, holds the drop to what it saw before: to this
      // component itself, and to nothing inside it or over it. Otherwise a child under the point is
      // allowed, and said.
      if (under != null && under != onto.component) {
        throw new ToolException(
                Code.OBSCURED,
                "something inside "
                    + onto
                    + " is under that point and would take the drop: "
                    + (took != null ? took : under.getClass().getName()))
            .with(Fields.ON, took != null ? took.describe() : null);
      }

      // And nothing of the same window lies over it there, whether or not it listens for the mouse:
      // a label on a veil takes no click, and a person could not drop through it all the same.
      Component above = aboveInItsWindow(onto, release);

      if (above != null) {
        UiNode lying = performer.nearestNode(above);

        throw new ToolException(
                Code.OBSCURED,
                "something of the same window lies over that point of "
                    + onto
                    + ": "
                    + (lying != null ? lying : above.getClass().getName()))
            .with(Fields.ON, lying != null ? lying.describe() : null);
      }

      Point onScreen = new Point(release);
      SwingUtilities.convertPointToScreen(onScreen, onto.component);

      // However the drop is sent. Synthesized events would reach the component under a dialog that
      // came up unasked, and a drop that is held goes through only where a person could make it.
      Component over = performer.windowOver(onto, onScreen);

      if (over != null) {
        UiNode window = Snapshot.capture(refs, roots).nodeOf(over);

        throw new ToolException(
                Code.OBSCURED,
                "another window holds that point of the screen and may lie over "
                    + onto
                    + ": "
                    + (window != null ? window : over.getClass().getName()))
            .with(Fields.WINDOW, window != null ? window.describe() : null);
      }
    }

    if (to.seen() != null) {
      // Last, and in this same turn: a picture taken in another call is of another moment, and a
      // component that repaints between the two would not be caught.
      dropped.put(Fields.SEEN, requireSeen(onto, to.seen(), atRelease));
    }

    return new FarEnd(onto, release, dropped);
  }

  /**
   * The failure of a drag that was drag and drop before and that drag and drop did not take up.
   *
   * <p>It says what was heard, and not what became of the application: the component that was
   * pressed followed the drag all the way and heard the release, and no drag source said anything.
   * Whether the component did something with the drag by itself is not the agent's to know.
   *
   * @param dragsHeard how many drag events the component that was pressed was sent, at each
   *     attempt.
   * @param notSentAgain why the gesture was sent once only, or null where it was sent twice.
   */
  private static ToolException notTakenUp(
      DragStep drag, List<Integer> dragsHeard, @Nullable NotSentAgain notSentAgain) {

    String heard =
        " The component that was pressed was sent the drag all the way to where the button was let"
            + " go, and the release after it, and no drag source said anything of the drag.";

    String message =
        notSentAgain == null
            ? "drag and drop did not take the drag up, at the first attempt or at the second."
                + heard
            : "drag and drop did not take the drag up, and the same gesture was not sent again: "
                + notSentAgain.inWords
                + "."
                + heard;

    return new ToolException(Code.DRAG_NOT_TAKEN_UP, message)
        .with(Fields.ATTEMPTS, dragsHeard.size())
        .with(
            Fields.WHY, notSentAgain != null ? notSentAgain.name().toLowerCase(Locale.ROOT) : null)
        .with("readyBy", drag.readyBy() != null ? drag.readyBy().wire() : null)
        .with("dragsHeard", dragsHeard);
  }

  /**
   * The failure of a drag that its caller says was drag and drop before, whose release the
   * application had not taken when the call's time ended.
   */
  private static ToolException releaseNotHeard(DragStep drag, int dragsHeard, Deadline deadline) {
    return new ToolException(
            Code.EDT_TIMEOUT,
            "the drag's button was let go, and the application had not taken the release in the"
                + " time the call had up to the end of this gesture, "
                + deadline.budgetMs()
                + " ms: its event thread did not answer. No drag source had said anything of the"
                + " drag, and the component that was pressed had been sent the drag all the way to"
                + " where the button was let go, so drag and drop had not taken it up. Look"
                + " before trying again.")
        .with("started", true)
        .with("released", true)
        .with("stuckAt", Edt.whereTheEventThreadIs())
        .with("readyBy", drag.readyBy() != null ? drag.readyBy().wire() : null)
        .with("dragsHeard", List.of(dragsHeard));
  }

  /**
   * Waits for a quiet moment after a drag that came to nothing, so that what the press and the
   * release set going on the event thread has had its turn before the drag is sent again: until the
   * event thread was found with nothing waiting twice, a pause apart, or until a second has passed.
   * <b>It is a wait, and no condition.</b> A timer that has not fired is not seen, and an
   * application that never goes quiet is waited for no longer: the drag is sent all the same, and
   * the plan that is made next says what is there.
   */
  private static void awaitAQuietMoment(Deadline deadline) throws ToolException {
    long until = System.nanoTime() + deadline.atMost(ONCE_MORE_SETTLE_MS) * 1_000_000;
    boolean wasQuiet = false;

    while (System.nanoTime() < until) {
      boolean quiet =
          Edt.call(
              () -> Toolkit.getDefaultToolkit().getSystemEventQueue().peekEvent() == null,
              deadline);

      if (quiet && wasQuiet) {
        return;
      }

      wasQuiet = quiet;

      Performer.sleep(ONCE_MORE_QUIET_MS);
    }
  }

  /** Whether a component begins Swing's drag and drop by itself when it is dragged. */
  private static boolean startsDragAndDrop(Component component) {
    if (!(component instanceof JComponent dragged) || dragged.getTransferHandler() == null) {
      return false;
    }

    return dragged instanceof JList<?> list && list.getDragEnabled()
        || dragged instanceof JTable table && table.getDragEnabled()
        || dragged instanceof JTree tree && tree.getDragEnabled()
        || dragged instanceof JTextComponent text && text.getDragEnabled();
  }

  private static ToolException dragAndDropNeedsRealInput(UiNode source) {
    return new ToolException(
            Code.UNSUPPORTED,
            source
                + " is dragged by drag and drop, which the system carries and synthesized events"
                + " can't begin: it takes real input, method robot, on a display of the"
                + " application's own")
        .with(Fields.ABOUT, Fields.METHOD);
  }

  /**
   * Holds a drop to the size its target had when the caller looked: a point from a component's
   * corner means a place only in a component of that size.
   *
   * @param expected the size the caller says the component has, or null if it says nothing.
   */
  private static void requireSize(UiNode node, @Nullable Dimension expected) throws ToolException {
    if (expected == null) {
      return;
    }

    Dimension now = node.component.getSize();

    if (!now.equals(expected)) {
      throw new ToolException(
              Code.AMBIGUOUS,
              node
                  + " is "
                  + now.width
                  + " by "
                  + now.height
                  + " and was to be "
                  + expected.width
                  + " by "
                  + expected.height
                  + ", so a point in it may no longer mean the place"
                  + " it meant; nothing was done")
          .with(Fields.SIZE, List.of(now.width, now.height))
          .with(Fields.EXPECTED, List.of(expected.width, expected.height))
          .with(Fields.PART, "to");
    }
  }

  /**
   * Holds a drop to what its target showed when the caller made it before: paints that part of the
   * target as the target paints itself, here and now, and compares. Call on the event thread.
   *
   * @return the region and its hash, where they are what the caller saw.
   * @throws ToolException {@link Code#AMBIGUOUS} with the picture as it is now, where it is
   *     another; {@link Code#UNSUPPORTED} where the target's picture could not be kept: see {@link
   *     Screenshots#requireAPictureThatCanBeKept}.
   */
  private Map<String, Object> requireSeen(UiNode node, Seen seen, boolean atRelease)
      throws ToolException {
    Component component = node.component;
    Rectangle region = seen.region();

    if (!new Rectangle(component.getSize()).contains(region)) {
      throw new ToolException(
          Code.INVALID_ARGUMENT,
          "seen.region reaches outside "
              + node
              + ", which is "
              + component.getWidth()
              + " by "
              + component.getHeight()
              + ". With to.size a component of another size is caught before"
              + " its picture is asked for");
    }

    Screenshots.requireAPictureThatCanBeKept(Snapshot.capture(refs, roots), node, region);

    if (atRelease) {
      letItPaint(node, region);
    }

    // With the button held a component may show where the drop would go. A caller that kept that
    // picture too gives it, and the last look is held to it; one that kept one picture is held to
    // that one.
    String expectedHash = atRelease && seen.atRelease() != null ? seen.atRelease() : seen.hash();

    BufferedImage now = Screenshots.patch(component, region);
    String hash = PictureHash.of(now);

    Map<String, Object> shown = new LinkedHashMap<>();
    shown.put(Fields.REGION, List.of(region.x, region.y, region.width, region.height));
    shown.put(Fields.HASH, hash);

    if (!hash.equals(expectedHash)) {
      // The picture as it is goes with the refusal, as the count goes with the refusal of a count:
      // whoever reports the difference shows both.
      shown.put(Fields.PNG, Base64.getEncoder().encodeToString(Png.encode(now)));

      Map<String, Object> expected = new LinkedHashMap<>();
      expected.put(Fields.REGION, shown.get(Fields.REGION));
      expected.put(Fields.HASH, expectedHash);

      throw new ToolException(
              Code.AMBIGUOUS,
              node
                  + " shows something else in that region than its caller saw, so the point may no"
                  + " longer be the place it was; nothing was done")
          .with(Fields.SEEN, shown)
          .with(Fields.EXPECTED, expected)
          .with(Fields.PART, "to");
    }

    return shown;
  }

  /**
   * Has whatever of a region is waiting to be painted painted now, so that the last look is at what
   * the region shows and not at what it was about to show. A region that is waiting again each time
   * it has painted is one that never holds still, and no look at it means anything.
   *
   * @throws ToolException {@link Code#AMBIGUOUS}, saying that it kept repainting.
   */
  private static void letItPaint(UiNode node, Rectangle region) throws ToolException {
    for (int paint = 0;
        paint < PAINTS_BEFORE_THE_LAST_LOOK && waitsToBePainted(node.component, region);
        paint++) {
      RepaintManager.currentManager(node.component).paintDirtyRegions();
    }

    if (waitsToBePainted(node.component, region)) {
      throw new ToolException(
              Code.AMBIGUOUS,
              node
                  + " kept repainting that region, so there is no moment at which it shows what"
                  + " its caller saw; nothing was dropped")
          .with(Fields.WHY, "kept_repainting")
          .with(
              Fields.SEEN,
              Map.of(Fields.REGION, List.of(region.x, region.y, region.width, region.height)))
          .with(Fields.PART, "to");
    }
  }

  /**
   * Whether a region of a component has a repaint pending: of the component, of what it is painted
   * through, or of something in it that lies in the region.
   */
  private static boolean waitsToBePainted(Component target, Rectangle region) {
    RepaintManager repaints = RepaintManager.currentManager(target);

    for (Component c = target; c != null; c = c.getParent()) {
      if (isDirtyIn(repaints, c, target, region)) {
        return true;
      }
    }

    Deque<Component> inside = new ArrayDeque<>();
    inside.push(target);

    while (!inside.isEmpty()) {
      Component c = inside.pop();

      if (c != target && isDirtyIn(repaints, c, target, region)) {
        return true;
      }

      if (c instanceof Container container) {
        for (Component child : container.getComponents()) {
          if (child.isVisible()
              && SwingUtilities.convertRectangle(container, child.getBounds(), target)
                  .intersects(region)) {
            inside.push(child);
          }
        }
      }
    }

    return false;
  }

  private static boolean isDirtyIn(
      RepaintManager repaints, Component c, Component target, Rectangle region) {
    if (!(c instanceof JComponent swing)) {
      return false;
    }

    Rectangle dirty = repaints.getDirtyRegion(swing);

    return !dirty.isEmpty() && SwingUtilities.convertRectangle(c, dirty, target).intersects(region);
  }

  /**
   * The deepest showing component of a node's own window at a point of the node, where that is
   * neither the node's component nor something inside it; null where the component itself, or
   * something of it, is what is there.
   */
  private static @Nullable Component aboveInItsWindow(UiNode node, Point point) {
    Component component = node.component;

    if (node.top == component || !(node.top instanceof java.awt.Container top)) {
      return null;
    }

    Point inTop = SwingUtilities.convertPoint(component, point, top);
    Component deepest = SwingUtilities.getDeepestComponentAt(top, inTop.x, inTop.y);

    return deepest == null
            || deepest == component
            || SwingUtilities.isDescendingFrom(deepest, component)
        ? null
        : deepest;
  }
}
