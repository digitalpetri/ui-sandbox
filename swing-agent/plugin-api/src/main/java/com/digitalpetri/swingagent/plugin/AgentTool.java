package com.digitalpetri.swingagent.plugin;

import java.util.Map;

/**
 * A tool a plugin adds to the agent's endpoint. It is for what the UI does not show: the state
 * behind a picture, something the application knows and paints nowhere.
 *
 * <p><b>A tool says who it is for by the interface it implements.</b> One that implements this
 * interface is for every caller, and a model may be behind any of them. Such a tool is for looking.
 * What a caller is to act on belongs in a {@link ComponentDescriber}, which puts it into a node:
 * the agent's own tools then act on it through the UI, where what was done shows.
 *
 * <p>A tool that acts implements {@link ForFixtures}: the agent offers it only to a client that
 * declares the audience extension. That interface is no kind of this one, and the compiler takes no
 * class that implements both. A plugin gives such tools apart from its others, through {@link
 * AgentPlugin#toolsForFixtures}.
 */
public interface AgentTool {

  /**
   * The tool's name within its plugin: a lower-case letter, then lower-case letters, digits and
   * underscores, 32 characters at most. It is served as the plugin's id, an underscore, and this.
   */
  String name();

  /** What the tool does, for whoever chooses among the tools. At most 4,000 characters. */
  String description();

  /**
   * The JSON Schema of the tool's arguments, as maps, lists and scalars. Its {@code type} is {@code
   * object}. The agent publishes it and does not check a call against it: the tool is given the
   * arguments as they came, and refuses what it can't use with {@link AgentToolException}.
   */
  Map<String, Object> inputSchema();

  /** Whether the tool leaves the application as it found it. */
  boolean readOnly();

  /**
   * How long a call of this tool may take, in milliseconds. The agent answers the caller when this
   * has passed, whether or not the tool has returned. At most 120,000.
   */
  default long timeoutMillis() {
    return 5_000;
  }

  /**
   * Carries the tool out.
   *
   * <p>It runs on a thread of the agent's that is not the event thread, one call at a time with
   * every other tool of the agent's. Whatever touches a component goes to the event thread through
   * {@link AgentContext#onEventThread}, which is bounded. A tool that calls {@code
   * SwingUtilities.invokeAndWait} itself can wait for ever behind a modal dialog.
   *
   * @param arguments the call's arguments: maps, lists, strings, numbers, booleans and nulls.
   * @return the result, a JSON object of the same kinds of value. It is at most about a million
   *     characters as JSON.
   * @throws AgentToolException if the tool can't do what it was asked.
   */
  Map<String, Object> call(Map<String, Object> arguments) throws AgentToolException;

  /**
   * A tool for fixtures alone: one that may change the application's state. The agent offers it
   * only to a client that declares the audience extension. No other client is listed it, and none
   * can have it carried out.
   *
   * <p><b>What it may do that a tool for looking may not: act.</b> It may change what the
   * application holds, start something in it, or run an operation the UI hides. That is for a
   * client that puts the application into a known state, or checks the state it is in, by a call it
   * states itself, with its arguments. A client that hands every tool it is listed to a model gets
   * none: the same call from there would change the application behind its UI, where nothing shows
   * what was done.
   *
   * <p><b>What a plugin must not hold, it still must not</b>: a locator, a sequence of clicks, or
   * anything else that whoever calls the agent would want to change. What such a tool is to do
   * comes with the call, as its arguments.
   *
   * <p><b>What holds for every tool holds for this one.</b>
   *
   * <ul>
   *   <li>One call at a time, with every other tool of the agent's: it waits its turn, and they
   *       wait for it.
   *   <li>Its time is {@link #timeoutMillis()}, 120,000 ms at most. The agent answers the caller
   *       when that has passed. It can't stop a plugin's code, so the tool keeps its turn until it
   *       returns, and until then no other call is carried out. A tool that starts something long
   *       returns at once and is asked again for what became of it.
   *   <li>It runs on a thread of the agent's that is not the event thread. Whatever touches a
   *       component goes there through {@link AgentContext#onEventThread}, which is bounded.
   *   <li>The agent does not check a call against {@link #inputSchema()}, and holds a result to
   *       what an answer may be.
   * </ul>
   *
   * <p><b>Its answer waits for the paint.</b> Where it returns, the agent gives the application's
   * event thread one more turn, which paints what is waiting to be painted and has it sent to the
   * display, before the caller is answered: so a picture of the display taken as the answer comes
   * in shows what the tool did. The turn is given again where events wait behind it, three times at
   * most, all within the tool's time and 250 ms at most, and where the event thread does not take
   * it in that time the answer leaves without it. Where it throws, the answer leaves at once. Every
   * tool of this kind is answered so, one that only reads included.
   *
   * <p><b>How it is kept from every other caller.</b> The agent lists the tool, and carries it out,
   * only for a client that says in its request that it knows a tool can be for some callers alone.
   * Such a client keeps the tool from whoever it is not for. To any other client there is no such
   * tool: it is in no list, and a call of it is answered as a call of a tool there is not.
   *
   * <p><b>It is no {@link AgentTool}, and nothing that is both compiles.</b> A plugin gives such a
   * tool through {@link AgentPlugin#toolsForFixtures}, and the compiler lets it give one nowhere
   * else: {@link AgentPlugin#tools} takes an {@code AgentTool}, which this is not. So the methods
   * of a tool are stated here again, each as {@code AgentTool} has it but for one: {@link
   * #timeoutMillis()} gives an {@code int} where {@code AgentTool}'s gives a {@code long}, and a
   * class that implemented both interfaces would have to give both. The compiler takes no such
   * class. The JVM does: classes compiled apart, against different versions of one another, can
   * make one.
   *
   * <p>This is what keeps such a tool from an agent that does not know the kind. An agent from
   * before {@code toolsForFixtures} does not ask for it, and serves whatever {@code tools} gives to
   * every caller. A plugin whose sources were compiled together has no tool for fixtures there. One
   * put there by an unchecked cast is no {@code AgentTool} when that agent takes it out of the
   * list, and the agent refuses the plugin whole.
   */
  interface ForFixtures {

    /** The tool's name within its plugin, as {@link AgentTool#name()}. */
    String name();

    /** What the tool does, as {@link AgentTool#description()}. */
    String description();

    /** The JSON Schema of the tool's arguments, as {@link AgentTool#inputSchema()}. */
    Map<String, Object> inputSchema();

    /** Whether a call leaves the application as it found it, as {@link AgentTool#readOnly()}. */
    boolean readOnly();

    /**
     * How long a call of this tool may take, in milliseconds, as {@link AgentTool#timeoutMillis()}:
     * at most 120,000.
     *
     * <p>An {@code int}, where that one is a {@code long}, on purpose: with two return types for
     * one method, the compiler takes no class that implements both interfaces.
     */
    default int timeoutMillis() {
      return 5_000;
    }

    /**
     * Carries the tool out, as {@link AgentTool#call}: on a thread of the agent's that is not the
     * event thread, one call at a time with every other tool.
     *
     * @param arguments the call's arguments: maps, lists, strings, numbers, booleans and nulls.
     * @return the result, a JSON object of the same kinds of value.
     * @throws AgentToolException if the tool can't do what it was asked.
     */
    Map<String, Object> call(Map<String, Object> arguments) throws AgentToolException;
  }
}
