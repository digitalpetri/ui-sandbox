package com.digitalpetri.swingagent.ui;

import com.digitalpetri.swingagent.protocol.Fields;
import com.digitalpetri.swingagent.ui.ToolException.Code;
import java.awt.Component;
import java.awt.Dimension;
import java.awt.Rectangle;
import java.awt.image.BufferedImage;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.locks.ReentrantLock;
import org.jspecify.annotations.Nullable;

/**
 * The seven operations the MCP tools expose, as plain Java.
 *
 * <p>Server threads call in here. Nothing in this class touches a component directly: every read
 * and every action goes through {@link Edt} to the event dispatch thread. What runs on the calling
 * thread is real input and screen capture through {@link java.awt.Robot}, which talks to the
 * operating system rather than to Swing, and the allocating and encoding of images.
 *
 * <p>The agent is a guest in the application's JVM, and this class is where three of its manners
 * are kept:
 *
 * <ul>
 *   <li>Calls are serialized, so two clients can't interleave their actions.
 *   <li>Where there is nothing to ask the event thread about, because none is running or nothing is
 *       displayable, it is not asked. Posting to it would start it, or keep it from ending, and
 *       with it the JVM.
 *   <li>While a call is in AWT's hands, the calling thread carries the application's class loader
 *       and not the agent's, so that no thread the JDK starts on its behalf inherits the agent's.
 * </ul>
 */
public final class SwingDriver {

  private enum CaptureMethod {
    AUTO,
    COMPONENT,
    ROBOT
  }

  private final Refs refs = new Refs();

  private final Roots roots;
  private final RealInput input;

  private final Performer performer;
  private final Settler settler;

  private final ReentrantLock lock = new ReentrantLock(true);

  /** Whether the application's launcher has said that the display is the application's own. */
  public boolean ownsDisplay() {
    return input != RealInput.WITHHELD;
  }

  /**
   * Creates a driver for the Swing UI of this JVM, on a display that may be a person's: it sends no
   * real input and reads no real pixels.
   */
  public SwingDriver() {
    this(false);
  }

  /**
   * Creates a driver for the Swing UI of this JVM.
   *
   * @param ownDisplay whether the display the application is on is the application's own, as a
   *     container's is, so that its pointer may be moved, its keys pressed and its pixels read
   *     through {@link java.awt.Robot}.
   */
  public SwingDriver(boolean ownDisplay) {
    this(Roots.WINDOWS, ownDisplay ? new RobotInput() : RealInput.WITHHELD);
  }

  /**
   * @param roots what stands at the top of the UI: the JVM's windows, or in a test whatever takes
   *     their place.
   * @param input where real input goes and real pixels come from.
   */
  SwingDriver(Roots roots, RealInput input) {
    this.roots = roots;
    this.input = input;

    this.performer = new Performer(refs, roots, input);
    this.settler = new Settler(refs, roots);
  }

  /**
   * A pruned tree of the showing windows, of the windows a scope names, or of the subtrees under
   * the components a scope names.
   *
   * <p>A scope that names nothing showing is not an error: the result has no trees, and lists the
   * windows that are showing under {@code showing}.
   *
   * @param arguments {@code window}, {@code root}, {@code max_nodes}, {@code max_items}, {@code
   *     timeout_ms}.
   * @return {@code {"windows": [...], "nodeCount": n}}.
   * @throws ToolException {@code stale_ref} if a scope is a ref that is unknown or gone.
   */
  public Map<String, Object> observe(Arguments arguments) throws ToolException {
    Deadline deadline = deadline(arguments, Bounds.READ_TIMEOUT_MS);

    String window = arguments.string(Fields.WINDOW);
    String root = arguments.string(Fields.ROOT);
    int maxNodes = arguments.integer(Fields.MAX_NODES, Bounds.MAX_NODES);
    int maxItems = arguments.integer(Fields.MAX_ITEMS, Bounds.MAX_ITEMS);

    boolean scoped = window != null || root != null;

    return looking(
        deadline,
        () ->
            ask(
                deadline,
                () -> {
                  Snapshot snapshot = Snapshot.capture(refs, roots);
                  List<UiNode> trees = Locator.roots(snapshot, refs, window, root);

                  Map<String, Object> json = Snapshot.describe(trees, maxNodes, maxItems);

                  if (trees.isEmpty() && scoped) {
                    json.put(
                        Fields.SHOWING, snapshot.windows().stream().map(UiNode::describe).toList());
                  }

                  return json;
                },
                () -> {
                  refuseRefs(window, root);

                  Map<String, Object> json = Snapshot.describe(List.of(), maxNodes, maxItems);

                  if (scoped) {
                    json.put(Fields.SHOWING, List.of());
                  }

                  return json;
                }));
  }

  /**
   * For a plugin's tool: runs work on the event thread and waits for it, for no longer than it is
   * given. Work that had not begun when the time ran out is cancelled.
   *
   * @param timeoutMs how long to wait; held to what any call may take.
   * @throws ToolException {@code edt_timeout} if the time ran out; the work's own, if it threw one;
   *     {@code internal} for anything else it threw.
   */
  public <T extends @Nullable Object> T onEventThread(Callable<T> work, long timeoutMs)
      throws ToolException {
    long bounded = Math.max(1L, Math.min(timeoutMs, Bounds.TIMEOUT_MS.maximum()));

    return Edt.call(() -> ofPlugin(work), Deadline.in(bounded));
  }

  /**
   * The component behind a ref, or null if the ref is unknown or its component is gone. On the
   * event thread.
   */
  public @Nullable Component componentOf(String ref) {
    return Refs.hasFormOfRef(ref) ? refs.resolve(ref) : null;
  }

  /** A component's ref, which the agent's tools then take. On the event thread. */
  public String refOf(Component component) {
    return refs.of(component);
  }

  /**
   * The rectangle that covers every screen, in AWT's units, or null in a JVM that has no display:
   * what a picture of the whole display covers, and what every rectangle the agent reports is cut
   * to.
   */
  public static @Nullable Rectangle everyScreen() {
    return Screenshots.displayOrNull();
  }

  /** The class loader the event thread carries at this moment; null where there is none. */
  public @Nullable ClassLoader eventThreadsLoaderNow() {
    return Edt.loaderNow();
  }

  /**
   * The class loader the application's own code is in, which a thread that runs a plugin carries.
   */
  public @Nullable ClassLoader applicationClassLoader() {
    return Edt.applicationClassLoader();
  }

  /**
   * Calls a plugin's tool: one call at a time with every other tool, on a thread of its own, and
   * answered when its time is up whether or not it has returned.
   *
   * <p>A plugin's code can't be interrupted, so a tool that does not return is left running, on a
   * daemon thread. It keeps its turn until it returns: no other tool runs beside it, since nothing
   * says what it is in the middle of.
   *
   * @param name the tool's name, for the thread and for a failure to say.
   * @param timeoutMs how long the caller waits.
   * @param pluginsOwn the class loader of the plugin's own class, which the tool's thread carries
   *     as its context class loader while the tool runs; null for a class of the bootstrap
   *     loader's, and then the thread carries what the event thread does.
   * @param thenPaint whether a tool that returned is answered after the event thread has painted
   *     what it did, as an action is: see {@link PaintTurn}. Within the call's time, and in its
   *     turn among the calls: no other call begins before the paint. A tool that failed is answered
   *     at once.
   * @throws ToolException {@code timeout} with {@code started} if the tool did not return in time;
   *     {@code edt_timeout} if another tool was still running and this one never began; whatever
   *     the tool threw.
   */
  public Map<String, Object> callPluginTool(
      String name,
      long timeoutMs,
      @Nullable ClassLoader pluginsOwn,
      boolean thenPaint,
      Callable<Map<String, Object>> tool)
      throws ToolException {

    Deadline deadline = Deadline.in(Math.max(1, Math.min(timeoutMs, Bounds.TIMEOUT_MS.maximum())));
    AtomicBoolean began = new AtomicBoolean();

    // What the tool returned, or threw, as soon as it has: the paint that may follow is waited
    // for apart, so that a paint that runs out of time can't make a tool that returned look as if
    // it had not.
    CompletableFuture<Map<String, Object>> returned = new CompletableFuture<>();

    FutureTask<@Nullable Void> call =
        new FutureTask<>(
            () -> {
              try {
                serialized(
                    deadline,
                    () -> {
                      began.set(true);
                      returned.complete(asThePlugin(pluginsOwn, tool));

                      if (thenPaint) {
                        letItPaint(deadline);
                      }

                      return null;
                    });
              } catch (Throwable thrown) {
                returned.completeExceptionally(thrown);
              }
            },
            null);

    Thread thread = new Thread(call, "swing-agent-plugin-" + name);
    thread.setDaemon(true);
    thread.setContextClassLoader(Edt.applicationClassLoader());
    thread.start();

    try {
      Map<String, Object> result = returned.get(deadline.remainingMs(), TimeUnit.MILLISECONDS);

      if (thenPaint) {
        awaitThePaint(call, deadline);
      }

      return result;
    } catch (TimeoutException e) {
      if (!began.get()) {
        // It is still waiting behind another call, and gives up by itself. Nothing of it has run.
        call.cancel(true);

        throw new ToolException(
                Code.EDT_TIMEOUT,
                "another tool call was still running after "
                    + deadline.budgetMs()
                    + " ms, so this one never started")
            .with("started", false);
      }

      throw new ToolException(
              Code.TIMEOUT,
              "the plugin's tool "
                  + name
                  + " did not return within "
                  + deadline.budgetMs()
                  + " ms. It is still running, and no other tool runs until it returns.")
          .with("started", true)
          .with("stuckAt", whereItIs(thread));
    } catch (ExecutionException e) {
      if (e.getCause() instanceof ToolException failure) {
        throw failure;
      }

      throw ToolException.internal(e.getCause() != null ? e.getCause() : e);
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();

      throw new ToolException(Code.INTERNAL, "interrupted while a plugin's tool ran");
    }
  }

  /**
   * Runs a plugin's tool on the calling thread, which carries the loader of the plugin's own class
   * for as long as the tool runs: that loader sees the plugin's jar and, through its parent, the
   * application, which is what a library the tool uses looks through.
   */
  private static Map<String, Object> asThePlugin(
      @Nullable ClassLoader pluginsOwn, Callable<Map<String, Object>> tool) throws ToolException {

    Thread own = Thread.currentThread();
    ClassLoader carried = own.getContextClassLoader();

    if (pluginsOwn != null) {
      own.setContextClassLoader(pluginsOwn);
    }

    try {
      return ofPlugin(tool);
    } finally {
      own.setContextClassLoader(carried);
    }
  }

  /**
   * Waits, within what is left of a call's time, for the paint that follows a plugin's tool that
   * returned. The paint bounds itself as well; should the wait still run out, or be interrupted,
   * the answer leaves without it, and is the tool's own.
   */
  private static void awaitThePaint(FutureTask<@Nullable Void> call, Deadline deadline) {
    try {
      call.get(deadline.remainingMs(), TimeUnit.MILLISECONDS);
    } catch (TimeoutException | ExecutionException e) {
      // Not painted in time, or not painted: the tool returned all the same.
    } catch (InterruptedException e) {
      // Kept for whoever interrupted the thread, which still answers what the tool returned.
      Thread.currentThread().interrupt();
    }
  }

  /**
   * Runs code of a plugin's. What it throws that is no failure of a tool's is the plugin's fault,
   * and said so.
   */
  private static <T extends @Nullable Object> T ofPlugin(Callable<T> work) throws ToolException {
    try {
      return work.call();
    } catch (ToolException e) {
      throw e;
    } catch (Exception | LinkageError | AssertionError e) {
      throw new ToolException(Code.INTERNAL, "a plugin failed: " + e);
    }
  }

  /**
   * Up to eight frames from the top of a thread's stack: where a plugin's tool that has not
   * returned is.
   */
  private static List<String> whereItIs(Thread thread) {
    List<String> frames = new ArrayList<>();

    for (StackTraceElement frame : thread.getStackTrace()) {
      if (frames.size() == 8) {
        break;
      }

      frames.add(frame.toString());
    }

    return frames;
  }

  /**
   * Every node that matches a query, or with {@code nth} that one match, and always the full count.
   *
   * <p>A scope that names nothing showing matches nothing. That is an answer, not an error.
   *
   * @param arguments {@code query}, {@code limit}, {@code timeout_ms}.
   * @return {@code {"matchCount": n, "matches": [...]}}.
   * @throws ToolException {@code stale_ref} if a scope is a ref that is unknown or gone.
   */
  public Map<String, Object> locate(Arguments arguments) throws ToolException {
    Deadline deadline = deadline(arguments, Bounds.READ_TIMEOUT_MS);

    Query query = requireQuery(arguments);
    int limit = arguments.integer(Fields.LIMIT, Bounds.LOCATE_LIMIT);

    Until until = arguments.optionalChoice(Fields.UNTIL, Until.class);
    String text = arguments.string(Fields.TEXT);
    Integer count = arguments.optionalInteger(Fields.COUNT, Bounds.MATCH_COUNT);

    if ((text != null) != (until == Until.TEXT) || (count != null) != (until == Until.COUNT)) {
      throw new ToolException(
          Code.INVALID_ARGUMENT,
          "text goes with until text and count with until count, each with the other and with"
              + " nothing else");
    }

    if (until == null) {
      return locateOnce(query, limit, null, null, null, deadline);
    }

    // One bounded call that looks again and again, where a caller would otherwise ask again and
    // again. Each
    // look is a call of its own on the event thread, so other callers are served between two of
    // them.
    long began = System.nanoTime();

    // What the last look that was answered saw.
    Map<String, Object> seen = null;

    while (true) {
      AtomicBoolean so = new AtomicBoolean();

      try {
        seen = locateOnce(query, limit, until, text, count, deadline, so);
      } catch (ToolException e) {
        if (e.code() != Code.EDT_TIMEOUT || seen == null) {
          throw e;
        }

        // The time was up before the event thread took this look, and it had answered an earlier
        // one. So
        // it is the wait that ran out: it says what it last saw, and where the event thread was
        // kept.
        throw ranOut(until, deadline, seen).with("stuckAt", e.detail("stuckAt"));
      }

      if (so.get()) {
        seen.put(Fields.UNTIL, until.name().toLowerCase(Locale.ROOT));
        seen.put(Fields.WAITED_MS, (System.nanoTime() - began) / 1_000_000);

        return seen;
      }

      if (deadline.remainingMs() <= WAIT_LOOK_EVERY_MS) {
        throw ranOut(until, deadline, seen);
      }

      try {
        Thread.sleep(WAIT_LOOK_EVERY_MS);
      } catch (InterruptedException e) {
        Thread.currentThread().interrupt();

        throw new ToolException(Code.INTERNAL, "interrupted");
      }
    }
  }

  /**
   * The failure of a wait that ran out, with what its last look saw in place of what it waited for.
   */
  private static ToolException ranOut(Until until, Deadline deadline, Map<String, Object> seen) {
    String waitedFor = until.name().toLowerCase(Locale.ROOT);

    return new ToolException(
            Code.TIMEOUT,
            "what the query matches was not "
                + waitedFor
                + " within "
                + deadline.budgetMs()
                + " ms")
        .with(Fields.UNTIL, waitedFor)
        .with(Fields.MATCH_COUNT, seen.get(Fields.MATCH_COUNT))
        .with(Fields.MATCHES, seen.get(Fields.MATCHES))
        .with(Fields.NEAR, seen.get(Fields.NEAR));
  }

  /** What a wait can wait for. The wire form is the lower-case name. */
  private enum Until {
    PRESENT,
    ABSENT,
    ENABLED,
    TEXT,
    COUNT
  }

  private static final long WAIT_LOOK_EVERY_MS = 50;

  private Map<String, Object> locateOnce(
      Query query,
      int limit,
      @Nullable Until until,
      @Nullable String text,
      @Nullable Integer count,
      Deadline deadline)
      throws ToolException {
    return locateOnce(query, limit, until, text, count, deadline, new AtomicBoolean());
  }

  /**
   * Looks once for what a query matches.
   *
   * @param so set to whether what is waited for is so, as the same look found it.
   */
  private Map<String, Object> locateOnce(
      Query query,
      int limit,
      @Nullable Until until,
      @Nullable String text,
      @Nullable Integer count,
      Deadline deadline,
      AtomicBoolean so)
      throws ToolException {

    long began = System.nanoTime();

    return looking(
        deadline,
        () ->
            ask(
                deadline,
                () -> {
                  Snapshot snapshot = Snapshot.capture(refs, roots);
                  List<UiNode> matches = Locator.find(snapshot, refs, query);
                  List<UiNode> meant = Locator.selected(matches, query.nth());

                  so.set(
                      until != null && isSo(until, matches, meant, text, count, query.contains()));

                  // As many of the matches as were asked for, and as there is room for.
                  Room room = Room.forOneAnswer();
                  List<Map<String, Object>> described = new ArrayList<>();

                  for (UiNode match : meant) {
                    if (described.size() == limit) {
                      break;
                    }

                    Map<String, Object> one = Locator.describe(snapshot, match);

                    if (!room.take(one)) {
                      break;
                    }

                    described.add(one);
                  }

                  Map<String, Object> json = located(matches.size(), described);

                  if (room.isSpent()) {
                    json.put(Fields.TRUNCATED, true);
                  }

                  // Nothing matched: what nearly did, for a caller whose query no longer matches. A
                  // wait says it of its last looks only, since it is looked for anew each time, and
                  // never where nothing matching is what it waited for.
                  boolean lastLook = until == null || !so.get() && mayBeTheLast(began, deadline);

                  if (matches.isEmpty() && lastLook) {
                    List<Map<String, Object>> near = Locator.near(snapshot, refs, query);

                    if (!near.isEmpty()) {
                      json.put(Fields.NEAR, near);
                    }
                  }

                  return json;
                },
                () -> {
                  refuseRefs(query.window(), query.within());

                  // With nothing showing, nothing matches: which is what absent and a count of none
                  // wait for.
                  so.set(
                      until == Until.ABSENT
                          || until == Until.COUNT && Integer.valueOf(0).equals(count));

                  return located(0, List.of());
                }));
  }

  /**
   * Whether a look of a wait may be the last that is answered: whether, after the pause that
   * follows it, another look that takes as long as this one has would run past the wait's end.
   * Counted twice over, since the next look can take longer, and a look that is the last and was
   * not taken for it says nothing of what was near.
   */
  private static boolean mayBeTheLast(long beganNanos, Deadline deadline) {
    long tookMs = (System.nanoTime() - beganNanos) / 1_000_000;

    return deadline.remainingMs() <= 2 * (WAIT_LOOK_EVERY_MS + tookMs);
  }

  /** Whether what a wait waits for is so, of the matches of one look. */
  private static boolean isSo(
      Until until,
      List<UiNode> matches,
      List<UiNode> meant,
      @Nullable String text,
      @Nullable Integer count,
      boolean contains) {

    return switch (until) {
      case PRESENT -> !meant.isEmpty();
      case ABSENT -> meant.isEmpty();
      case ENABLED ->
          !meant.isEmpty() && meant.stream().allMatch(node -> node.component.isEnabled());
      case TEXT -> meant.size() == 1 && Texts.matches(text, meant.get(0).text, contains);
      case COUNT -> count != null && matches.size() == count;
    };
  }

  /**
   * One component with its ancestors as data, and, where asked, what stands beside it.
   *
   * @param arguments {@code ref} or {@code query}, {@code beside}, {@code timeout_ms}.
   * @return {@code {"node": {...}, "ancestors": [...]}}, the ancestors from the window inward, each
   *     a node without children or contents; with {@code beside}, what stands just before and just
   *     after it on its line, and just under it in its column, as {@link Beside} says it. All of
   *     one look.
   * @throws ToolException if the target is missing, ambiguous or not showing.
   */
  public Map<String, Object> describe(Arguments arguments) throws ToolException {
    Deadline deadline = deadline(arguments, Bounds.READ_TIMEOUT_MS);

    String ref = arguments.string(Fields.REF);
    Query query = optionalQuery(arguments);
    boolean beside = arguments.flag(Fields.BESIDE);

    requireOneOf(ref, query);

    return looking(
        deadline,
        () ->
            ask(
                deadline,
                () -> {
                  Snapshot snapshot = Snapshot.capture(refs, roots);
                  UiNode node = Locator.resolve(snapshot, refs, ref, query);

                  Map<String, Object> json = new LinkedHashMap<>();
                  json.put(Fields.NODE, node.describe());
                  json.put(
                      Fields.ANCESTORS,
                      snapshot.ancestors(node).stream().map(UiNode::describe).toList());

                  if (beside) {
                    Set<Component> places =
                        query != null ? Locator.within(snapshot, refs, query) : Set.of();

                    json.put(Fields.BESIDE, Beside.of(snapshot, node, places));
                  }

                  return json;
                },
                () -> {
                  throw noTarget(ref);
                }));
  }

  /**
   * Clicks, double-clicks, types, presses a key, or selects. An action that was done is answered
   * after the event thread has painted what it changed: see {@link PaintTurn}.
   *
   * @param arguments as the {@code perform} tool's schema describes them.
   * @return the action, its target, the item addressed within it with its own bounds, and the
   *     method used.
   * @throws ToolException if the target can't be found or acted on, or {@code timeout_ms} runs out.
   */
  public Map<String, Object> perform(Arguments arguments) throws ToolException {
    Deadline deadline = deadline(arguments, Bounds.TIMEOUT_MS);

    performer.check(arguments);

    String ref = arguments.string(Fields.REF);

    return serialized(
        deadline,
        () -> {
          if (nothingToAsk()) {
            throw noTarget(ref);
          }

          Map<String, Object> done;

          try {
            done = performer.perform(arguments, deadline);
          } catch (ToolException e) {
            throw e.isNothingShowing() ? noTarget(ref) : e;
          }

          letItPaint(deadline);

          return done;
        });
  }

  /**
   * Gives the event thread the turn that paints what a call did, before the call is answered,
   * within what is left of its time; unless nothing is showing any longer, where there is nothing
   * to paint and no event thread to start. It never fails: the call has done what it was asked, and
   * nothing the turn meets replaces the answer that says so.
   */
  private void letItPaint(Deadline deadline) {
    try {
      if (!nothingToAsk()) {
        PaintTurn.give(deadline);
      }
    } catch (RuntimeException | Error e) {
      // The answer leaves without its turn, as it does where the turn is not taken in time.
    }
  }

  /** Has the pause between two looks for a tree node take another time, for a test. */
  void pauseBetweenLooks(Performer.Pause pause) {
    performer.pauseBetweenLooks(pause);
  }

  /**
   * Waits for the UI to go quiet.
   *
   * @param arguments {@code timeout_ms}, {@code quiet_ms}.
   * @return {@code {"settled": true, ...}}.
   * @throws ToolException {@code timeout} if the UI kept changing; {@code invalid_argument} if the
   *     timeout leaves no room for two reads a pause apart.
   */
  public Map<String, Object> settle(Arguments arguments) throws ToolException {
    int timeoutMs = arguments.integer(Fields.TIMEOUT_MS, Bounds.TIMEOUT_MS);
    int quietMs = arguments.integer(Fields.QUIET_MS, Bounds.QUIET_MS);

    if (timeoutMs < quietMs + Bounds.SETTLE_MARGIN_MS) {
      throw new ToolException(
          Code.INVALID_ARGUMENT,
          "timeout_ms ("
              + timeoutMs
              + ") must be at least quiet_ms ("
              + quietMs
              + ") plus "
              + Bounds.SETTLE_MARGIN_MS
              + ": two reads a pause apart could not fit in less");
    }

    Deadline deadline = Deadline.in(timeoutMs);
    long start = System.nanoTime();

    return looking(
        deadline,
        () -> nothingToAsk() ? Settler.settled(start, 0) : settler.settle(quietMs, deadline));
  }

  /**
   * A component's value: its text, its selection, a table cell, a tree node.
   *
   * @param arguments as the {@code read} tool's schema describes them.
   * @return the target and its value.
   * @throws ToolException if the target or the item addressed within it can't be found.
   */
  public Map<String, Object> read(Arguments arguments) throws ToolException {
    Deadline deadline = deadline(arguments, Bounds.READ_TIMEOUT_MS);

    String ref = arguments.string(Fields.REF);
    Query query = optionalQuery(arguments);
    ItemSelector selector = ItemSelector.from(arguments);
    Reader.Page page = Reader.Page.from(arguments);

    requireOneOf(ref, query);

    return looking(
        deadline,
        () ->
            ask(
                deadline,
                () -> {
                  UiNode node = target(ref, query);
                  Map<String, Object> read = Reader.read(node, selector, page);

                  // What shows of the target, as an action's result says it: to mark what was read.
                  Rectangle showing =
                      Screenshots.visibleOnScreen(
                          node, new Rectangle(node.component.getSize()), roots.display());

                  if (showing != null && read.get(Fields.TARGET) instanceof Map<?, ?>) {
                    @SuppressWarnings("unchecked")
                    Map<String, Object> target = (Map<String, Object>) read.get(Fields.TARGET);

                    target.put(
                        Fields.SHOWING,
                        List.of(showing.x, showing.y, showing.width, showing.height));
                  }

                  // And of the one item it read, where there is one: where it lies now, cut to what
                  // shows. Nothing is scrolled to find out, so an item out of view has none.
                  Rectangle place = Reader.placeOf(node, selector, read);
                  Rectangle item =
                      place != null
                          ? Screenshots.visibleOnScreen(node, place, roots.display())
                          : null;

                  if (item != null) {
                    read.put(
                        Fields.ITEM,
                        Map.of(Fields.BOUNDS, List.of(item.x, item.y, item.width, item.height)));
                  }

                  return read;
                },
                () -> {
                  throw noTarget(ref);
                }));
  }

  /**
   * A PNG of one component, or of the whole display when no component is given.
   *
   * @param arguments {@code ref} or {@code query} or neither, {@code scale}, {@code method}, {@code
   *     timeout_ms}.
   * @return the image and where its pixels came from.
   * @throws ToolException if the target can't be found, the display can't be captured, or the image
   *     would be larger than a screenshot may be.
   */
  public Screenshot screenshot(Arguments arguments) throws ToolException {
    return screenshot(arguments, deadline(arguments, Bounds.READ_TIMEOUT_MS));
  }

  /**
   * Takes a screenshot once no other picture is in hand, and keeps it in hand until the caller says
   * it has been taken. The wait for the last picture counts against the call's {@code timeout_ms},
   * like every other wait.
   *
   * @param pictures lets one picture be in hand at a time.
   * @return the image, whose {@link Screenshot#taken()} the caller runs when it is done with it.
   * @throws ToolException as {@link #screenshot(Arguments)}, and {@code edt_timeout} if the last
   *     picture had still not been taken when this call's time was up.
   */
  public Screenshot screenshot(Arguments arguments, Pictures pictures) throws ToolException {
    Deadline deadline = deadline(arguments, Bounds.READ_TIMEOUT_MS);

    Pictures.Turn turn = pictures.await(deadline);

    try {
      Screenshot screenshot = screenshot(arguments, deadline);

      return new Screenshot(screenshot.description(), screenshot.png(), turn::giveBack);
    } catch (ToolException | RuntimeException | Error e) {
      // No picture came of it, so there is none to wait behind.
      turn.giveBack();

      throw e;
    }
  }

  private Screenshot screenshot(Arguments arguments, Deadline deadline) throws ToolException {

    String ref = arguments.string(Fields.REF);
    Query query = optionalQuery(arguments);
    double scale = arguments.number(Fields.SCALE, Bounds.SCALE);
    CaptureMethod method = arguments.choice(Fields.METHOD, CaptureMethod.class, CaptureMethod.AUTO);
    Rectangle region = arguments.rectangle(Fields.REGION);
    Integer matches = arguments.optionalInteger(Fields.MATCHES, Bounds.EXPECTED_MATCHES);

    boolean wholeDisplay = ref == null && query == null;

    if (matches != null && query == null) {
      throw new ToolException(
          Code.INVALID_ARGUMENT,
          "matches says how many components a query is to match, and goes with a query: a ref is"
              + " one component, and the whole display is none");
    }

    if (ref != null && query != null) {
      throw new ToolException(Code.INVALID_ARGUMENT, "give ref or query, not both");
    }

    if (wholeDisplay && method == CaptureMethod.COMPONENT) {
      throw new ToolException(
          Code.INVALID_ARGUMENT, "the whole display can only be captured with method robot");
    }

    if (region != null) {
      requireARegionOfAComponent(region, wholeDisplay, method, scale);
    }

    if (wholeDisplay || method == CaptureMethod.ROBOT) {
      // What a display shows is everything on it, and is the application's to show only if the
      // display
      // is its own.
      input.requireOwnDisplay(
          "A component paints itself, with a ref or a query and method component or auto,"
              + " and that reads no screen.");
    }

    return looking(
        deadline,
        () -> {
          if (wholeDisplay) {
            return captureScreen(Screenshots.display(), scale, deadline);
          }

          AtomicReference<@Nullable Integer> counted = new AtomicReference<>();

          Screenshot picture =
              method == CaptureMethod.ROBOT
                  ? captureScreen(
                      onDisplay(ref, query, matches, counted, deadline), scale, deadline)
                  : paint(ref, query, matches, counted, scale, region, deadline);

          // How many fit the query in the look that chose this one, as an action says it.
          if (counted.get() != null) {
            picture.description().put(Fields.MATCH_COUNT, counted.get());
          }

          return picture;
        });
  }

  /**
   * A region is of a component as it paints itself, pixel for pixel: it is asked for to be compared
   * with a later one, and neither a capture of the screen nor a shrunk picture can be.
   */
  private static void requireARegionOfAComponent(
      Rectangle region, boolean wholeDisplay, CaptureMethod method, double scale)
      throws ToolException {

    if (wholeDisplay) {
      throw new ToolException(
          Code.INVALID_ARGUMENT, "a region is of a component: give the component by ref or query");
    }

    if (method == CaptureMethod.ROBOT) {
      throw new ToolException(
          Code.INVALID_ARGUMENT,
          "a region is painted by the component itself and is no capture of the screen: leave the"
              + " method out, or give component");
    }

    if (scale != 1.0) {
      throw new ToolException(
          Code.INVALID_ARGUMENT,
          "a region is painted at scale 1: its pixels are what is compared, and a shrunk picture's"
              + " are another picture's");
    }

    if (region.width < 1 || region.height < 1) {
      throw new ToolException(Code.INVALID_ARGUMENT, "a region is at least 1 by 1");
    }
  }

  /**
   * Has a component paint itself. One turn of the event thread finds the component, measures it and
   * paints all of the picture, however many bands that takes: so the picture is of one moment, and
   * of the size the component had when it was painted. The size is checked in that turn, before
   * anything is allocated.
   */
  private Screenshot paint(
      @Nullable String ref,
      @Nullable Query query,
      @Nullable Integer matches,
      AtomicReference<@Nullable Integer> counted,
      double scale,
      @Nullable Rectangle region,
      Deadline deadline)
      throws ToolException {

    Screenshots.Painted painted =
        ask(
            deadline,
            () -> {
              Snapshot snapshot = Snapshot.capture(refs, roots);
              UiNode node = heldToItsCount(snapshot, ref, query, matches, counted);
              Rectangle bounds = node.boundsOnScreen();

              if (region != null) {
                return Screenshots.paint(
                    node.component, regionOf(snapshot, node, bounds, region), deadline);
              }

              Dimension size = Screenshots.sizeAt(bounds.width, bounds.height, scale);

              return Screenshots.paint(
                  node.component,
                  new Screenshots.Picture(bounds, size, scale, "component", "Component.paint()"),
                  deadline);
            },
            () -> {
              throw noTarget(ref);
            });

    // A picture of one band is encoded here, off the event thread. A larger one already is.
    Screenshot picture = Screenshots.finish(painted, deadline);

    BufferedImage whole = painted.band();

    if (region != null && whole != null) {
      // What a caller gives back to hold a later action to this picture. Of one band, which a
      // region kept
      // for comparing is: a larger one is not held whole, and so not hashed.
      picture.description().put(Fields.HASH, PictureHash.of(whole));
    }

    return picture;
  }

  /**
   * Finds a picture's target and holds it to the number of components its caller counted, as an
   * action is held: with another number the picture may not be of the component that was counted,
   * and none is painted.
   */
  private UiNode heldToItsCount(
      Snapshot snapshot,
      @Nullable String ref,
      @Nullable Query query,
      @Nullable Integer matches,
      AtomicReference<@Nullable Integer> counted)
      throws ToolException {

    UiNode node = Locator.resolve(snapshot, refs, ref, query);
    Integer count = query != null ? Locator.count(snapshot, refs, query) : null;

    if (matches != null && !matches.equals(count)) {
      throw new ToolException(
              Code.AMBIGUOUS,
              "the query matches "
                  + count
                  + " showing components and was to match "
                  + matches
                  + ", so the picture may not be of the component that was counted; none was"
                  + " taken")
          .with(Fields.MATCH_COUNT, count)
          .with(Fields.EXPECTED, matches)
          .with(Fields.PART, "target")
          .with(
              Fields.CANDIDATES, query != null ? Locator.candidates(snapshot, refs, query) : null);
    }

    counted.set(count);

    return node;
  }

  /**
   * The picture of a region of a component: the region cut to the component, at the component's own
   * scale. Refused where the picture could not be kept: see {@link
   * Screenshots#requireAPictureThatCanBeKept}.
   */
  private static Screenshots.Picture regionOf(
      Snapshot snapshot, UiNode node, Rectangle onScreen, Rectangle region) throws ToolException {

    Component component = node.component;
    Rectangle painted = region.intersection(new Rectangle(component.getSize()));

    if (painted.isEmpty()) {
      throw new ToolException(
          Code.INVALID_ARGUMENT,
          "the region is outside "
              + node
              + ", which is "
              + component.getWidth()
              + " by "
              + component.getHeight());
    }

    Screenshots.requireAPictureThatCanBeKept(snapshot, node, painted);

    return new Screenshots.Picture(
        new Rectangle(
            onScreen.x + painted.x, onScreen.y + painted.y, painted.width, painted.height),
        Screenshots.sizeAt(painted.width, painted.height, 1.0),
        1.0,
        "component",
        "Component.paint()",
        painted);
  }

  /**
   * The part of a component that is on the display, which is all a screen capture can show of it.
   */
  private Rectangle onDisplay(
      @Nullable String ref,
      @Nullable Query query,
      @Nullable Integer matches,
      AtomicReference<@Nullable Integer> counted,
      Deadline deadline)
      throws ToolException {

    Rectangle display = Screenshots.display();

    UiNode node =
        ask(
            deadline,
            () -> heldToItsCount(Snapshot.capture(refs, roots), ref, query, matches, counted),
            () -> {
              throw noTarget(ref);
            });

    Rectangle area =
        ask(
                deadline,
                node::boundsOnScreen,
                () -> {
                  throw noTarget(ref);
                })
            .intersection(display);

    if (area.isEmpty()) {
      throw new ToolException(Code.NOT_SHOWING, node + " is nowhere on the display");
    }

    return area;
  }

  /**
   * Captures an area of the screen, a strip at a time, each shrunk and encoded before the next is
   * captured.
   */
  private Screenshot captureScreen(Rectangle area, double scale, Deadline deadline)
      throws ToolException {
    Dimension size = Screenshots.sizeAt(area.width, area.height, scale);

    return Screenshots.encode(
        new Screenshots.Picture(area, size, scale, "robot", "Robot.createScreenCapture()"),
        Screenshots.bandRows(size, area),
        Screenshots.captured(input, area, size),
        deadline);
  }

  private UiNode target(@Nullable String ref, @Nullable Query query) throws ToolException {
    return Locator.resolve(Snapshot.capture(refs, roots), refs, ref, query);
  }

  /**
   * True when there is nothing to ask the event thread about: none is running, or nothing is
   * displayable. Then nothing is showing, and each tool has an answer to that which needs no event
   * thread.
   */
  private boolean nothingToAsk() {
    return !Edt.isRunning() || !roots.anyDisplayable();
  }

  /**
   * The moment by which a call must have answered, counted from now. Every wait in the call draws
   * on it.
   */
  private static Deadline deadline(Arguments arguments, Bounds.OfInteger bound)
      throws ToolException {
    return Deadline.in(arguments.integer(Fields.TIMEOUT_MS, bound));
  }

  /**
   * Asks the event thread a question, unless there is nothing to ask it about.
   *
   * @param whenNothingIsShowing the answer in that case, or the failure.
   */
  private <T extends @Nullable Object> T ask(
      Deadline deadline, Edt.Task<T> question, Edt.Task<T> whenNothingIsShowing)
      throws ToolException {

    if (nothingToAsk()) {
      return whenNothingIsShowing.run();
    }

    try {
      return Edt.call(question, deadline);
    } catch (ToolException e) {
      if (e.isNothingShowing()) {
        return whenNothingIsShowing.run();
      }

      throw e;
    }
  }

  /**
   * The failure of a tool that needs a target when nothing is showing: no ref is live and no query
   * matches.
   */
  private static ToolException noTarget(@Nullable String ref) {
    if (ref != null) {
      return new ToolException(Code.STALE_REF, "unknown ref, or its component is gone: " + ref);
    }

    return new ToolException(Code.NOT_FOUND, "no showing component matches: nothing is showing")
        .with(Fields.MATCH_COUNT, 0);
  }

  /**
   * With nothing showing, a scope that is a name matches nothing, and one written as a ref is
   * stale.
   */
  private static void refuseRefs(@Nullable String... scopes) throws ToolException {
    for (String scope : scopes) {
      if (scope != null && Refs.hasFormOfRef(scope)) {
        throw noTarget(scope);
      }
    }
  }

  private static Map<String, Object> located(int matchCount, List<Map<String, Object>> matches) {
    Map<String, Object> json = new LinkedHashMap<>();
    json.put(Fields.MATCH_COUNT, matchCount);
    json.put(Fields.MATCHES, matches);

    return json;
  }

  private static void requireOneOf(@Nullable String ref, @Nullable Query query)
      throws ToolException {
    if ((ref == null) == (query == null)) {
      throw new ToolException(Code.INVALID_ARGUMENT, "give exactly one of ref and query");
    }
  }

  private static Query requireQuery(Arguments arguments) throws ToolException {
    Query query = optionalQuery(arguments);

    if (query == null) {
      throw new ToolException(Code.INVALID_ARGUMENT, "query is required");
    }

    return query;
  }

  private static @Nullable Query optionalQuery(Arguments arguments) throws ToolException {
    Arguments query = arguments.object(Fields.QUERY);

    return query != null ? Query.from(query) : null;
  }

  /**
   * Runs a call of a tool that only looks, one call at a time.
   *
   * <p>When such a call runs out of time it does not say whether its work had started. That is for
   * the caller of an action, who must look before trying again: the action may still take effect. A
   * tool that changes nothing can simply be called again, and {@code started} would only invite a
   * caller to read something into it.
   */
  private <T> T looking(Deadline deadline, Edt.Task<T> operation) throws ToolException {
    try {
      return serialized(deadline, operation);
    } catch (ToolException e) {
      throw e.code() == Code.EDT_TIMEOUT ? e.without("started") : e;
    }
  }

  /** Runs one tool call at a time. The wait for its turn counts against the call's deadline. */
  private <T> T serialized(Deadline deadline, Edt.Task<T> operation) throws ToolException {
    try {
      if (!lock.tryLock(deadline.remainingMs(), TimeUnit.MILLISECONDS)) {
        throw new ToolException(
                Code.EDT_TIMEOUT,
                "another tool call was still running after "
                    + deadline.budgetMs()
                    + " ms, so this one never started")
            .with("started", false);
      }
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();

      throw new ToolException(Code.INTERNAL, "interrupted while waiting for another tool call");
    }

    return inApplicationsContext(operation);
  }

  /**
   * Runs an operation, holding the lock, with the application's class loader as the calling
   * thread's context class loader. A thread that AWT or the JDK starts from here inherits the
   * caller's, and it must never be the agent's.
   */
  private <T> T inApplicationsContext(Edt.Task<T> operation) throws ToolException {
    Thread thread = Thread.currentThread();
    ClassLoader own = thread.getContextClassLoader();

    try {
      thread.setContextClassLoader(Edt.applicationClassLoader());

      return operation.run();
    } finally {
      thread.setContextClassLoader(own);
      lock.unlock();
    }
  }
}
