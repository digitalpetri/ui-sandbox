package com.digitalpetri.swingagent.ui;

import com.digitalpetri.swingagent.protocol.Fields;
import com.digitalpetri.swingagent.ui.Performer.Action;
import com.digitalpetri.swingagent.ui.Performer.Method;
import com.digitalpetri.swingagent.ui.ToolException.Code;
import java.awt.Dimension;
import java.awt.Point;
import java.awt.Rectangle;
import java.awt.event.MouseEvent;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import org.jspecify.annotations.Nullable;

/**
 * Validated arguments for a {@code perform} tool call: action, target, item selector, drag drop
 * specification, and method.
 */
record PerformRequest(
    Action action,
    @Nullable String ref,
    @Nullable Query query,
    @Nullable Integer matches,
    ItemSelector item,
    @Nullable Integer itemCount,
    @Nullable Integer columnCount,
    @Nullable String text,
    @Nullable String key,
    Button button,
    @Nullable Point at,
    boolean append,
    @Nullable Direction direction,
    int amount,
    @Nullable Drop to,
    @Nullable Carried carriedBy,
    Method method,
    int timeoutMs) {

  /** Which way a scroll goes. */
  enum Direction {
    UP,
    DOWN,
    LEFT,
    RIGHT
  }

  /**
   * What a caller says carried a drag when it was made before, where it kept that. The wire form is
   * the lower-case name.
   */
  enum Carried {
    DRAG_AND_DROP
  }

  enum Button {
    LEFT(MouseEvent.BUTTON1),
    MIDDLE(MouseEvent.BUTTON2),
    RIGHT(MouseEvent.BUTTON3);

    final int number;

    Button(int number) {
      this.number = number;
    }
  }

  /** The arguments every action takes. */
  private static final Set<String> ALWAYS =
      Set.of(
          Fields.ACTION,
          Fields.REF,
          Fields.QUERY,
          Fields.MATCHES,
          Fields.METHOD,
          Fields.TIMEOUT_MS);

  private static final Set<String> ITEM_OR_POINT =
      Set.of(
          Fields.PATH,
          Fields.ROW,
          Fields.COLUMN,
          Fields.ITEM,
          Fields.INDEX,
          Fields.ITEM_COUNT,
          Fields.COLUMN_COUNT,
          Fields.AT,
          Fields.BUTTON);

  /** The arguments each action takes besides. Any other is refused, never ignored. */
  private static final Map<Action, Set<String>> APPLICABLE =
      Map.of(
          Action.CLICK, ITEM_OR_POINT,
          Action.DOUBLE_CLICK, ITEM_OR_POINT,
          Action.TYPE, Set.of(Fields.TEXT, Fields.APPEND),
          Action.PRESS_KEY, Set.of(Fields.KEY),
          Action.SELECT,
              Set.of(
                  Fields.PATH,
                  Fields.ROW,
                  Fields.COLUMN,
                  Fields.ITEM,
                  Fields.INDEX,
                  Fields.ITEM_COUNT,
                  Fields.COLUMN_COUNT),
          Action.HOVER,
              Set.of(
                  Fields.PATH,
                  Fields.ROW,
                  Fields.COLUMN,
                  Fields.ITEM,
                  Fields.INDEX,
                  Fields.ITEM_COUNT,
                  Fields.COLUMN_COUNT,
                  Fields.AT),
          Action.SCROLL, Set.of(Fields.DIRECTION, Fields.AMOUNT),
          Action.DRAG,
              Set.of(
                  Fields.PATH,
                  Fields.ROW,
                  Fields.COLUMN,
                  Fields.ITEM,
                  Fields.INDEX,
                  Fields.ITEM_COUNT,
                  Fields.COLUMN_COUNT,
                  Fields.AT,
                  Fields.TO,
                  Fields.CARRIED_BY),
          Action.CLOSE, Set.of());

  /** Where a drag lets go: a target like any other, an item of it or a point in it. */
  record Drop(
      @Nullable String ref,
      @Nullable Query query,
      @Nullable Integer matches,
      ItemSelector item,
      @Nullable Integer itemCount,
      @Nullable Integer columnCount,
      @Nullable Point at,
      @Nullable Dimension size,
      @Nullable Seen seen) {

    private static final Set<String> FIELDS =
        Set.of(
            Fields.REF,
            Fields.QUERY,
            Fields.MATCHES,
            Fields.PATH,
            Fields.ROW,
            Fields.COLUMN,
            Fields.ITEM,
            Fields.INDEX,
            Fields.ITEM_COUNT,
            Fields.COLUMN_COUNT,
            Fields.AT,
            Fields.SIZE,
            Fields.SEEN);

    static Drop from(Arguments to) throws ToolException {
      for (String name : to.names()) {
        if (to.has(name) && !FIELDS.contains(name)) {
          throw new ToolException(
              Code.INVALID_ARGUMENT, name + " does not apply to where a drag is dropped");
        }
      }

      Arguments query = to.object(Fields.QUERY);

      return new Drop(
          to.string(Fields.REF),
          query != null ? Query.from(query) : null,
          expectedMatches(to, query != null),
          ItemSelector.from(to),
          to.optionalInteger(Fields.ITEM_COUNT, Bounds.EXPECTED_ITEMS),
          to.optionalInteger(Fields.COLUMN_COUNT, Bounds.EXPECTED_COLUMNS),
          to.point(Fields.AT),
          to.size(Fields.SIZE),
          Seen.from(to.object(Fields.SEEN)));
    }
  }

  /**
   * What a caller saw of a component when it made a drop on it before: a part of the component, and
   * the hash of that part's picture as the component painted it.
   */
  record Seen(Rectangle region, String hash, @Nullable String atRelease) {

    /**
     * A picture that is held whole and sent back whole where it does not match: so it is a small
     * one.
     */
    static final int MAX_PIXELS = 65_536;

    static @Nullable Seen from(@Nullable Arguments seen) throws ToolException {
      if (seen == null) {
        return null;
      }

      for (String name : seen.names()) {
        if (seen.has(name)
            && !List.of(Fields.REGION, Fields.HASH, Fields.AT_RELEASE).contains(name)) {
          throw new ToolException(
              Code.INVALID_ARGUMENT,
              name + " does not apply to what was seen where a drag is dropped");
        }
      }

      Rectangle region = seen.rectangle(Fields.REGION);
      String hash = seen.string(Fields.HASH);

      if (region == null || hash == null) {
        throw new ToolException(
            Code.INVALID_ARGUMENT, "seen is a region and the hash of its picture");
      }

      if (region.width < 1
          || region.height < 1
          || (long) region.width * region.height > MAX_PIXELS) {
        throw new ToolException(
            Code.INVALID_ARGUMENT,
            "seen.region is at least 1 by 1 and at most "
                + MAX_PIXELS
                + " pixels: it is "
                + region.width
                + " by "
                + region.height);
      }

      if (!PictureHash.isOne(hash)) {
        throw new ToolException(
            Code.INVALID_ARGUMENT, "seen.hash is 64 lower-case hexadecimal digits");
      }

      String atRelease = seen.string(Fields.AT_RELEASE);

      if (atRelease != null && !PictureHash.isOne(atRelease)) {
        throw new ToolException(
            Code.INVALID_ARGUMENT, "seen.atRelease is 64 lower-case hexadecimal digits");
      }

      return new Seen(region, hash, atRelease);
    }
  }

  /**
   * Whether the caller says that this drag was drag and drop when it was made before. The agent
   * can't tell that from a component, and sends a drag a second time only where it is told.
   */
  boolean wasDragAndDrop() {
    return carriedBy == Carried.DRAG_AND_DROP;
  }

  /**
   * Whether the call may send its drag twice as far as its arguments say: it was drag and drop
   * before, and real input is asked for by name. Such a call gives its first gesture half its time.
   */
  boolean mayBeSentTwice() {
    return wasDragAndDrop() && method == Method.ROBOT;
  }

  boolean hasTarget() {
    return ref != null || query != null;
  }

  boolean allows(Method candidate) {
    return method == Method.AUTO || method == candidate;
  }

  static PerformRequest from(Arguments arguments) throws ToolException {
    Action action = arguments.optionalChoice(Fields.ACTION, Action.class);

    if (action == null) {
      throw new ToolException(Code.INVALID_ARGUMENT, "action is required");
    }

    for (String name : arguments.names()) {
      boolean applies = ALWAYS.contains(name) || APPLICABLE.get(action).contains(name);

      if (arguments.has(name) && !applies) {
        throw new ToolException(Code.INVALID_ARGUMENT, name + " does not apply to " + wire(action));
      }
    }

    Arguments query = arguments.object(Fields.QUERY);
    Arguments to = arguments.object(Fields.TO);
    String text = arguments.string(Fields.TEXT);

    if (text != null && text.length() > Bounds.TEXT_MAX_LENGTH) {
      throw new ToolException(
          Code.INVALID_ARGUMENT,
          "text is "
              + text.length()
              + " characters; at most "
              + Bounds.TEXT_MAX_LENGTH
              + " are typed");
    }

    return new PerformRequest(
        action,
        arguments.string(Fields.REF),
        query != null ? Query.from(query) : null,
        expectedMatches(arguments, query != null),
        ItemSelector.from(arguments),
        arguments.optionalInteger(Fields.ITEM_COUNT, Bounds.EXPECTED_ITEMS),
        arguments.optionalInteger(Fields.COLUMN_COUNT, Bounds.EXPECTED_COLUMNS),
        text,
        arguments.string(Fields.KEY),
        arguments.choice(Fields.BUTTON, Button.class, Button.LEFT),
        arguments.point(Fields.AT),
        arguments.flag(Fields.APPEND),
        arguments.optionalChoice(Fields.DIRECTION, Direction.class),
        arguments.integer(Fields.AMOUNT, Bounds.SCROLL_AMOUNT),
        to != null ? Drop.from(to) : null,
        arguments.optionalChoice(Fields.CARRIED_BY, Carried.class),
        arguments.choice(Fields.METHOD, Method.class, Method.AUTO),
        arguments.integer(Fields.TIMEOUT_MS, Bounds.TIMEOUT_MS));
  }

  /**
   * How many components a caller says its query is to match, or null if it says nothing. A caller
   * that counted when it made an action before says so, and the count is then checked in the turn
   * that acts.
   */
  private static @Nullable Integer expectedMatches(Arguments arguments, boolean hasQuery)
      throws ToolException {
    Integer matches = arguments.optionalInteger(Fields.MATCHES, Bounds.EXPECTED_MATCHES);

    if (matches != null && !hasQuery) {
      throw new ToolException(
          Code.INVALID_ARGUMENT,
          "matches says how many components a query is to match, and goes with a query: a ref is"
              + " one component");
    }

    return matches;
  }

  static String wire(Action action) {
    return action.name().toLowerCase(Locale.ROOT);
  }
}
