package com.digitalpetri.swingagent.plugin;

import java.util.List;

/**
 * A plugin: what one application layer tells the agent about its components, and the tools it adds.
 *
 * <p>The agent asks each of these methods once, when it takes the plugin in, on a thread of its own
 * that is not the event thread. A plugin that breaks a rule stated here is refused whole: none of
 * its tools is served and none of its describers is asked, and the agent says why on standard error
 * and in its answer to {@code server/discover}.
 */
public interface AgentPlugin {

  /**
   * The plugin's name, which begins the name of each of its tools: a lower-case letter, then
   * lower-case letters, digits and underscores, 32 characters at most. Two plugins can't have one
   * id.
   */
  String id();

  /**
   * The plugin's version, in whatever form its author keeps one. The agent reports it beside the
   * id, so that a client can tell which plugin it is speaking to. At most 64 characters are
   * reported.
   */
  default String version() {
    return "";
  }

  /**
   * The tools the plugin adds for every caller. With those of {@link #toolsForFixtures} they are 64
   * at most.
   *
   * <p>Whatever this method gives, an agent that does not know of tools for fixtures alone serves
   * to every caller. An {@link AgentTool.ForFixtures} is no {@link AgentTool}, so the compiler lets
   * none be given here, and a plugin that puts one here by an unchecked cast is refused whole.
   *
   * @param context what the agent offers a tool: a ref's component, a component's ref, and a
   *     bounded turn of the event thread. A tool keeps it for as long as it lives.
   */
  default List<AgentTool> tools(AgentContext context) {
    return List.of();
  }

  /**
   * The tools the plugin adds for fixtures alone: they may act, and the agent offers them only to a
   * client that declares the audience extension. See {@link AgentTool.ForFixtures}.
   *
   * <p>They are asked for here, and not among {@link #tools}, so that an agent from before this
   * method serves none of them: such an agent does not ask, whichever plugin API it meets.
   *
   * @param context as for {@link #tools}.
   */
  default List<AgentTool.ForFixtures> toolsForFixtures(AgentContext context) {
    return List.of();
  }

  /**
   * What the plugin says of components, 256 describers at most. No two describers, of this plugin
   * or of any other, may speak for the same class.
   */
  default List<ComponentDescriber<?>> describers() {
    return List.of();
  }
}
