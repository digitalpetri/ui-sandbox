package com.digitalpetri.swingagent.server;

import com.digitalpetri.mcp.json.Json;
import com.digitalpetri.swingagent.protocol.Tools;
import com.digitalpetri.swingagent.ui.Arguments;
import com.digitalpetri.swingagent.ui.Blocks;
import com.digitalpetri.swingagent.ui.Bounds;
import com.digitalpetri.swingagent.ui.Pictures;
import com.digitalpetri.swingagent.ui.Screenshot;
import com.digitalpetri.swingagent.ui.SwingDriver;
import com.digitalpetri.swingagent.ui.ToolException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.jspecify.annotations.Nullable;

/**
 * The seven built-in MCP tools.
 *
 * <p>Each returns one JSON object as text. A failure is the same shape with {@code isError} set:
 * {@code {"error": {"code": "ambiguous", "message": "...", ...}}}. Arguments that break a tool's
 * schema are such a failure too, with the code {@code invalid_argument}, so that a caller meets one
 * shape of failure whoever found the fault.
 */
public final class SwingTools {

  /**
   * The answer of last resort, made ahead of need: a call that ran the JVM out of memory still gets
   * one.
   */
  private static final Outcome NO_ROOM_TO_SAY =
      new Outcome(
          "{\"error\":{\"code\":\"internal\",\"message\":\"the tool failed, and the application had"
              + " no memory left to say how\"}}",
          true,
          null);

  private final List<Tool> tools;

  /**
   * How long the JSON of a plugin's answer may be: what the agent's own largest answers come to.
   */
  static final int MAX_PLUGIN_ANSWER_CHARS = 2 * Bounds.ANSWER_MAX_CHARS;

  /** A tool's work: arguments in, an answer out. */
  @FunctionalInterface
  public interface Operation {
    Answer run(Arguments arguments) throws ToolException;
  }

  /**
   * What a tool returns.
   *
   * @param body the JSON object that is the tool's result.
   * @param png a picture that goes with it; null for every tool but {@code screenshot}.
   * @param taken to be run once the answer has been sent, or could not be: it lets the next picture
   *     be made.
   */
  public record Answer(Map<String, Object> body, @Nullable Blocks png, Runnable taken) {

    /** An answer that nothing waits behind. */
    public Answer(Map<String, Object> body, @Nullable Blocks png) {
      this(body, png, () -> {});
    }
  }

  /**
   * A tool as a client sees it, and the work behind it.
   *
   * @param inputSchema the schema of its arguments, which every call is checked against before the
   *     tool runs.
   * @param readOnly whether the tool leaves the application as it found it.
   * @param checked whether a call's arguments are checked against the schema before the tool runs.
   *     A plugin's tool checks its own: the agent publishes its schema and knows no more of it.
   * @param forFixtures whether the tool is for fixtures alone, as one that may change the
   *     application's state is. Such a tool is there only for a caller that says it knows a tool's
   *     audience: see {@link PluginPoint#AUDIENCE_KEY}. To any other it is neither listed nor found
   *     by its name.
   */
  public record Tool(
      String name,
      String description,
      Map<String, Object> inputSchema,
      boolean readOnly,
      boolean checked,
      boolean forFixtures,
      Operation work) {

    /**
     * A tool of the agent's own, whose arguments are checked against its schema before it runs. It
     * is for every caller.
     */
    Tool(
        String name,
        String description,
        Map<String, Object> inputSchema,
        boolean readOnly,
        Operation work) {
      this(name, description, inputSchema, readOnly, true, false, work);
    }

    /** Whether the tool is there for a caller. */
    public boolean isFor(boolean aCallerThatKnowsAudiences) {
      return aCallerThatKnowsAudiences || !forFixtures;
    }
  }

  /**
   * What became of a call, ready to be sent.
   *
   * @param text the tool's result, or its failure, as JSON text.
   * @param isError whether it is a failure.
   * @param png a picture to send with it, or null.
   * @param taken to be run once the outcome has been sent, or could not be. Whoever has an outcome
   *     runs it, whatever becomes of the outcome: until then no other picture is made.
   */
  record Outcome(String text, boolean isError, @Nullable Blocks png, Runnable taken) {

    /** An outcome that nothing waits behind. */
    Outcome(String text, boolean isError, @Nullable Blocks png) {
      this(text, isError, png, () -> {});
    }
  }

  /** One picture is in hand at a time, across every caller. */
  private final Pictures pictures = new Pictures();

  /** The names of the agent's own tools, which no plugin's tool may take. */
  static final List<String> BUILT_IN = Tools.BUILT_IN;

  /** The tools of plugins, which arrive while the application runs. */
  private final PluginPoint plugins;

  SwingTools(SwingDriver driver) {
    this(driver, PluginPoint.absent(null));
  }

  SwingTools(SwingDriver driver, PluginPoint plugins) {
    this.plugins = plugins;
    this.tools =
        List.of(
            new Tool(
                Tools.OBSERVE,
                """
                Returns a pruned tree of the showing windows, of one window, or of the subtree under one \
                component. Each node has a ref, a role, and where present: name (Component.getName), text \
                (for a plugin-described component, only the letters it paints), state (what a plugin says \
                a painted component shows besides its text, such as a color), accessibleName (left out \
                when it repeats text), label (an adjacent label, for inputs nothing names), tooltip (left \
                out when it repeats text or accessibleName). bounds are [x, y, width, height] on screen. \
                Flags appear only when they are not the default: enabled false, selected, editable false, \
                focused, active, modal. Trees, tables, lists and tab strips list their rows. Layout-only \
                containers are left out, and so are invisible components. A node with role custom is one \
                the agent can't see into. Refs stay valid for as long as their component lives. If window \
                or root names nothing that is showing, the result has no trees and lists the showing \
                windows under showing.\
                """,
                Schemas.OBSERVE,
                true,
                arguments -> new Answer(driver.observe(arguments), null)),
            new Tool(
                Tools.LOCATE,
                """
                Finds components by query: name, role plus label, text, or state, optionally within a window or \
                under a named ancestor. Returns matchCount and every match, each with its ancestors under \
                in, printed for a reader. It never picks one for you: with nth in the query it returns that \
                one match, and matchCount still counts them all. A window or ancestor that isn't showing \
                matches nothing, which is matchCount 0 and not an error. With until it waits, in the one call \
                and within timeout_ms, for the matches to be present, absent, enabled, to show a text, or \
                to be so many; a wait that runs out answers timeout with what it last saw. Where nothing \
                matches, near lists up to five components that fit but for one thing, each with why. They \
                are help for a query that has drifted and never matches: nothing acts on them.\
                """,
                Schemas.LOCATE,
                true,
                arguments -> new Answer(driver.locate(arguments), null)),
            new Tool(
                Tools.DESCRIBE,
                """
                Returns one component, given by ref or by query, as node, and its ancestors as data under \
                ancestors: from the window inward, each a node without children or contents. Use it to \
                learn what a component sits inside, such as the named panel that tells it apart. With \
                beside, also what stands just before and just after it on its line, and just under it \
                in its column.\
                """,
                Schemas.DESCRIBE,
                true,
                arguments -> new Answer(driver.describe(arguments), null)),
            new Tool(
                Tools.PERFORM,
                """
                Acts on one component, given by ref or by a query that matches exactly one or says which \
                with nth. Actions: click, double_click, type, press_key, select, hover, scroll, drag, close. hover \
                leaves the pointer over the target and reports the tooltip that comes up. scroll turns the \
                wheel over the target, direction and amount, and reports what the scroll pane shows after. \
                drag presses on the target and lets go on another, given in to, on an item of it or at a \
                point in it, and reports where it was dropped. close sends a window what its close button \
                sends. select chooses a list \
                item, combo item, tab, tree path or table cell through the component's model, and fires a \
                menu item by its path. To click an item instead, give click the same path, row, item or \
                index. A table row is given by position or, better, by the text a key column shows in it. \
                An argument that does not apply to the action is refused. Fails with a typed error if the \
                target is missing (not_found, stale_ref), ambiguous, disabled, not_showing, obscured, or \
                blocked_by_modal. With matches, the query must match that many components in the turn \
                that acts, or nothing is done; with itemCount, the target must have that many rows or \
                items. A failure after the target was found carries target, what it was aimed \
                at. The result names the method used: component, events or robot. Where an \
                item was addressed, item says which it resolved to and carries its own bounds on screen. \
                target.showing is the part of the target that is on screen, which for a component in a \
                scroll pane is less than its bounds. \
                timeout_ms bounds the whole call; if it runs out the error is edt_timeout, and started \
                says whether the action had begun and may still take effect. If the action opened a modal \
                dialog, the result lists it under blockedBy.\
                """,
                Schemas.PERFORM,
                false,
                arguments -> new Answer(driver.perform(arguments), null)),
            new Tool(
                Tools.SETTLE,
                """
                Waits until the UI is quiet: the event queue is empty and the tree is unchanged across two \
                reads quiet_ms apart. Fails with timeout, naming what was still changing and how long it \
                waited. timeout_ms must be at least quiet_ms plus 100. Work that has not reached the event \
                thread yet is invisible to it.\
                """,
                Schemas.SETTLE,
                true,
                arguments -> new Answer(driver.settle(arguments), null)),
            new Tool(
                Tools.READ,
                """
                Reads one component's value in full: a text component's text, a toggle's state, a list's or \
                combo box's items and selection, a tree's selected paths or one node's children, a page of \
                table rows or one cell, the items of a menu without opening it. A table row is given by \
                position or by the text a key column shows in it. A password field reports only its \
                length. A text longer than 100,000 characters is read a page at a time, from offset, and \
                says its length and whether more follows. target.showing is the part of the target that \
                is on screen and, where one item was read, item.bounds the part of that item; nothing is \
                scrolled to find out, so an item out of view has none.\
                """,
                Schemas.READ,
                true,
                arguments -> new Answer(driver.read(arguments), null)),
            new Tool(
                Tools.SCREENSHOT,
                """
                Returns a PNG of one component, usually a window, or of the whole display when no component is \
                given. By default a component paints itself, which needs no screen-capture permission but omits \
                window decorations and anything a native peer draws; the display is captured with java.awt.Robot, \
                which shows everything on it and is refused with robot_unavailable unless the application's \
                launcher has said that the display is the application's own. \
                An image holds at most 32 million pixels after scaling and is at most 4 MiB as a PNG; a larger \
                one is refused, and the error names a scale that fits. Like every tool it takes timeout_ms, \
                which bounds the whole call.\
                """,
                Schemas.SCREENSHOT,
                true,
                arguments -> {
                  Screenshot screenshot = driver.screenshot(arguments, pictures);

                  return new Answer(screenshot.description(), screenshot.png(), screenshot.taken());
                }));
  }

  /**
   * The tools as a caller that says nothing of a tool's audience is listed them, in the order they
   * are listed in.
   */
  List<Tool> all() {
    return all(false);
  }

  /**
   * The tools a caller is listed, in the order they are listed in.
   *
   * @param forFixturesToo whether the caller said that it knows a tool's audience. Only then are
   *     the tools that are for fixtures alone among them.
   */
  List<Tool> all(boolean forFixturesToo) {
    List<Tool> all = new ArrayList<>(tools);

    for (Tool added : plugins.tools()) {
      if (added.isFor(forFixturesToo)) {
        all.add(added);
      }
    }

    return all;
  }

  /** The plugin point: what discovery says of plugins, and the revision of the tool list. */
  PluginPoint plugins() {
    return plugins;
  }

  /**
   * The tool with a name, for a caller that says nothing of a tool's audience; or null if there is
   * none for it.
   */
  @Nullable Tool named(String name) {
    return named(name, false);
  }

  /**
   * The tool with a name, or null if there is none for this caller. The agent's own are looked
   * through first.
   *
   * @param forFixturesToo whether the caller said that it knows a tool's audience. To any other, a
   *     tool that is for fixtures alone is not there: it is told what it is told of a name that no
   *     tool has.
   */
  @Nullable Tool named(String name, boolean forFixturesToo) {
    for (Tool tool : tools) {
      if (tool.name().equals(name)) {
        return tool;
      }
    }

    for (Tool tool : plugins.tools()) {
      if (tool.name().equals(name)) {
        return tool.isFor(forFixturesToo) ? tool : null;
      }
    }

    return null;
  }

  /**
   * Calls a tool. Whatever happens, there is an outcome: the tool's result, its typed failure, or
   * an {@code internal} failure for anything that was thrown and no tool means to throw, an {@link
   * Error} included.
   *
   * @param arguments the call's arguments as parsed JSON.
   */
  Outcome call(Tool tool, Map<String, Object> arguments) {
    try {
      String wrong = tool.checked() ? SchemaCheck.violation(tool.inputSchema(), arguments) : null;

      if (wrong != null) {
        return failure(new ToolException(ToolException.Code.INVALID_ARGUMENT, wrong));
      }

      Answer answer = tool.work().run(new Arguments(arguments));

      try {
        String text = Json.write(answer.body());

        if (!tool.checked() && text.length() > MAX_PLUGIN_ANSWER_CHARS) {
          // The agent's own tools bound what they answer as they build it. A plugin's is bounded
          // here.
          return failure(
              new ToolException(
                  ToolException.Code.INTERNAL,
                  "the plugin's tool "
                      + tool.name()
                      + " answered "
                      + text.length()
                      + " characters of JSON; an answer holds at most "
                      + MAX_PLUGIN_ANSWER_CHARS));
        }

        return new Outcome(text, false, answer.png(), answer.taken());
      } catch (Throwable thrown) {
        // The answer is not going anywhere, so nobody need wait for it to be taken.
        answer.taken().run();

        throw thrown;
      }
    } catch (ToolException e) {
      return failure(e);
    } catch (Throwable thrown) {
      return unexpected(thrown);
    }
  }

  private static Outcome failure(ToolException e) {
    return new Outcome(Json.write(e.toJson()), true, null);
  }

  /**
   * The outcome of a call in which something was thrown that no tool means to throw.
   *
   * <p>Every call is answered. Thrown on from here, an error would end the thread that carries the
   * call, and its caller would wait for an answer that never comes.
   */
  private static Outcome unexpected(Throwable thrown) {
    try {
      return failure(ToolException.internal(thrown));
    } catch (Throwable again) {
      // No room even to say what went wrong. This answer was made when there was.
      return NO_ROOM_TO_SAY;
    }
  }
}
