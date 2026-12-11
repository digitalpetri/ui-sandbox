/**
 * What a plugin for the Swing agent is written against.
 *
 * <p>The agent is generic: it knows Swing and nothing of any application. A plugin is the place for
 * what only the application knows. It is code that links against the application's classes, runs in
 * the application's JVM, and tells the agent two kinds of thing:
 *
 * <ul>
 *   <li><b>What a component is</b>, where the agent can't read it from the component: the text it
 *       paints, what it shows besides, such as a color, the label it goes by, its role, the items
 *       inside something the agent can't see into, and that it masks what it shows. See {@link
 *       com.digitalpetri.swingagent.plugin.ComponentDescriber}. What a describer says becomes
 *       fields of the component's node, so the agent's ordinary tools find it, read it and act on
 *       it.
 *   <li><b>What the UI does not show at all</b>: state with no pixels, a wait on the application's
 *       own events. See {@link com.digitalpetri.swingagent.plugin.AgentTool}. A plugin's tool is
 *       served on the agent's endpoint beside the agent's own. Such a tool is for looking, by
 *       whoever calls. A tool that acts, and so may change the application's state, is offered only
 *       to a client that declares the audience extension, and says so by its type: {@link
 *       com.digitalpetri.swingagent.plugin.AgentTool.ForFixtures}.
 * </ul>
 *
 * <p>A plugin implements {@link com.digitalpetri.swingagent.plugin.AgentPlugin}. The agent finds it
 * in one of two ways: in a jar in the directory the agent was told of, where the jar names the
 * plugin's class in {@code META-INF/services/com.digitalpetri.swingagent.plugin.AgentPlugin}; or
 * because code of the application's called {@link
 * com.digitalpetri.swingagent.plugin.AgentPlugins#register}.
 *
 * <p>A jar in the directory says in its manifest which class of the application's it links against,
 * {@code Swing-Agent-Needs-Class: com.example.app.MainFrame}, and the agent takes the jar in once a
 * class loader of the application's has that class. An application that a launcher loads late,
 * behind a window of the launcher's own, is not there when the agent first reads the directory, and
 * a jar that names no class is taken in then.
 *
 * <p><b>What a plugin must not hold</b>: a locator, a sequence of clicks, or anything else that
 * whoever calls the agent would want to change. What a plugin does inside the JVM can't be seen
 * from outside it, and can't be explained when a call goes wrong. A plugin says what is there. The
 * caller says what to do with it.
 *
 * <p>Every type here is made of the JDK's types alone. JSON crosses as {@link java.util.Map},
 * {@link java.util.List}, {@link java.lang.String}, {@link java.lang.Number}, {@link
 * java.lang.Boolean} and null. The jar is on the JVM's bootstrap class path, so the agent and the
 * application see the same classes whichever class loader each is in.
 */
@NullMarked
package com.digitalpetri.swingagent.plugin;

import org.jspecify.annotations.NullMarked;
