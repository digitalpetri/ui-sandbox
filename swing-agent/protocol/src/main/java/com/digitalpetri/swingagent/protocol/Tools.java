package com.digitalpetri.swingagent.protocol;

import java.util.List;

/**
 * The names of the agent's own tools, as it lists them and as its clients call them. A plugin's
 * tool is served under the plugin's id and its own name: see {@link #servedAs}.
 */
public final class Tools {

  /** Looks at one window, or under one node: its components, each with a ref. */
  public static final String OBSERVE = "observe";

  /** Finds the components a query names, and can wait until what it names is so. */
  public static final String LOCATE = "locate";

  /** Says what one component is: its role, its texts, its state and where it is. */
  public static final String DESCRIBE = "describe";

  /** Acts on a component or an item inside one: a click, a selection, typed text, a drag. */
  public static final String PERFORM = "perform";

  /** Waits for the application to come to rest. */
  public static final String SETTLE = "settle";

  /** Reads a component's value: a text, a tree's nodes, a table's rows. */
  public static final String READ = "read";

  /** A picture of the display, a window or one component. */
  public static final String SCREENSHOT = "screenshot";

  /**
   * Every tool of the agent's own, in the order it lists them. No plugin's tool may take a name.
   */
  public static final List<String> BUILT_IN =
      List.of(OBSERVE, LOCATE, DESCRIBE, PERFORM, SETTLE, READ, SCREENSHOT);

  private Tools() {}

  /**
   * The name a plugin's tool is served under: the plugin's id, an underscore, and the tool's own
   * name, as {@code sample_valve}. The agent serves every plugin's tools so.
   */
  public static String servedAs(String plugin, String tool) {
    return plugin + "_" + tool;
  }
}
