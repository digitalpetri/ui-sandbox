package com.digitalpetri.swingagent.ui;

import com.digitalpetri.swingagent.protocol.Fields;
import com.digitalpetri.swingagent.ui.PerformContext.Aim;
import com.digitalpetri.swingagent.ui.ToolException.Code;
import java.awt.Component;
import java.awt.Point;
import java.awt.Rectangle;
import java.awt.Window;
import java.awt.event.MouseEvent;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import javax.swing.AbstractButton;
import javax.swing.JComboBox;
import javax.swing.JMenuBar;
import javax.swing.JPopupMenu;
import javax.swing.JScrollBar;
import javax.swing.JSlider;
import javax.swing.JTree;
import javax.swing.SwingUtilities;
import javax.swing.table.JTableHeader;

/**
 * Real-input click execution and split multiple-click recovery for {@link Performer}.
 *
 * <p>Detects when the display counted presses of a multiple click apart (or delivered a release
 * before a press), decides whether completing the click as synthesized events is faithful, and
 * records the outcome in the call's {@link PerformContext}.
 */
final class ClickRecovery {

  /** What each refusal to complete a multiple click says of itself. */
  private static final Map<String, String> REFUSALS =
      Map.of(
          "different_components",
          "They were taken by different components: something came under the pointer between"
              + " them",
          "second_click_acted",
          "The second click did what a double click does not, as a table's header sorts again, and"
              + " nothing sent now would undo it",
          "native_peer",
          "What took them has a native peer, and an event need not reach it as a real click does",
          "not_finished",
          "The last of them had not been released over what took it when the agent looked",
          "changed_under_the_point",
          "What the call aimed at is no longer where it was, or something else is under the point"
              + " now, or a modal dialog blocks the window");

  private final Performer performer;
  private final Roots roots;

  ClickRecovery(Performer performer, Roots roots) {
    this.performer = performer;
    this.roots = roots;
  }

  /**
   * Clicks by real input, and completes a multiple click whose presses the display counted apart,
   * where a double click is what the component reads.
   *
   * <p>Whether two presses are one double click is the display's to say, by the time between them.
   * On a busy machine the thread that sends them may not run for longer than that between the two,
   * and the application then has two single clicks. So the agent reads the click count each press
   * arrived with, and where the last is lower than the click's it says so, in {@code apart}. What
   * it does about it depends on where the presses went: see {@link #completeOnEdt}.
   *
   * @param aim what the plan aimed at, which the completion holds the item to.
   */
  void clickAndLook(
      RealInput input,
      PerformRequest request,
      Aim aim,
      int button,
      int clicks,
      PerformContext ctx,
      Deadline deadline)
      throws ToolException {

    ctx.clickedApart.set(null);
    ctx.clickedReleasedFirst.set(null);

    RealInput.Clicked clicked = input.click(aim.screen(), button, clicks, deadline);

    if (clicked.releasedFirst() != null) {
      ctx.clickedReleasedFirst.set(clicked.releasedFirst().toJson());
    }

    RealInput.Apart apart = clicked.apart();

    if (apart == null) {
      return;
    }

    Map<String, Object> said = apart.toJson();

    Edt.call(
        () -> {
          completeOnEdt(request, aim, apart, said, button, clicks, ctx);
          return null;
        },
        deadline);

    ctx.clickedApart.set(said);
  }

  /**
   * Decides what to do about a multiple click whose presses the display counted apart, and does it,
   * in one turn of the event thread. Says in {@code said} what was done, or throws. Who took the
   * click is told by where the presses went, and the first rule that fits decides:
   *
   * <ol>
   *   <li>Where the display started its count again for something else than the time (see {@link
   *       #reason}), a hand's double click had the same: nothing more is sent, and {@code
   *       notCompleted} says why.
   *   <li>Where a later press was taken by something else than what took the first, and is not what
   *       an earlier press was sent on to or inside that, as a cell's editor is, the call is
   *       refused. Something that came up inside what took the first press is something else.
   *   <li>Where the presses went to the window itself, nothing took them, and two clicks were what
   *       a double click does there: nothing more is sent.
   *   <li>Where something that heard the presses reads no click count and acts at each press, as a
   *       button, a combo box or a cell's check box does, nothing more is sent.
   *   <li>Where the second click did what a double click does not, the call is refused.
   *   <li>Elsewhere the clicks that were left out are sent as events, with the click counts the
   *       display would have given them, to what took the last press and at the same point, once
   *       the item the call named is looked at again and found where it was.
   * </ol>
   */
  private void completeOnEdt(
      PerformRequest request,
      Aim aim,
      RealInput.Apart apart,
      Map<String, Object> said,
      int button,
      int clicks,
      PerformContext ctx)
      throws ToolException {

    List<RealInput.Apart.Press> presses = apart.presses();
    RealInput.Apart.Press first = presses.get(0);
    RealInput.Apart.Press last = presses.get(presses.size() - 1);

    String reason = reason(apart, ctx);

    said.put("reason", reason);

    // A hand's double click would have had the same, and it is no busy machine's to mend.
    if (reason.equals("other")) {
      said.put("notCompleted", "not_the_time");

      return;
    }

    if (!eachTakenWhereTheFirstWent(presses)) {
      throw refused(apart, said, clicks, "different_components");
    }

    if (first.taker() instanceof Window) {
      said.put("notCompleted", "nothing_takes_it");

      return;
    }

    if (readsNoClickCount(presses)) {
      said.put("notCompleted", "reads_no_click_count");

      return;
    }

    Component taker = last.taker();

    if (sortsAtEveryClick(taker, last.at(), button)) {
      throw refused(apart, said, clicks, "second_click_acted");
    }

    if (!taker.isLightweight()) {
      throw refused(apart, said, clicks, "native_peer");
    }

    if (!apart.finished()) {
      throw refused(apart, said, clicks, "not_finished");
    }

    if (!isStillAimedAt(request, aim) || !wouldTakeAPressNow(taker, last.at(), ctx)) {
      throw refused(apart, said, clicks, "changed_under_the_point");
    }

    int from = apart.lastClickCount() + 1;

    EventInput.clicks(taker, last.at(), button, from, clicks);

    List<Integer> completed = new ArrayList<>();

    for (int click = from; click <= clicks; click++) {
      completed.add(click);
    }

    said.put("completed", completed);
  }

  /**
   * Why the display counted a click's presses apart, told by the clock first, at each press the
   * display counted from one again. Where this JVM received it at least the display's double-click
   * time after the press before, the reason is {@code time}, whatever came up; where it received it
   * less than half that time after, {@code other}. Between the two the clock is too near the
   * display's to say, and it is {@code other} where something came up since the action was planned,
   * as the answer's {@code opened} says, or a press went to another window than the first; {@code
   * time} otherwise. Where the display's time is not known, only what the agent sees decides.
   */
  private String reason(RealInput.Apart apart, PerformContext ctx) {
    Integer multiClickMs = apart.multiClickMs();
    List<Long> gaps = apart.restartGapsMs();

    if (multiClickMs != null && !gaps.isEmpty()) {
      if (gaps.stream().allMatch(gap -> gap >= multiClickMs)) {
        return "time";
      }

      if (gaps.stream().anyMatch(gap -> gap * 2 < multiClickMs)) {
        return "other";
      }
    }

    return somethingCameUp(ctx) || aPressWentToAnotherWindow(apart) ? "other" : "time";
  }

  /** Whether a window or a popup menu shows now that did not when the action was planned. */
  private boolean somethingCameUp(PerformContext ctx) {
    Set<Component> before = ctx.shownBefore.get();

    return before != null && !before.containsAll(performer.onScreen());
  }

  private boolean aPressWentToAnotherWindow(RealInput.Apart apart) {
    Set<Component> tops = new HashSet<>(roots.showing());
    Component firstTop = topOf(apart.presses().get(0).taker(), tops);

    return apart.presses().stream().anyMatch(press -> topOf(press.taker(), tops) != firstTop);
  }

  /** The window a component is in, or the top of the roots that holds it. */
  private static Component topOf(Component component, Set<Component> tops) {
    Component top = component;

    while (!(top instanceof Window) && !tops.contains(top) && top.getParent() != null) {
      top = top.getParent();
    }

    return top;
  }

  /**
   * Whether each press after the first was taken by what took the first, by what an earlier press
   * was sent on to, or by something inside what an earlier press was sent on to: a cell's editor
   * that the first press started, and that the table sent the press on to, takes the second.
   * Something that came up inside what took the first press is none of these.
   */
  private static boolean eachTakenWhereTheFirstWent(List<RealInput.Apart.Press> presses) {
    Component first = presses.get(0).taker();
    List<Component> sentOnTo = new ArrayList<>();

    for (RealInput.Apart.Press press : presses) {
      Component taker = press.taker();

      boolean expected =
          taker == first
              || sentOnTo.stream().anyMatch(to -> SwingUtilities.isDescendingFrom(taker, to));

      if (!expected) {
        return false;
      }

      sentOnTo.addAll(press.passedTo());
    }

    return true;
  }

  /**
   * Whether what heard a click's presses reads no click count, so that it acts at each press and
   * two clicks are what a double click does there: a button of any kind, a combo box, a scroll bar,
   * a slider, a menu bar or a popup menu, among what took the presses and what they were sent on
   * to; or a point of a tree that is on no node, such as a node's expander.
   */
  private static boolean readsNoClickCount(List<RealInput.Apart.Press> presses) {
    for (RealInput.Apart.Press press : presses) {
      List<Component> heard = new ArrayList<>();
      heard.add(press.taker());
      heard.addAll(press.passedTo());

      for (Component component : heard) {
        if (component instanceof AbstractButton
            || component instanceof JComboBox<?>
            || component instanceof JScrollBar
            || component instanceof JSlider
            || component instanceof JMenuBar
            || component instanceof JPopupMenu) {
          return true;
        }
      }

      if (press.taker() instanceof JTree tree
          && tree.getPathForLocation(press.at().x, press.at().y) == null) {
        return true;
      }
    }

    return false;
  }

  /**
   * Whether a click at a point of a component sorts a table at every single click, as a table's
   * header does over a column where the table has a sorter. Two single clicks have sorted it twice
   * there, which a double click does not, and nothing sent afterwards undoes it.
   */
  private static boolean sortsAtEveryClick(Component taker, Point at, int button) {
    return taker instanceof JTableHeader header
        && button == MouseEvent.BUTTON1
        && header.getTable() != null
        && header.getTable().getRowSorter() != null
        && header.columnAtPoint(at) >= 0;
  }

  /**
   * Whether the call, planned again here in a fresh context, aims at what it aimed at when its
   * input was sent: the same component, the same item, the same point.
   */
  private boolean isStillAimedAt(PerformRequest request, Aim aim) {
    try {
      return performer.planOnEdt(request, new PerformContext()).aim().equals(aim);
    } catch (ToolException e) {
      return false;
    }
  }

  /** The refusal to complete a multiple click whose presses the display counted apart. */
  private static ToolException refused(
      RealInput.Apart apart, Map<String, Object> said, int clicks, String why) {
    return new ToolException(
            Code.INPUT_NOT_DELIVERED,
            (clicks == 2 ? "the double click" : "the " + clicks + " clicks")
                + " arrived as separate clicks: the display gave the presses the click counts "
                + said.get("clickCounts")
                + ", and this JVM received them "
                + gaps(apart)
                + " ms apart"
                + (apart.multiClickMs() != null
                    ? ", where the display counts presses as one click only less than "
                        + apart.multiClickMs()
                        + " ms apart"
                    : "")
                + ". "
                + REFUSALS.get(why)
                + ", so nothing more was sent. The application had them as separate clicks: look"
                + " before trying again.")
        .with("started", true)
        .with(Fields.WHY, why)
        .with("apart", said);
  }

  /** The gaps between the presses of a click, in words: {@code 612}, or {@code 40 and 612}. */
  private static String gaps(RealInput.Apart apart) {
    return String.join(" and ", apart.gapsMs().stream().map(String::valueOf).toList());
  }

  /**
   * Whether a press at a point of a component would go to it now: it shows, nothing of its window
   * that listens for the mouse lies over the point, no window that came up since the action was
   * planned holds the point, and no modal dialog blocks it. A window that was showing before lies
   * beneath: the presses just went to the component.
   */
  private boolean wouldTakeAPressNow(Component taker, Point at, PerformContext ctx) {
    if (!taker.isShowing() || !new Rectangle(taker.getSize()).contains(at)) {
      return false;
    }

    Component top = taker;

    while (top.getParent() != null) {
      top = top.getParent();
    }

    if (top instanceof Window window && Modality.blockerOf(window) != null) {
      return false;
    }

    Point onScreen = new Point(at);
    SwingUtilities.convertPointToScreen(onScreen, taker);

    Set<Component> before = ctx.shownBefore.get();

    if (performer.windowOver(top, onScreen, before != null ? before : Set.of()) != null) {
      return false;
    }

    // AWT gives a press to the deepest component under it that listens for the mouse.
    Point inTop = SwingUtilities.convertPoint(taker, at, top);

    for (Component c = SwingUtilities.getDeepestComponentAt(top, inTop.x, inTop.y);
        c != null;
        c = c.getParent()) {

      if (c == taker) {
        return true;
      }

      if (c.getMouseListeners().length > 0) {
        return false;
      }
    }

    return false;
  }
}
