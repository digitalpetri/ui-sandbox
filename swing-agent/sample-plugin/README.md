# Sample Swing agent plugin

`sample-plugin` is a reference implementation of the
[Swing agent plugin API](../plugin-api/README.md) for the [sample application](../sample-app/README.md).
It gives the painted valve a `Valve` label, a named item that the agent can locate and click, and
a state, `open` or `closed`. The valve paints no letters, so it has no text: what its color shows is
its state. It also adds three tools: `sample_valve` reads the valve and its turn count,
`sample_idle` reports whether background work is idle (and with `wait: true` waits for it and the
event dispatch thread to drain), and `sample_set_valve` sets the valve as an
`AgentTool.ForFixtures` offered only to a client that declares the audience extension.

The JAR uses the `AgentPlugin` service entry and names the application's `ValveMimic` class
in its manifest. It compiles against the application and API without packaging either dependency.
The [agent's packaged integration tests](../agent/README.md) verify plugin discovery and tool
behavior.

From the repository root, run `mise exec -- ./gradlew :swing-agent:agent:samplePluginDirectory`
to stage the JAR in `swing-agent/agent/build/plugins/`. The `sample` recipe points its `plugins`
field at that directory. [Run the sample in Docker](../sample-app/README.md#run-in-the-sandbox)
to click the valve and verify its state. After rebuilding the plugin, use
`tools/ui app restart sample` to load the new JAR.
