package com.digitalpetri.swingagent.plugin;

import java.awt.Component;
import org.jspecify.annotations.Nullable;

/**
 * Says of the components of one class what the agent can't read from them.
 *
 * <p>The agent reads a component's text, label and role from Swing. That fails for a component that
 * paints what it shows: the agent sees a rectangle with the role {@code custom}, and a caller can
 * only click it at a point. A describer says what is painted there. What it says goes into the
 * component's node, where the agent's query finds it by text, by state, by label or by role, and
 * where its tools act on an item by the item's text. So a caller can name "the tab named Trends"
 * where it would otherwise name a point.
 *
 * <p><b>It is asked often, on the event thread</b>: once for each showing component of its class,
 * every time the agent looks at the UI, which is at least once in every call of a tool. So it reads
 * what the component has to hand and returns. It does not wait, load, lay out, or change anything.
 * The agent times every call:
 *
 * <ul>
 *   <li>a call that takes over 50 ms is counted, and the agent's answer to {@code server/discover}
 *       says how many there were and how long the slowest took;
 *   <li>a describer is switched off, for as long as the JVM lives, when one call takes over a
 *       second, when its calls within one look at the UI take over two seconds together, or when a
 *       call of it is still running at the moment a caller of the agent's runs out of time. Its
 *       components are then reported as the agent alone sees them, and each says that its describer
 *       is off.
 * </ul>
 *
 * <p>A describer that throws is not switched off. The component it threw for is reported as the
 * agent alone sees it, with the failure.
 *
 * @param <C> the class of the components it speaks for.
 */
public interface ComponentDescriber<C extends Component> {

  /**
   * The class of the components this describer speaks for, subclasses included. The agent tests a
   * component against it and asks {@link #describe} only for instances, so a plugin's code runs for
   * no other component. Where two describers' classes both fit a component, the more specific class
   * is asked.
   */
  Class<C> type();

  /**
   * What the component is, at this moment.
   *
   * <p>It is also asked of a component that a renderer hands out to draw one cell of a table, a
   * list or a tree, set up as the renderer set it up for that cell. There only {@link
   * Description#masked()} and {@link Description#text()} are used.
   *
   * @param component a component of {@link #type()}.
   * @return the description, or null to say nothing of this component.
   */
  @Nullable Description describe(C component);
}
