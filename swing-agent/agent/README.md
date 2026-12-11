# Swing agent

`agent` builds the agent JAR: a Java instrumentation agent that serves MCP at `/mcp` inside a
Swing application. It exposes component trees, window and component locators, interaction tools,
and screenshots. Clients call the server over HTTP. The agent waits for the Swing event dispatch
thread before it starts the server.

## Packaging

The build uses JDK 25 and targets Java 17 bytecode (`--release 17`). The agent JAR contains
the entry point and a nested implementation JAR that loads in its own class loader. The
implementation JAR embeds the classes of
[`protocol`](../protocol/README.md), which name the tools and their fields, and of
[`mcp`](../../mcp/README.md), the MCP endpoint it serves from. The
[plugin API JAR](../plugin-api/README.md) sits beside the agent JAR under the fixed name
`swing-agent-plugin-api.jar`. The agent's manifest adds it to the bootstrap class path so the
agent, the application, and plugins share the same API classes.

| Installation | Directory | Agent JAR | Companion JAR |
| --- | --- | --- | --- |
| Source checkout after `agentInstall` | `swing-agent/agent/build/agent/` | `swing-agent-<version>.jar` | `swing-agent-plugin-api.jar` |
| Unpacked release | `lib/swing-agent/agent/` | `swing-agent.jar` | `swing-agent-plugin-api.jar` |

From the repository root, run `mise exec -- ./gradlew :swing-agent:agent:agentInstall`
before `tools/ui up`. The sandbox mounts the directory read-only at `/opt/swing-agent/`
and configures `-javaagent` when launching a Swing recipe. See
[attachment and settings](../README.md#attach-the-agent-to-an-application) or
[run the sample](../sample-app/README.md#run-in-the-sandbox).

## Testing

`mise exec -- ./gradlew :swing-agent:agent:check` runs the headless unit tests (`test`) and
launches the packaged agent against the [sample application](../sample-app/README.md) without
a display (`headlessTest`).

Windowed tests send real input and capture screenshots. Run `tools/ui agent-tests --java 25`
or `tools/ui agent-tests --java 17` at the repository root. The runner gives `integrationTest`
and `testOnDisplay` a dedicated Docker desktop with a window manager, a scale of 1 and a US
keyboard layout. It prints a summary, keeps JUnit XML under `build/ui/` and exits nonzero
on failure.

The tests read the checked-in [tool schemas](../docs/tool-schemas.json) and
[tool descriptions](../docs/tool-descriptions.json). Regenerate both from the running agent with
`mise exec -- ./gradlew :swing-agent:agent:generateToolSchemas` when public tool definitions
change. The tests check each tool and field against the protocol's `Tools` and `Fields`.

| Source set | Holds |
| --- | --- |
| `test` | Unit tests of the agent's classes, in one JVM with no display. |
| `integrationTest` | Tests of the packaged agent, which see its JAR and none of its classes. Those tagged `display` need a real display. |
| `testSupport` | The MCP client and helpers both kinds of test share. |
| `fixturePlugin` | A plugin the integration tests have the agent load from a JAR. |

## The endpoint

The [`mcp` module](../../mcp/README.md) handles HTTP requests, JSON, protocol validation
and worker threads. `server/AgentServer` starts an `McpServer` with `server/SwingServed` as
its `Served` implementation. This is where the agent supplies its tools, plugins and JVM
metadata. `MainSourcesTest` and `AgentJarIT` check that the packaged agent, including the
embedded endpoint, respects the host application's class loader and JVM settings.
