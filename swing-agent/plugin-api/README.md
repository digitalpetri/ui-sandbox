# Swing agent plugin API

`plugin-api` is the contract shared by the [agent](../agent/README.md) and application plugins. A
plugin runs in the application's JVM, links against the application's classes, and tells the
agent what only the application knows:

- A `ComponentDescriber` supplies the role, label, text, state, or items a custom control paints.
  What it says goes into the component's node, so the agent's own tools find the control and act
  on it. The text is the letters the control paints, and nothing more. The state is what the
  control shows some other way, in a few words a person would use, such as `red` or
  `amber, pulsing`. The node reports it as `state`, and a query can match it as it matches a text.
  A blank text, state, or label is treated as left out. Where a component's accessible name
  repeats `text`, the node leaves `accessibleName` out (a query by `label` still matches it), and
  `tooltip` is left out where it repeats `text` or `accessibleName`.
- An `AgentTool` exposes application state or a wait condition to every client. It only reads.
- An `AgentTool.ForFixtures` may change application state. The agent lists and runs it only for a
  client that declares the `com.digitalpetri.swingagent/audience` extension among its
  capabilities. A plugin returns these tools from `AgentPlugin.toolsForFixtures`.

A plugin implements `AgentPlugin` and registers it in
`META-INF/services/com.digitalpetri.swingagent.plugin.AgentPlugin` in its JAR. Set the
[`plugins` field](../../docs/config.md) on the app recipe to the project-relative directory
containing that JAR. The sandbox passes this directory to the agent as `SWING_AGENT_PLUGIN_DIR`.
Set the manifest attribute `Swing-Agent-Needs-Class` when the plugin links against a class
the application loads later. The agent loads the plugin under the application's class loader once
that class is visible. Applications can also call `AgentPlugins.register` directly.

Compile against this API and keep the API classes out of the plugin JAR. The agent loads the
shared API from `swing-agent-plugin-api.jar` on the bootstrap class path. See the
[sample plugin](../sample-plugin/README.md) for a small example.
