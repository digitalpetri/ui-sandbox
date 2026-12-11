package com.digitalpetri.swingagent.ui;

import com.digitalpetri.swingagent.protocol.Fields;
import com.digitalpetri.swingagent.ui.PerformContext.Aim;
import com.digitalpetri.swingagent.ui.PerformContext.Sight;
import com.digitalpetri.swingagent.ui.PerformRequest.Button;
import com.digitalpetri.swingagent.ui.PerformRequest.Direction;
import com.digitalpetri.swingagent.ui.ToolException.Code;
import java.awt.Component;
import java.awt.Container;
import java.awt.Desktop;
import java.awt.Dialog;
import java.awt.Dimension;
import java.awt.Frame;
import java.awt.KeyboardFocusManager;
import java.awt.Point;
import java.awt.Rectangle;
import java.awt.Toolkit;
import java.awt.Window;
import java.awt.event.ActionListener;
import java.awt.event.MouseEvent;
import java.awt.event.MouseListener;
import java.awt.event.WindowEvent;
import java.text.ParseException;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import javax.swing.AbstractButton;
import javax.swing.DefaultButtonModel;
import javax.swing.JComponent;
import javax.swing.JFormattedTextField;
import javax.swing.JInternalFrame;
import javax.swing.JMenu;
import javax.swing.JMenuItem;
import javax.swing.JPopupMenu;
import javax.swing.JScrollBar;
import javax.swing.JScrollPane;
import javax.swing.JTable;
import javax.swing.JToggleButton;
import javax.swing.JToolTip;
import javax.swing.MenuElement;
import javax.swing.MenuSelectionManager;
import javax.swing.SwingUtilities;
import javax.swing.event.ChangeListener;
import javax.swing.plaf.basic.BasicButtonListener;
import javax.swing.text.JTextComponent;
import org.jspecify.annotations.Nullable;

/**
 * Carries out the {@code perform} tool.
 *
 * <p>There are three ways to act, and each result names the one used:
 *
 * <ul>
 *   <li>{@code component}: a call on the component or its model, such as {@code doClick} or {@code
 *       setSelectionPath}. Used wherever it does what a user's input would do.
 *   <li>{@code robot}: real input through {@link RealInput}. The fallback when no faithful call
 *       exists.
 *   <li>{@code events}: AWT events synthesized by {@link EventInput}. Never chosen automatically.
 * </ul>
 *
 * <p><b>An item is found and acted on together.</b> The target and the row, path or item within it
 * are resolved, checked and, for {@code component} and {@code events}, acted on in one turn of the
 * event thread, so nothing can move in between. Real input can only be sent afterwards, from
 * another thread. So immediately before sending it the agent looks again, and sends nothing if what
 * it aimed at is no longer where it was.
 *
 * <p><b>{@code timeout_ms} bounds the whole call.</b> Every wait draws on one {@link Deadline}.
 * Per-call planning and post-gesture state lives in a fresh {@link PerformContext} created for each
 * {@link #perform} invocation.
 */
final class Performer {

  /** What to do. The wire form is the lower-case name. */
  enum Action {
    CLICK,
    DOUBLE_CLICK,
    TYPE,
    PRESS_KEY,
    SELECT,
    HOVER,
    SCROLL,
    DRAG,
    CLOSE
  }

  /** How to act. The wire form is the lower-case name. */
  enum Method {
    AUTO,
    COMPONENT,
    EVENTS,
    ROBOT
  }

  /**
   * A resolved and checked action.
   *
   * @param result what the tool reports: the action, its target, and the method used.
   * @param onEdt the part that runs on the event dispatch thread, in the turn that resolved it;
   *     null if there is none.
   * @param realInput the real input to send afterwards; null unless the method is robot.
   * @param top the top-level component that real input is meant for; null if any window of this JVM
   *     will do.
   * @param aim what real input is aimed at.
   */
  record Plan(
      Map<String, Object> result,
      Edt.@Nullable Task<@Nullable Void> onEdt,
      @Nullable RealStep realInput,
      @Nullable Component top,
      Aim aim,
      @Nullable Afterwards afterwards) {

    Plan(
        Map<String, Object> result,
        Edt.@Nullable Task<@Nullable Void> onEdt,
        @Nullable RealStep realInput,
        @Nullable Component top,
        Aim aim) {
      this(result, onEdt, realInput, top, aim, null);
    }

    /** The same plan, with something to add to its result once it has been carried out. */
    Plan then(Afterwards step) {
      return new Plan(result, onEdt, realInput, top, aim, step);
    }

    /** A plan carried out entirely on the event dispatch thread. */
    static Plan onEdt(Map<String, Object> result, Edt.Task<@Nullable Void> action) {
      return new Plan(result, action, null, null, new Aim(null, null, null));
    }
  }

  /**
   * What an action's result says of what the action did, which can be read only once it has been
   * carried out: the tooltip a hover brought up, where a scroll left the view, whether a drop was
   * taken. Run off the event thread, since some of it has to wait for the event thread to do its
   * part.
   */
  @FunctionalInterface
  interface Afterwards {
    void addTo(Map<String, Object> result, Deadline deadline) throws ToolException;
  }

  @FunctionalInterface
  interface RealStep {
    void run(RealInput input, Deadline deadline) throws ToolException;
  }

  /** A pause between two looks for what may still appear, in a call whose time is given. */
  @FunctionalInterface
  interface Pause {
    void sleep(long millis, Deadline deadline) throws ToolException;
  }

  @FunctionalInterface
  interface Finding<T> {
    T find() throws ToolException;
  }

  private static final long RETRY_INTERVAL_MS = 100;

  /**
   * How long a hover waits for a tooltip to come up. Swing brings one up after three quarters of a
   * second.
   */
  private static final long TOOLTIP_WAIT_MS = 1500;

  /**
   * How long a real turn of the wheel is given to reach the application before the view is read.
   */
  private static final long REAL_SCROLL_SETTLE_MS = 150;

  /**
   * How long the window system gets to raise and focus a window before the agent gives up on real
   * input.
   */
  private static final long ACTIVATION_TIMEOUT_MS = 1500;

  /** How long the event thread gets to say which modal dialogs an action is stuck in. */
  private static final long BLOCKERS_TIMEOUT_MS = 2000;

  /** What a caller refused real input can ask for instead. */
  private static final String EVENTS_INSTEAD =
      "With method events the same input is sent as AWT events, to this application and no other.";

  /**
   * Where a look after the first is: looking, acting on what it found, or withheld from acting
   * because the call's time ran out while it looked.
   */
  private static final int LOOKING = 0;

  private static final int ACTING = 1;
  private static final int WITHHELD = 2;

  /**
   * The pause between two looks for a tree node. A test has it take another time than it was asked
   * to, as a busy machine does.
   */
  private volatile Pause betweenLooks = (millis, deadline) -> sleep(millis);

  private final Refs refs;
  private final Roots roots;
  private final RealInput input;
  private final ClickRecovery clickRecovery;
  private final DragPerformer dragPerformer;

  Performer(Refs refs, Roots roots, RealInput input) {
    this.refs = refs;
    this.roots = roots;
    this.input = input;
    this.clickRecovery = new ClickRecovery(this, roots);
    this.dragPerformer = new DragPerformer(this, refs, roots, input);
  }

  /** Has the pause between two looks for a tree node take another time, for a test. */
  void pauseBetweenLooks(Pause pause) {
    betweenLooks = pause;
  }

  /** Checks the arguments of a call without carrying it out. Needs no event thread. */
  void check(Arguments arguments) throws ToolException {
    PerformRequest.from(arguments);
  }

  Map<String, Object> perform(Arguments arguments, Deadline deadline) throws ToolException {
    PerformRequest request = PerformRequest.from(arguments);
    PerformContext ctx = new PerformContext();

    // A call that may send its drag twice is given time for two, and holds everything up to the
    // end of the first gesture to half of it: the wait for its turn, for a node that is still
    // loading, the plan, the gesture. So an application that hangs, or a node that never comes,
    // is told at half the call's time, which is when a call that sends once would tell it.
    Deadline first = request.mayBeSentTwice() ? deadline.firstHalf() : deadline;

    // When the call brought its target into view and sent its first input, for the answer to say.
    Moments moments = new Moments(deadline);

    AtomicReference<@Nullable Plan> planned = new AtomicReference<>();
    Edt.Outcome<Plan> outcome = takeTurn(request, ctx, planned, moments, first);

    Plan plan = outcome.returned() ? outcome.value() : planned.get();

    if (plan == null) {
      throw new ToolException(
          Code.INTERNAL, "the event thread took up other work while the action was planned");
    }

    if (!outcome.returned()) {
      // The action is still running inside a nested event loop: it opened a modal dialog.
      plan.result().put(Fields.BLOCKED_BY, modalDialogs());

      readWhatCameAndWent(plan.result(), ctx, deadline);
      moments.addTo(plan.result());

      return plan.result();
    }

    if (plan.realInput() != null) {
      try {
        sendRealInput(request, plan, ctx, moments, first, deadline);
      } catch (ToolException e) {
        // The turn before this one ran: it may have raised a window or scrolled an item into view.
        // A drag whose release was not taken in time says that of itself, and so does a click that
        // says how many of its presses were sent or arrived: each is left as it is. And where it
        // was a drag's second gesture that ran out of time, the answer still says so.
        boolean saysWhatBegan =
            e.code() != Code.EDT_TIMEOUT
                || e.detail("released") != null
                || e.detail(Fields.EXPECTED) != null;

        // The time it says is the time that ran out: the first gesture's, or the call's.
        Deadline ranOut = e.detail(Fields.ATTEMPTS) == null ? first : deadline;

        throw aimedAs(
            plan,
            saysWhatBegan
                ? e
                : startedBefore(ranOut).with(Fields.ATTEMPTS, e.detail(Fields.ATTEMPTS)));
      }
    }

    if (plan.realInput() != null) {
      // Real input reaches the application as events, a little after it is sent.
      readWhatCameAndWent(plan.result(), ctx, deadline);
    }

    if (plan.afterwards() != null) {
      try {
        plan.afterwards().addTo(plan.result(), deadline);
      } catch (ToolException e) {
        // The action has happened. What is missing is what it would have said of itself.
        throw e.code() == Code.EDT_TIMEOUT ? startedBefore(deadline) : e;
      }
    }

    moments.addTo(plan.result());

    return plan.result();
  }

  /**
   * Reads on the event thread what has come and gone since the action was planned. Never fails the
   * call.
   */
  private void readWhatCameAndWent(
      Map<String, Object> result, PerformContext ctx, Deadline deadline) {
    Set<Component> before = ctx.shownBefore.get();

    if (before == null) {
      return;
    }

    try {
      Edt.call(
          () -> {
            addWhatCameAndWent(result, before);
            return null;
          },
          Deadline.in(Math.max(1, Math.min(BLOCKERS_TIMEOUT_MS, deadline.remainingMs()))));
    } catch (ToolException e) {
      // The action has happened. What it brought is then for a caller to look for.
      result.put("pending", true);
    }
  }

  /**
   * Every window that shows, and the popup menu that is up if one is: what an action can bring and
   * take away.
   */
  Set<Component> onScreen() {
    Set<Component> showing = new LinkedHashSet<>(roots.showing());

    for (MenuElement element : MenuSelectionManager.defaultManager().getSelectedPath()) {
      if (element instanceof JPopupMenu popup && popup.isShowing()) {
        showing.add(popup);
      }
    }

    return showing;
  }

  /**
   * Says in a result which windows and popups have come and which have gone since the action was
   * planned: {@code opened} and {@code closed}, each a list, empty where nothing did.
   *
   * <p>Read in the turn that acted, this is what the action did by itself, and it charges the
   * action with nothing that came before. It can't see what the action only asked for: a window
   * that an application shows a moment later, from work it queued or from a timer. So the result
   * also says {@code pending}: whether the event thread still had work waiting when this was read.
   * Where it had, "nothing opened" means nothing yet.
   */
  private void addWhatCameAndWent(Map<String, Object> result, Set<Component> before) {
    Set<Component> now = onScreen();

    List<Map<String, Object>> opened = new ArrayList<>();
    List<Map<String, Object>> closed = new ArrayList<>();

    for (Component component : now) {
      if (!before.contains(component)) {
        opened.add(brief(component));
      }
    }

    for (Component component : before) {
      if (!now.contains(component)) {
        closed.add(brief(component));
      }
    }

    result.put("opened", opened);
    result.put("closed", closed);
    result.put("pending", Toolkit.getDefaultToolkit().getSystemEventQueue().peekEvent() != null);
  }

  /**
   * A window or a popup in a few words: enough to know it by, whether or not it is still there to
   * describe.
   */
  private Map<String, Object> brief(Component component) {
    Map<String, Object> json = new LinkedHashMap<>();

    json.put(Fields.REF, refs.of(component));
    json.put(Fields.ROLE, Roles.of(component));

    if (component.getName() != null) {
      json.put(Fields.NAME, component.getName());
    }

    String title =
        component instanceof Frame frame
            ? frame.getTitle()
            : component instanceof Dialog dialog
                ? dialog.getTitle()
                : component instanceof JInternalFrame inner ? inner.getTitle() : null;

    if (title != null && !title.isEmpty()) {
      json.put(Fields.TEXT, Texts.cut(title));
    }

    return json;
  }

  /**
   * The failure of a call that ran out of time on a turn that never started, after an earlier turn
   * of the same call did run. Something of the call has happened, so it does not say that nothing
   * did.
   */
  private static ToolException startedBefore(Deadline deadline) {
    return new ToolException(
            Code.EDT_TIMEOUT,
            "the event dispatch thread did not respond within "
                + deadline.budgetMs()
                + " ms. An"
                + " earlier attempt of this call had run, and may have changed the UI on the way:"
                + " a node expanded, a row scrolled into view. Look before trying again.")
        .with("started", true);
  }

  /**
   * One turn of the event thread: finds the target and the item, checks them, and carries out
   * whatever part of the action runs there. A failure that may resolve itself, such as a tree node
   * still loading, is waited out for as long as the deadline allows.
   */
  private Edt.Outcome<Plan> takeTurn(
      PerformRequest request,
      PerformContext ctx,
      AtomicReference<@Nullable Plan> planned,
      Moments moments,
      Deadline deadline)
      throws ToolException {

    long began = System.nanoTime();

    // What the last attempt that ran found: a failure that may yet clear, such as a tree node still
    // loading. An attempt that ran and failed may have changed the UI all the same: looking for a
    // tree node expands the nodes on the way to it, and the failure says which.
    ToolException lastLook = null;

    while (true) {
      planned.set(null);

      // A look after the first may still be looking when the time runs out. Whether it then acts or
      // is withheld is settled here in one step, between the event thread and this one: see below.
      AtomicInteger turn = new AtomicInteger(LOOKING);
      boolean later = lastLook != null;

      try {
        return Edt.act(
            () -> {
              Plan plan = planOnEdt(request, ctx);

              // Where the call's time is up, or its caller has answered with what the last look
              // knew, this one found what it looked for too late, and does nothing with it.
              if (later && (deadline.hasPassed() || !turn.compareAndSet(LOOKING, ACTING))) {
                throw new ToolException(Code.EDT_TIMEOUT, "withheld: the call's time ran out");
              }

              // A look before this one opened a node on the way to the target.
              noteInView(plan, ctx, moments, later);

              try {
                carryOut(plan, ctx, planned, moments);
              } catch (ToolException e) {
                throw aimedAs(plan, e);
              }

              return plan;
            },
            deadline);
      } catch (ToolException e) {
        if (e.code() == Code.EDT_TIMEOUT) {
          // A look after the first that had not begun when the time ran out was cancelled, which
          // the event thread and this one settle between them for certain: it did nothing and never
          // will. One that had begun and not yet come to act is withheld from acting, settled the
          // same way: what it finds it never acts on. Either way the call answers what its last
          // look knew. One that was already acting may yet take effect, and says that it had
          // started.
          if (lastLook != null
              && (Boolean.FALSE.equals(e.detail("started"))
                  || turn.compareAndSet(LOOKING, WITHHELD))) {
            throw lastLook.with(Fields.WAITED_MS, waitedMs(began));
          }

          throw e;
        }

        if (e.isNothingShowing() || !e.isRetryable()) {
          throw e;
        }

        if (deadline.remainingMs() <= RETRY_INTERVAL_MS) {
          throw e.with(Fields.WAITED_MS, waitedMs(began));
        }

        lastLook = e;

        betweenLooks.sleep(RETRY_INTERVAL_MS, deadline);

        // A pause on a busy machine can take longer than it was asked to. With no time left no look
        // is begun: one that the event thread took up while this thread was not run could act.
        if (deadline.hasPassed()) {
          throw e.with(Fields.WAITED_MS, waitedMs(began));
        }
      }
    }
  }

  private static long waitedMs(long beganNanos) {
    return (System.nanoTime() - beganNanos) / 1_000_000;
  }

  /**
   * Sends real input, once the window it is meant for is active and the target is still where it
   * was.
   *
   * <p>Real input goes to a point on the screen or to whatever has focus, not to a component.
   * Between the turn that aimed it and now, a row may have been added or the target may have gone.
   * So this looks again and compares, and sends nothing rather than act on something else.
   *
   * <p>The input says when its first press goes, for the answer: see {@link Moments}.
   */
  private void sendRealInput(
      PerformRequest request,
      Plan plan,
      PerformContext ctx,
      Moments moments,
      Deadline first,
      Deadline deadline)
      throws ToolException {

    ctx.whatTheDragCameTo.set(null);

    boolean raised = awaitActive(plan.top(), first);

    Plan again = Edt.call(() -> lookAgain(request, plan, raised, moments, ctx), first);

    if (!again.aim().equals(plan.aim()) || again.realInput() == null) {
      throw new ToolException(
              Code.NOT_FOUND,
              "the target moved before real input could be sent, so none was sent. Look again and"
                  + " retry.")
          .with(Fields.SENT, false);
    }

    input.tellTheFirstInput(moments::acted);

    try {
      if (again.realInput() instanceof DragPerformer.DragStep drag) {
        dragPerformer.sendADrag(request, plan, drag, ctx, first, deadline);
      } else {
        again.realInput().run(input, first);
      }
    } finally {
      input.tellTheFirstInput(null);
    }
  }

  /**
   * The look immediately before real input is sent: the action planned again, to be compared with
   * the plan that was carried out.
   */
  private Plan lookAgain(
      PerformRequest request, Plan plan, boolean raised, Moments moments, PerformContext ctx)
      throws ToolException {

    Plan again = planOnEdt(request, ctx);
    boolean brought = raised || moments.wasBroughtIntoView();

    if (brought && ctx.foundAt != null && again.aim().equals(plan.aim())) {
      Toolkit.getDefaultToolkit().sync();
      moments.inViewNow();
    }

    return again;
  }

  /**
   * Holds real input back until the window it is meant for is the active one.
   *
   * @return whether the window was not the active one at first, and was waited for.
   */
  private boolean awaitActive(@Nullable Component top, Deadline deadline) throws ToolException {
    Deadline patience = Deadline.in(deadline.atMost(ACTIVATION_TIMEOUT_MS));
    boolean waited = false;

    while (!Edt.call(() -> roots.isActive(top), deadline)) {
      waited = true;

      if (patience.remainingMs() <= RETRY_INTERVAL_MS) {
        throw new ToolException(
                Code.INPUT_NOT_DELIVERED,
                "the target's window is not the active window and could not be raised, so no"
                    + " java.awt.Robot input was sent. Method events does not need the"
                    + " window to be active.")
            .with(Fields.SENT, false);
      }

      sleep(RETRY_INTERVAL_MS);
    }

    return waited;
  }

  /** Notes that the turn that planned the action brought its target into view. */
  private void noteInView(Plan plan, PerformContext ctx, Moments moments, boolean lookedBefore) {
    Sight found = ctx.foundAt;
    Sight farEnd = ctx.farEndAt;

    if (found == null) {
      return;
    }

    // Before the window is brought to the front, which the turn does next.
    boolean toBeRaised = plan.realInput() != null && !roots.isActiveAsPlanned(plan.top());
    boolean moved = found.changed() || farEnd != null && farEnd.changed();

    if (!(lookedBefore || moved || toBeRaised)) {
      return;
    }

    if (plan.realInput() != null) {
      moments.broughtIntoView();
    } else {
      moments.inViewNow();
    }
  }

  /**
   * Carries out the part of a plan that runs on the event thread, in the turn that planned it. An
   * action with no real input is carried out here, and the moment it is says when it acted.
   */
  private void carryOut(
      Plan plan, PerformContext ctx, AtomicReference<@Nullable Plan> planned, Moments moments)
      throws ToolException {
    if (plan.realInput() != null) {
      // Before the window is raised for it, and before anything else is done.
      input.requireOwnDisplay(EVENTS_INSTEAD);
    }

    planned.set(plan);

    // What is on screen before the action, to tell afterwards what it brought.
    Set<Component> before = onScreen();

    ctx.shownBefore.set(before);

    if (plan.onEdt() != null) {
      if (plan.realInput() == null) {
        moments.actedNow();
      }

      plan.onEdt().run();

      // In the same turn: what the action itself brought up and took away, and nothing that came by
      // itself before or comes after.
      addWhatCameAndWent(plan.result(), before);
    }
  }

  Plan planOnEdt(PerformRequest request, PerformContext ctx) throws ToolException {
    ctx.resetPlanState();

    try {
      return switch (request.action()) {
        case CLICK -> planClick(request, 1, ctx);
        case DOUBLE_CLICK -> planClick(request, 2, ctx);
        case TYPE -> planType(request, ctx);
        case PRESS_KEY -> planKey(request, ctx);
        case SELECT -> planSelect(request, ctx);
        case HOVER -> planHover(request, ctx);
        case SCROLL -> planScroll(request, ctx);
        case DRAG -> dragPerformer.planDrag(request, ctx);
        case CLOSE -> planClose(request, ctx);
      };
    } catch (ToolException e) {
      // Whatever failed after the target was found says what it was aimed at, as a result would:
      // the target, and what shows of it now. A caller can then show where an action that did not
      // happen was meant.
      throw ctx.aimedAt != null && e.detail(Fields.TARGET) == null
          ? e.with(Fields.TARGET, describe(ctx.aimedAt))
          : e;
    }
  }

  /** Gives a failure that came after an action was planned the target the plan had. */
  private static ToolException aimedAs(Plan plan, ToolException e) {
    Object target = plan.result().get(Fields.TARGET);

    return target != null && e.detail(Fields.TARGET) == null ? e.with(Fields.TARGET, target) : e;
  }

  /**
   * Plans a click. What can be refused from the action and the target alone is refused before the
   * item is looked for: looking for an item expands the tree nodes on the way to it, and aiming at
   * it scrolls it into view, and a call that is refused for its form should have changed nothing.
   */
  private Plan planClick(PerformRequest request, int clicks, PerformContext ctx)
      throws ToolException {
    UiNode node = target(request, ctx);

    boolean addressesItem = !request.item().isEmpty();

    if (addressesItem && request.at() != null) {
      throw new ToolException(Code.INVALID_ARGUMENT, "give an item or a point, not both");
    }

    List<String> path = request.item().path();

    if (path != null && Menus.isContainer(node.component)) {
      return planMenuClick(request, node, path, clicks, ctx);
    }

    boolean isPlainClick =
        clicks == 1 && request.button() == Button.LEFT && !addressesItem && request.at() == null;

    if (isPlainClick
        && node.component instanceof AbstractButton button
        && request.allows(Method.COMPONENT)) {
      // A press through the button fires an action, and no mouse event. So it is taken where
      // something listens for an action, and a button that does its work in a mouse listener hears
      // nothing of it.
      boolean heard = hearsAPress(button);

      // Left to choose, the agent sends such a button a real click, which its mouse listener does
      // hear: where it may, and nowhere else. On a display that may be a person's the press is made
      // through the button as it always was, and the answer says that nothing took it. So it is for
      // a button that nothing listens to at all: a real click would do no more there than the press
      // does.
      boolean asInput =
          !heard
              && listensForTheMouseItself(button)
              && request.method() == Method.AUTO
              && input.canBeSent();

      if (!asInput) {
        Map<String, Object> pressed =
            result(request, node, null, Method.COMPONENT, pressVia(button), ctx);

        pressed.put(Fields.TAKEN, heard);

        if (heard) {
          pressed.put("took", node.describe());
        }

        return Plan.onEdt(pressed, () -> press(button));
      }
    }

    if (request.method() == Method.COMPONENT) {
      throw new ToolException(
              Code.UNSUPPORTED,
              "only a plain click on a button has a component-level equivalent;"
                  + " use select to choose an item, or method robot or events for a real click")
          .with(Fields.ABOUT, Fields.METHOD);
    }

    if (request.method() != Method.EVENTS) {
      // What is left is real input, which a display that may be a person's is not sent.
      input.requireOwnDisplay(EVENTS_INSTEAD);
    }

    Items.Target item = addressesItem ? enabledItem(node, request.item()) : null;

    Component component = node.component;
    Point point = request.at() != null ? aimAt(node, request.at()) : aim(node, item);
    int button = request.button().number;

    if (request.method() == Method.EVENTS) {
      return Plan.onEdt(
          taken(
              result(
                  request,
                  node,
                  item,
                  Method.EVENTS,
                  "MouseEvent dispatched to the component",
                  ctx),
              node,
              point,
              false),
          () -> {
            EventInput.click(component, point, button, clicks);
            return null;
          });
    }

    Point screen = new Point(point);
    SwingUtilities.convertPointToScreen(screen, component);

    Aim aim = new Aim(node.ref, item != null ? item.description() : null, screen);

    return new Plan(
            taken(
                result(
                    request,
                    node,
                    item,
                    Method.ROBOT,
                    "Robot.mousePress() and mouseRelease()",
                    ctx),
                node,
                point,
                true),
            () -> bringToFront(node.window()),
            (realInput, deadline) ->
                clickRecovery.clickAndLook(realInput, request, aim, button, clicks, ctx, deadline),
            node.top,
            aim)
        .then((json, deadline) -> {
          // From the plan that was carried out: the answer is this plan's, made before the window
          // was raised.
          Map<String, Object> apart = ctx.clickedApart.getAndSet(null);

          if (apart != null) {
            json.put("apart", apart);
          }

          Map<String, Object> releasedFirst = ctx.clickedReleasedFirst.getAndSet(null);

          if (releasedFirst != null) {
            json.put(Fields.RELEASED_FIRST, releasedFirst);
          }
        });
  }

  private Plan planType(PerformRequest request, PerformContext ctx) throws ToolException {
    String text = request.text();

    if (text == null) {
      throw new ToolException(Code.INVALID_ARGUMENT, "type needs text");
    }

    UiNode node = target(request, ctx);
    Component component = node.component;
    boolean append = request.append();

    if (component instanceof JTextComponent field && request.allows(Method.COMPONENT)) {
      if (!field.isEditable()) {
        throw new ToolException(Code.UNSUPPORTED, node + " is not editable");
      }

      String via = append ? "JTextComponent.replaceSelection()" : "JTextComponent.setText()";

      return Plan.onEdt(
          result(request, node, null, Method.COMPONENT, via, ctx),
          () -> setText(field, text, append));
    }

    if (request.method() == Method.COMPONENT) {
      throw new ToolException(
              Code.UNSUPPORTED,
              "only text components take text through their model; use method robot or events")
          .with(Fields.ABOUT, Fields.METHOD);
    }

    if (request.method() == Method.EVENTS) {
      return Plan.onEdt(
          result(
              request,
              node,
              null,
              Method.EVENTS,
              "KeyEvent.KEY_TYPED dispatched to the component",
              ctx),
          () -> {
            focusForTyping(component, append);
            EventInput.type(component, text);
            return null;
          });
    }

    // Real input types key by key, with a pause after each. A text that could not be typed in the
    // time the call has is refused here, before the window is raised or a key is sent.
    long typingMs = input.typingMs(text);

    if (typingMs > request.timeoutMs()) {
      throw new ToolException(
              Code.INVALID_ARGUMENT,
              "typing "
                  + text.length()
                  + " characters with real input takes at least "
                  + typingMs
                  + " ms, and timeout_ms is "
                  + request.timeoutMs()
                  + ". Raise timeout_ms, or"
                  + " type through method component or events.")
          .with("neededMs", typingMs);
    }

    return new Plan(
        result(request, node, null, Method.ROBOT, "Robot.keyPress() and keyRelease()", ctx),
        () -> {
          bringToFront(node.window());
          focusForTyping(component, append);
          return null;
        },
        (realInput, deadline) -> realInput.type(text, deadline),
        node.top,
        new Aim(node.ref, null, null));
  }

  private Plan planKey(PerformRequest request, PerformContext ctx) throws ToolException {
    if (request.key() == null) {
      throw new ToolException(Code.INVALID_ARGUMENT, "press_key needs key");
    }

    if (request.method() == Method.COMPONENT) {
      throw new ToolException(
              Code.UNSUPPORTED,
              "a key press has no component-level equivalent; use method robot or events")
          .with(Fields.ABOUT, Fields.METHOD);
    }

    Keys.Stroke stroke = Keys.parse(request.key());

    // Without a target the key goes wherever keyboard focus is.
    UiNode node = request.hasTarget() ? target(request, ctx) : focusOwner();

    if (request.method() == Method.EVENTS) {
      if (node == null) {
        throw new ToolException(
            Code.NOT_FOUND, "nothing in this JVM has keyboard focus; give a ref or query");
      }

      String receiver = request.hasTarget() ? "the component" : "the focus owner";

      return Plan.onEdt(
          result(request, node, null, Method.EVENTS, "KeyEvent dispatched to " + receiver, ctx),
          () -> {
            EventInput.key(node.component, stroke);
            return null;
          });
    }

    Map<String, Object> result =
        result(request, node, null, Method.ROBOT, "Robot.keyPress() and keyRelease()", ctx);
    Aim aim = new Aim(node != null ? node.ref : null, null, null);

    if (node == null || !request.hasTarget()) {
      // The key goes to whatever has focus, which must at least be in this JVM.
      return new Plan(
          result, null, (realInput, deadline) -> realInput.key(stroke, deadline), null, aim);
    }

    return new Plan(
        result,
        () -> {
          bringToFront(node.window());
          node.component.requestFocusInWindow();
          return null;
        },
        (realInput, deadline) -> realInput.key(stroke, deadline),
        node.top,
        aim);
  }

  /**
   * Adds to a click's result which component takes it: the one under the point that listens for the
   * mouse. A click on something that nothing listens to is sent all the same, and does nothing; the
   * result says so, and a caller need not find out by looking for an effect that never comes.
   */
  private Map<String, Object> taken(
      Map<String, Object> result, UiNode node, Point point, boolean real) {
    Component taker = EventInput.takerAt(node.component, point, real);

    result.put(Fields.TAKEN, taker != null);

    if (taker != null) {
      UiNode took = taker == node.component ? node : Snapshot.capture(refs, roots).nodeOf(taker);

      if (took != null) {
        result.put("took", took.describe());
      }
    }

    return result;
  }

  /**
   * Plans a hover: the pointer comes over the target, or an item of it or a point in it, and stays.
   * Nothing a component can be called to do stands for that, so it is input or nothing: synthesized
   * events, asked for by name, or real input.
   */
  private Plan planHover(PerformRequest request, PerformContext ctx) throws ToolException {
    UiNode node = target(request, ctx);

    boolean addressesItem = !request.item().isEmpty();

    if (addressesItem && request.at() != null) {
      throw new ToolException(Code.INVALID_ARGUMENT, "give an item or a point, not both");
    }

    if (request.method() == Method.COMPONENT) {
      throw new ToolException(
              Code.UNSUPPORTED,
              "a hover has no component-level equivalent; use method robot or events")
          .with(Fields.ABOUT, Fields.METHOD);
    }

    if (request.method() != Method.EVENTS) {
      input.requireOwnDisplay(EVENTS_INSTEAD);
    }

    Items.Target item =
        addressesItem ? asPart(Fields.ITEM, () -> Items.locate(node, request.item())) : null;

    Component component = node.component;
    Point point = request.at() != null ? aimAt(node, request.at()) : aim(node, item);

    Afterwards tooltip = (result, deadline) -> addTooltip(result, component, point, deadline);

    if (request.method() == Method.EVENTS) {
      return Plan.onEdt(
              result(
                  request,
                  node,
                  item,
                  Method.EVENTS,
                  "MouseEvent.MOUSE_ENTERED and MOUSE_MOVED",
                  ctx),
              () -> {
                EventInput.hover(component, point);
                return null;
              })
          .then(tooltip);
    }

    Point screen = new Point(point);
    SwingUtilities.convertPointToScreen(screen, component);

    return new Plan(
            result(request, node, item, Method.ROBOT, "Robot.mouseMove()", ctx),
            () -> bringToFront(node.window()),
            (realInput, deadline) -> realInput.move(screen, deadline),
            node.top,
            new Aim(node.ref, item != null ? item.description() : null, screen))
        .then(tooltip);
  }

  /**
   * Waits for the tooltip of what is hovered, if it has one to show, and reports the text of the
   * tooltip that shows. Swing brings a tooltip up some time after the pointer has come to rest, so
   * this waits: for no longer than {@link #TOOLTIP_WAIT_MS}, and not at all over something that has
   * no tooltip.
   */
  private void addTooltip(
      Map<String, Object> result, Component component, Point point, Deadline deadline)
      throws ToolException {

    boolean hasOne = Edt.call(() -> declaresTooltip(component, point), deadline);

    if (!hasOne) {
      return;
    }

    long until = System.nanoTime() + Math.min(TOOLTIP_WAIT_MS, deadline.remainingMs()) * 1_000_000;

    while (true) {
      String showing = Edt.call(Performer::showingTooltip, deadline);

      if (showing != null) {
        result.put(Fields.TOOLTIP, Texts.cut(showing));

        return;
      }

      if (System.nanoTime() - until >= 0) {
        return;
      }

      sleep(50);
    }
  }

  /**
   * Whether a component has a tooltip to show for a point of it, which a component decides point by
   * point.
   */
  private static boolean declaresTooltip(Component component, Point point) {
    if (!(component instanceof JComponent hovered)) {
      return false;
    }

    Point screen = new Point(point);
    SwingUtilities.convertPointToScreen(screen, hovered);

    MouseEvent there =
        new MouseEvent(
            hovered,
            MouseEvent.MOUSE_MOVED,
            System.currentTimeMillis(),
            0,
            point.x,
            point.y,
            screen.x,
            screen.y,
            0,
            false,
            MouseEvent.NOBUTTON);

    return hovered.getToolTipText(there) != null;
  }

  /** The text of a tooltip that is on screen now, or null if none is. */
  private static @Nullable String showingTooltip() {
    Deque<Component> toVisit = new ArrayDeque<>(List.of(Window.getWindows()));

    while (!toVisit.isEmpty()) {
      Component component = toVisit.pop();

      if (!component.isShowing()) {
        continue;
      }

      if (component instanceof JToolTip tip) {
        return tip.getTipText();
      }

      if (component instanceof Container container) {
        toVisit.addAll(List.of(container.getComponents()));
      }

      if (component instanceof Window window) {
        toVisit.addAll(List.of(window.getOwnedWindows()));
      }
    }

    return null;
  }

  /**
   * Plans a scroll: the wheel turned over the target, so many notches. Whatever scrolls is the
   * scroll pane the target is in, or is. Through the component it is the scroll bar that is moved,
   * by three of its units for each notch, which is what a wheel does unless a system says
   * otherwise.
   */
  private Plan planScroll(PerformRequest request, PerformContext ctx) throws ToolException {
    Direction direction = request.direction();

    if (direction == null) {
      throw new ToolException(Code.INVALID_ARGUMENT, "scroll needs direction");
    }

    UiNode node = target(request, ctx);
    Component component = node.component;

    JScrollPane pane =
        component instanceof JScrollPane itself
            ? itself
            : (JScrollPane) SwingUtilities.getAncestorOfClass(JScrollPane.class, component);

    boolean sideways = direction == Direction.LEFT || direction == Direction.RIGHT;

    JScrollBar bar =
        pane == null
            ? null
            : sideways ? pane.getHorizontalScrollBar() : pane.getVerticalScrollBar();

    if (pane == null || bar == null) {
      throw new ToolException(Code.UNSUPPORTED, node + " is in nothing that scrolls that way");
    }

    int towards = direction == Direction.DOWN || direction == Direction.RIGHT ? 1 : -1;
    int notches = towards * request.amount();

    Afterwards view =
        (result, deadline) -> result.put("view", Edt.call(() -> viewOf(pane), deadline));

    if (request.allows(Method.COMPONENT)) {
      return Plan.onEdt(
              result(request, node, null, Method.COMPONENT, "JScrollBar.setValue()", ctx),
              () -> {
                bar.setValue(
                    bar.getValue()
                        + notches * EventInput.WHEEL_UNITS * bar.getUnitIncrement(towards));
                return null;
              })
          .then(view);
    }

    // Over the middle of what shows of the scroll pane, which is where a wheel scrolls it from.
    Rectangle showing = pane.getVisibleRect();
    Point over = new Point(showing.x + showing.width / 2, showing.y + showing.height / 2);

    if (request.method() == Method.EVENTS) {
      return Plan.onEdt(
              result(
                  request,
                  node,
                  null,
                  Method.EVENTS,
                  "MouseWheelEvent dispatched to the scroll pane",
                  ctx),
              () -> {
                EventInput.wheel(pane, over, notches, sideways);
                return null;
              })
          .then(view);
    }

    input.requireOwnDisplay(EVENTS_INSTEAD);

    Point screen = new Point(over);
    SwingUtilities.convertPointToScreen(screen, pane);

    return new Plan(
            result(request, node, null, Method.ROBOT, "Robot.mouseWheel()", ctx),
            () -> bringToFront(node.window()),
            (realInput, deadline) -> realInput.wheel(screen, notches, sideways, deadline),
            node.top,
            new Aim(node.ref, null, screen))
        .then((result, deadline) -> {
          // The wheel's turn reaches the application as an event, which the event thread has yet to
          // take.
          sleep(REAL_SCROLL_SETTLE_MS);
          view.addTo(result, deadline);
        });
  }

  /** What of a scroll pane's content shows, and how large all of it is. */
  private static Map<String, Object> viewOf(JScrollPane pane) {
    Rectangle shows = pane.getViewport().getViewRect();
    Dimension all = pane.getViewport().getViewSize();

    Map<String, Object> view = new LinkedHashMap<>();
    view.put("shows", List.of(shows.x, shows.y, shows.width, shows.height));
    view.put(Fields.OF, List.of(all.width, all.height));

    return view;
  }

  /**
   * Plans the closing of a window: what its close button sends, so that the application's own
   * handling of a close runs, whatever that is. A dialog with no button of its own can be closed
   * this way, by an action that names the window and no point on a screen.
   */
  private Plan planClose(PerformRequest request, PerformContext ctx) throws ToolException {
    if (!request.allows(Method.COMPONENT)) {
      throw new ToolException(
              Code.UNSUPPORTED,
              "a window is closed through the window itself: use method auto or component. Its"
                  + " close button is the system's to draw, and no input is aimed at it.")
          .with(Fields.ABOUT, Fields.METHOD);
    }

    UiNode node = target(request, ctx);

    if (node.component instanceof JInternalFrame frame) {
      return Plan.onEdt(
          result(
              request, node, null, Method.COMPONENT, "JInternalFrame.doDefaultCloseAction()", ctx),
          () -> {
            frame.doDefaultCloseAction();
            return null;
          });
    }

    if (node.component instanceof Window window) {
      return Plan.onEdt(
          result(
              request,
              node,
              null,
              Method.COMPONENT,
              "WindowEvent.WINDOW_CLOSING dispatched to the window",
              ctx),
          () -> {
            window.dispatchEvent(new WindowEvent(window, WindowEvent.WINDOW_CLOSING));
            return null;
          });
    }

    throw new ToolException(
        Code.UNSUPPORTED,
        "close acts on a window: a frame, a dialog or an internal frame. This is " + node);
  }

  private Plan planSelect(PerformRequest request, PerformContext ctx) throws ToolException {
    if (request.item().isEmpty()) {
      throw new ToolException(Code.INVALID_ARGUMENT, "select needs path, row, item or index");
    }

    if (!request.allows(Method.COMPONENT)) {
      throw new ToolException(
              Code.UNSUPPORTED,
              "select acts through the component's model; for real input, click with the same item")
          .with(Fields.ABOUT, Fields.METHOD);
    }

    UiNode node = target(request, ctx);
    List<String> path = request.item().path();

    if (Menus.isContainer(node.component) && path != null) {
      return planMenuSelect(request, node, path, ctx);
    }

    if (!node.describedItems.isEmpty()) {
      // An item a plugin described has a place and no model: there is nothing to choose it through.
      throw new ToolException(
          Code.UNSUPPORTED,
          "the items of "
              + node
              + " are described by a plugin and have no model to select through;"
              + " click the item");
    }

    Items.Target item = enabledItem(node, request.item());

    if (item.selectVia().isEmpty()) {
      // A column of a table's header is clicked, and nothing chooses it.
      throw new ToolException(
          Code.UNSUPPORTED,
          "the items of " + node + " have no model to select through; click the item");
    }

    return Plan.onEdt(
        result(request, node, item, Method.COMPONENT, item.selectVia(), ctx),
        () -> {
          item.select().run();
          return null;
        });
  }

  /**
   * Plans a click on a menu item given by its path, on a menu bar, a menu or a popup menu. What a
   * user's click on a menu item does is fire it, and that is done as {@code select} does it:
   * through the item, with no menu opened on screen. A menu that is closed has no place on screen
   * to send any other kind of click to.
   */
  private Plan planMenuClick(
      PerformRequest request, UiNode node, List<String> path, int clicks, PerformContext ctx)
      throws ToolException {
    if (clicks != 1 || request.button() != Button.LEFT) {
      throw new ToolException(
          Code.UNSUPPORTED,
          "a menu item is fired by one click of the left button, and by no other");
    }

    if (!request.allows(Method.COMPONENT)) {
      throw new ToolException(
              Code.UNSUPPORTED,
              "a menu item given by its path is fired through the item itself, with no menu opened"
                  + " on screen: use method auto or component. For input that goes through the"
                  + " menus as a user's does, click each menu in turn.")
          .with(Fields.ABOUT, Fields.METHOD);
    }

    return planMenuSelect(request, node, path, ctx);
  }

  /** Fires a menu item found by its captions, without opening the menus on screen. */
  private Plan planMenuSelect(
      PerformRequest request, UiNode node, List<String> path, PerformContext ctx)
      throws ToolException {
    JMenuItem menuItem =
        asPart(Fields.ITEM, () -> Menus.resolve((MenuElement) node.component, path));

    if (!menuItem.isEnabled()) {
      throw new ToolException(Code.DISABLED, "menu item " + path + " is disabled");
    }

    Map<String, Object> result =
        result(request, node, null, Method.COMPONENT, pressVia(menuItem), ctx);
    result.put(Fields.ITEM, Map.of(Fields.PATH, path));

    return Plan.onEdt(result, () -> press(menuItem));
  }

  /** Resolves the target and refuses the ones a user couldn't act on. */
  UiNode target(PerformRequest request, PerformContext ctx) throws ToolException {
    ctx.found = null;

    try {
      UiNode node = target(request.ref(), request.query(), request.matches(), "target", ctx);

      // Where it is before anything is done to bring it into view.
      ctx.foundAt = Sight.of(node);
      ctx.targetMatches = ctx.counted;

      requireItems(node, request.itemCount(), "item");
      requireColumns(node, request.columnCount(), "item");

      return node;
    } finally {
      // Also where it was found and then refused: disabled, or behind a modal dialog.
      ctx.aimedAt = ctx.found;
    }
  }

  /**
   * Finds a target, and refuses the ones a user couldn't act on.
   *
   * @param matches how many components the caller says the query is to match, or null if it says
   *     nothing.
   * @param part which part of the call this target is, for a failure to say: the target, or where a
   *     drag is dropped.
   */
  UiNode target(
      @Nullable String ref,
      @Nullable Query query,
      @Nullable Integer matches,
      String part,
      PerformContext ctx)
      throws ToolException {

    Snapshot snapshot = Snapshot.capture(refs, roots);

    UiNode node = Locator.resolve(snapshot, refs, ref, query);

    // How many fit the query in the same look that chose this one. A ref is one component and is
    // not counted.
    ctx.counted = query != null ? Locator.count(snapshot, refs, query) : null;

    // A caller that counted before says how many. With another number now, nth may mean another
    // component than the one it meant then, so nothing is done to it, and it is not said to be what
    // the call aimed at.
    if (matches != null && !matches.equals(ctx.counted)) {
      throw new ToolException(
              Code.AMBIGUOUS,
              "the query matches "
                  + ctx.counted
                  + " showing components and was to match "
                  + matches
                  + ", so it may no longer mean the component it meant; nothing was done")
          .with(Fields.MATCH_COUNT, ctx.counted)
          .with(Fields.EXPECTED, matches)
          .with(Fields.PART, part)
          .with(
              Fields.CANDIDATES, query != null ? Locator.candidates(snapshot, refs, query) : null);
    }

    ctx.found = node;

    Dialog blocker = Modality.blockerOf(node.window());

    if (blocker != null) {
      throw new ToolException(
              Code.BLOCKED_BY_MODAL,
              node + " is in a window blocked by the modal dialog \"" + blocker.getTitle() + "\"")
          .with("dialog", refs.of(blocker));
    }

    if (!node.component.isEnabled()) {
      throw new ToolException(Code.DISABLED, node + " is disabled");
    }

    return node;
  }

  /** The node of a component, or of the nearest thing it is in that has one. */
  @Nullable UiNode nearestNode(Component component) {
    Snapshot snapshot = Snapshot.capture(refs, roots);

    for (Component c = component; c != null; c = c.getParent()) {
      UiNode node = snapshot.nodeOf(c);

      if (node != null) {
        return node;
      }
    }

    return null;
  }

  /**
   * Another showing window of this JVM that holds a point of the screen, and so may lie over it;
   * null if none does. AWT does not say which of two windows is in front, so a window that holds
   * the point counts as over it. A window that owns the target's own lies under it and is no cover.
   * A window of another application is not seen from here at all.
   */
  @Nullable Component windowOver(UiNode target, Point onScreen) {
    return windowOver(target.top, onScreen, Set.of());
  }

  /**
   * The same, for a component's top-level window or whatever stands at the top of it, leaving out
   * the windows given.
   */
  @Nullable Component windowOver(Component targetTop, Point onScreen, Set<Component> beneath) {
    for (Component top : roots.showing()) {
      if (beneath.contains(top)) {
        continue;
      }

      // A frame that is iconified still says it is showing, and shows nothing: it is over nothing.
      boolean iconified =
          top instanceof Frame frame && (frame.getExtendedState() & Frame.ICONIFIED) != 0;

      if (top != targetTop
          && !iconified
          && !owns(top, targetTop)
          && top.getBounds().contains(onScreen)) {
        return top;
      }
    }

    return null;
  }

  private static boolean owns(Component owner, @Nullable Component owned) {
    for (Window above = owned instanceof Window window ? window.getOwner() : null;
        above != null;
        above = above.getOwner()) {

      if (above == owner) {
        return true;
      }
    }

    return false;
  }

  /**
   * Holds an action to the number of columns its caller read: a position among columns means a
   * column only among as many. A table that has another number, and a target that is no table, are
   * answered as a count of rows that does not hold is.
   */
  static void requireColumns(UiNode node, @Nullable Integer expected, String part)
      throws ToolException {
    if (expected == null) {
      return;
    }

    if (!(node.component instanceof JTable table)) {
      throw new ToolException(
              Code.AMBIGUOUS,
              node
                  + " has no columns to count and was to have "
                  + expected
                  + ", so it may no longer be the table that was counted; nothing was done")
          .with(Fields.EXPECTED, expected)
          .with(Fields.PART, part);
    }

    int counted = table.getColumnCount();

    if (expected != counted) {
      throw new ToolException(
              Code.AMBIGUOUS,
              node
                  + " has "
                  + counted
                  + " columns and was to have "
                  + expected
                  + ", so a position among them may no longer mean the column it meant; nothing"
                  + " was done")
          .with(Fields.COLUMN_COUNT, counted)
          .with(Fields.EXPECTED, expected)
          .with(Fields.PART, part);
    }
  }

  /**
   * Holds an action to the number of rows or items its caller counted in the target. A position
   * means the same item only among as many: with a row added above, the third row is another. So
   * with another number nothing is done.
   */
  static void requireItems(UiNode node, @Nullable Integer expected, String part)
      throws ToolException {
    if (expected == null) {
      return;
    }

    Integer counted = Items.count(node);

    if (counted == null) {
      // Whoever counted, counted a table or a list, and this is neither: the call is as it should
      // be, and what it meant is no longer there. That is the count having changed, and not a fault
      // in the call.
      throw new ToolException(
              Code.AMBIGUOUS,
              node
                  + " has no rows or items to count and was to have "
                  + expected
                  + ", so it may no longer be the component that was counted; nothing was done")
          .with(Fields.EXPECTED, expected)
          .with(Fields.PART, part);
    }

    if (!expected.equals(counted)) {
      throw new ToolException(
              Code.AMBIGUOUS,
              node
                  + " has "
                  + counted
                  + " rows or items and was to have "
                  + expected
                  + ", so a position in it may no longer mean the item it meant; nothing was"
                  + " done")
          .with(Fields.ITEM_COUNT, counted)
          .with(Fields.EXPECTED, expected)
          .with(Fields.PART, part);
    }
  }

  /**
   * Says of something that was not found which part of the call it was: the target, the item in it,
   * or the far end of a drag. All three are {@code not_found}, and a caller that makes an action
   * again has to know which.
   */
  static <T> T asPart(String part, Finding<T> finding) throws ToolException {
    try {
      return finding.find();
    } catch (ToolException e) {
      throw e.code() == Code.NOT_FOUND || e.code() == Code.AMBIGUOUS
          ? e.with(Fields.PART, part)
          : e;
    }
  }

  static Items.Target enabledItem(UiNode node, ItemSelector selector) throws ToolException {
    Items.Target item = asPart(Fields.ITEM, () -> Items.locate(node, selector));

    if (!item.enabled()) {
      throw new ToolException(Code.DISABLED, "the item is disabled")
          .with(Fields.ITEM, item.description());
    }

    return item;
  }

  private @Nullable UiNode focusOwner() {
    Component owner = KeyboardFocusManager.getCurrentKeyboardFocusManager().getFocusOwner();

    return owner != null ? Snapshot.capture(refs, roots).nodeOf(owner) : null;
  }

  /**
   * Picks the point a mouse action should hit: the middle of the item, or of the component, as far
   * as it is visible. Scrolls it into view first.
   *
   * @return the point, in the component's coordinates.
   */
  static Point aim(UiNode node, Items.@Nullable Target item) throws ToolException {
    Component component = node.component;
    Rectangle area;

    if (item != null) {
      area = item.reveal().get();

      if (area == null) {
        throw new ToolException(
                Code.NOT_SHOWING, "the item has no place on screen; is its popup closed?")
            .with(Fields.ITEM, item.description());
      }
    } else {
      area = new Rectangle(component.getSize());

      if (component instanceof JComponent scrollable) {
        scrollable.scrollRectToVisible(area);
      }
    }

    Rectangle visible =
        component instanceof JComponent clipped
            ? area.intersection(clipped.getVisibleRect())
            : area;

    if (visible.isEmpty()) {
      throw new ToolException(Code.NOT_SHOWING, node + " is scrolled out of view or clipped away");
    }

    return uncovered(
        node, new Point(visible.x + visible.width / 2, visible.y + visible.height / 2));
  }

  /**
   * Checks a point the caller chose within the component, for components whose insides only a
   * screenshot shows.
   */
  static Point aimAt(UiNode node, Point point) throws ToolException {
    Component component = node.component;

    if (!new Rectangle(component.getSize()).contains(point)) {
      throw new ToolException(
          Code.INVALID_ARGUMENT,
          "at is outside "
              + node
              + ", which is "
              + component.getWidth()
              + " by "
              + component.getHeight());
    }

    if (component instanceof JComponent clipped && !clipped.getVisibleRect().contains(point)) {
      throw new ToolException(
          Code.NOT_SHOWING, "that point of " + node + " is scrolled out of view or clipped away");
    }

    return uncovered(node, point);
  }

  private static Point uncovered(UiNode node, Point point) throws ToolException {
    Component cover = coverAt(node, point);

    if (cover != null) {
      throw new ToolException(
          Code.OBSCURED, node + " is covered by " + cover.getClass().getName() + " at that point");
    }

    return point;
  }

  /**
   * The component that would take a mouse event meant for a node's component at {@code point}, or
   * null if none would.
   */
  private static @Nullable Component coverAt(UiNode node, Point point) {
    Component component = node.component;
    Component top = node.top;

    if (top == component || !(top instanceof java.awt.Container)) {
      return null;
    }

    Point inTop = SwingUtilities.convertPoint(component, point, top);
    Component deepest = SwingUtilities.getDeepestComponentAt(top, inTop.x, inTop.y);

    if (deepest == null
        || deepest == component
        || SwingUtilities.isDescendingFrom(deepest, component)) {
      return null;
    }

    // AWT passes mouse events through components that don't listen for them.
    boolean listens =
        deepest.getMouseListeners().length > 0 || deepest.getMouseMotionListeners().length > 0;

    return listens ? deepest : null;
  }

  private static @Nullable Void press(AbstractButton button) {
    if (button instanceof JMenuItem && !(button instanceof JMenu)) {
      // What the look and feel does on a real click: close the open menus, then fire the item.
      MenuSelectionManager.defaultManager().clearSelectedPath();
    }

    button.doClick(0);

    return null;
  }

  /**
   * Whether a press through a button reaches anything, as far as the agent can tell: a listener for
   * the action it fires, or the button's own state, which a toggle, a check box, a radio button and
   * a menu change when they are pressed.
   */
  static boolean hearsAPress(AbstractButton button) {
    if (button.getActionListeners().length > 0 || button.getItemListeners().length > 0) {
      return true;
    }

    if (button instanceof JMenu || button.getModel() instanceof JToggleButton.ToggleButtonModel) {
      return true;
    }

    if (!(button.getModel() instanceof DefaultButtonModel model) || !isSwings(model.getClass())) {
      return true;
    }

    for (ActionListener listener : model.getActionListeners()) {
      // All but the button's own, through which the model's action reaches the button's listeners.
      if (!isSwings(listener.getClass())) {
        return true;
      }
    }

    for (ChangeListener listener : button.getChangeListeners()) {
      if (!isTheLookAndFeels(listener)) {
        return true;
      }
    }

    for (ChangeListener listener : model.getChangeListeners()) {
      if (!isTheLookAndFeels(listener)) {
        return true;
      }
    }

    return pressesInItsOwnWay(button.getClass());
  }

  /**
   * Whether a button has a mouse listener that is not its look and feel's: one of the application's
   * own.
   */
  private static boolean listensForTheMouseItself(AbstractButton button) {
    for (MouseListener listener : button.getMouseListeners()) {
      if (!(listener instanceof BasicButtonListener) && !isSwings(listener.getClass())) {
        return true;
      }
    }

    return false;
  }

  private static boolean isSwings(Class<?> type) {
    return type.getName().startsWith("javax.swing.");
  }

  /**
   * A look and feel listens to its button to paint it pressed. Every one the JDK has does it with
   * this class.
   */
  private static boolean isTheLookAndFeels(ChangeListener listener) {
    return listener instanceof BasicButtonListener || isSwings(listener.getClass());
  }

  /**
   * Whether a class of buttons that is not Swing's own says for itself what a press does: it
   * declares {@code fireActionPerformed} or {@code doClick}. A class that can't be asked counts as
   * one that does.
   */
  private static boolean pressesInItsOwnWay(Class<?> type) {
    try {
      for (Class<?> c = type; c != null && !isSwings(c); c = c.getSuperclass()) {
        for (java.lang.reflect.Method method : c.getDeclaredMethods()) {
          if (method.getName().equals("fireActionPerformed")
              || method.getName().equals("doClick")) {
            return true;
          }
        }
      }

      return false;
    } catch (RuntimeException | LinkageError e) {
      return true;
    }
  }

  private static String pressVia(AbstractButton button) {
    if (button instanceof JMenu) {
      return "JMenu.doClick()";
    }
    if (button instanceof JMenuItem) {
      return "MenuSelectionManager.clearSelectedPath() and JMenuItem.doClick()";
    }

    return "AbstractButton.doClick()";
  }

  private static @Nullable Void setText(JTextComponent field, String text, boolean append)
      throws ToolException {
    field.requestFocusInWindow();

    if (append) {
      field.replaceSelection(text);
    } else {
      field.setText(text);
    }

    if (field instanceof JFormattedTextField formatted) {
      try {
        formatted.commitEdit();
      } catch (ParseException e) {
        throw new ToolException(
            Code.INVALID_ARGUMENT, "the field's formatter rejected \"" + text + "\"");
      }
    }

    return null;
  }

  /**
   * Focuses a component, and selects what it holds so that typing replaces it, unless the typing is
   * to append.
   */
  private static void focusForTyping(Component component, boolean append) {
    component.requestFocusInWindow();

    if (!append && component instanceof JTextComponent field) {
      field.selectAll();
    }
  }

  /** Raises a window so that real input aimed at it lands on it. */
  static @Nullable Void bringToFront(@Nullable Window window) {
    if (window == null) {
      return null;
    }

    try {
      if (Desktop.isDesktopSupported()
          && Desktop.getDesktop().isSupported(Desktop.Action.APP_REQUEST_FOREGROUND)) {
        Desktop.getDesktop().requestForeground(false);
      }
    } catch (RuntimeException e) {
      // Best effort: the delivery check after the input is what decides whether this worked.
    }

    window.toFront();

    return null;
  }

  /**
   * The modal dialogs showing now, as far as the event thread will say in a moment; none if it
   * won't.
   */
  private List<Map<String, Object>> modalDialogs() {
    try {
      return Edt.call(this::describeModalDialogs, Deadline.in(BLOCKERS_TIMEOUT_MS));
    } catch (ToolException e) {
      return List.of();
    }
  }

  private List<Map<String, Object>> describeModalDialogs() {
    Snapshot snapshot = Snapshot.capture(refs, roots);
    List<Map<String, Object>> dialogs = new ArrayList<>();

    for (Dialog dialog : Modality.showingModalDialogs()) {
      dialogs.add(snapshot.nodeOf(dialog).describe());
    }

    return dialogs;
  }

  Map<String, Object> result(
      PerformRequest request,
      @Nullable UiNode node,
      Items.@Nullable Target item,
      Method method,
      String via,
      PerformContext ctx) {

    Map<String, Object> json = new LinkedHashMap<>();

    // The item first: describing it scrolls it into view, which moves its component within the
    // scroll pane. The target is described after that, so that its bounds and the item's are of the
    // same moment.
    Map<String, Object> itemAfterScrolling =
        node != null && item != null ? describe(node, item) : null;

    json.put(Fields.ACTION, PerformRequest.wire(request.action()));

    if (node != null) {
      json.put(Fields.TARGET, describe(node));
    }

    // Counted in the turn that acts: a caller need not count before and again after.
    if (node != null && request.query() != null && ctx.targetMatches != null) {
      json.put(Fields.MATCH_COUNT, ctx.targetMatches);
    }

    if (itemAfterScrolling != null) {
      json.put(Fields.ITEM, itemAfterScrolling);

      // Among how many the item is one, in the turn that acts: a position means an item only among
      // as many.
      Integer items = Items.count(node);

      if (items != null) {
        json.put(Fields.ITEM_COUNT, items);
      }

      // And among how many columns, for a table: a column that no header names is one by its
      // position.
      if (node.component instanceof JTable table) {
        json.put(Fields.COLUMN_COUNT, table.getColumnCount());
      }
    }

    json.put(Fields.METHOD, method.name().toLowerCase(Locale.ROOT));
    json.put("via", via);

    return json;
  }

  /**
   * The target as the result reports it, with what of it shows.
   *
   * <p>A component's bounds are all of it, and a text area in a scroll pane is taller than what
   * anyone sees. Whoever draws where an action landed needs the part that is on screen: {@code
   * showing}, clipped to the target's scroll panes, its window and the display, and read here with
   * the rest. A target of which nothing shows has none.
   */
  Map<String, Object> describe(UiNode node) {
    Map<String, Object> json = node.describe();

    Rectangle showing =
        Screenshots.visibleOnScreen(node, new Rectangle(node.component.getSize()), roots.display());

    if (showing != null) {
      json.put(Fields.SHOWING, List.of(showing.x, showing.y, showing.width, showing.height));
    }

    return json;
  }

  /**
   * An item as the result reports it, with its own bounds on screen: the row, cell, node or tab,
   * not the whole component. The item is scrolled into view first. An item with no place on screen
   * has no bounds.
   */
  Map<String, Object> describe(UiNode node, Items.Target item) {
    Map<String, Object> json = new LinkedHashMap<>(item.description());

    // Revealed first, which scrolls. What the item takes up is read after that.
    Rectangle revealed = item.reveal().get();
    Rectangle area = revealed != null ? item.extent().get() : null;
    Rectangle onScreen =
        area != null ? Screenshots.visibleOnScreen(node, area, roots.display()) : null;

    if (onScreen != null) {
      json.put(Fields.BOUNDS, List.of(onScreen.x, onScreen.y, onScreen.width, onScreen.height));
    }

    return json;
  }

  static void sleep(long millis) throws ToolException {
    try {
      Thread.sleep(millis);
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();

      throw new ToolException(Code.INTERNAL, "interrupted");
    }
  }
}
