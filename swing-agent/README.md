# Swing agent

The Swing agent runs inside an application's JVM. It lets a client inspect the component tree,
find a control by name, click it and check the result. Plugins can describe custom widgets and
tell the agent when background work finishes.

[Try the sample in Docker](sample-app/README.md#run-in-the-sandbox) to turn a custom-painted
valve and read its state.

## How clients reach the agent

- **On the host**, use `tools/ui` from a terminal or connect an MCP client to `tools/ui-mcp`
  over standard input and output. Both can manage the sandbox, drive the display and call
  Swing tools.
- **Inside Docker**, the Swing agent serves its tools over Streamable HTTP on the container's
  loopback interface. The sandbox handles discovery and authentication. Use `tools/ui agents`
  to find running agents and `tools/ui tools` to list an agent's tools.
- **An application's own MCP server** is optional. For a recipe that provides one,
  `tools/ui app start <name> --mcp` enables the host relay to that server. Swing inspection
  works without this flag.

## Modules

| Module | Role |
| --- | --- |
| [`agent`](agent/README.md) | Builds the agent JAR, which runs the MCP server in the application and loads plugins. |
| [`protocol`](protocol/README.md) | Defines the tool names, fields and MCP extensions shared with clients. |
| [`plugin-api`](plugin-api/README.md) | Defines the API a plugin uses to describe custom components and add tools. |
| [`sample-app`](sample-app/README.md) | Provides a Swing application and optional web page for testing the agent. |
| [`sample-plugin`](sample-plugin/README.md) | Shows how to describe a custom-painted control and add application-specific tools. |

[`docs/tool-schemas.json`](docs/tool-schemas.json) and
[`docs/tool-descriptions.json`](docs/tool-descriptions.json) hold the agent's tools as `tools/list`
reports them.

## Build and test

Run these commands from the repository root. Gradle uses the JDK 25 toolchain pinned by mise
and targets Java 17 bytecode. To run the headless tests on Java 17, add `-PtestJava=17` to
the Gradle command with a JDK 17 available.

| Command | What it does |
| --- | --- |
| `mise exec -- ./gradlew :swing-agent:agent:check` | Runs the headless unit and packaged agent tests. |
| `tools/ui agent-tests --java 25` | Runs the windowed suites on a private Docker display. Use `--java 17` to test on Java 17. |
| `mise exec -- ./gradlew :swing-agent:agent:agentInstall` | Stages the agent and its companion JAR in `swing-agent/agent/build/agent/`. |
| `mise exec -- ./gradlew :swing-agent:agent:samplePluginDirectory` | Stages the sample plugin in `swing-agent/agent/build/plugins/`. |
| `mise exec -- ./gradlew :swing-agent:agent:generateToolSchemas` | Updates both JSON files in `swing-agent/docs/` from the running agent. |

## Attach the agent to an application

In [`ui-sandbox.json`](../docs/config.md), a recipe with `java` enables the agent by default.
Set `"agent": true` explicitly for a launcher that supplies its own JVM. Use `"agent": false`
for display-only control. Set `plugins` to a project-relative directory of plugin JARs.

The release includes both [required JARs](agent/README.md#packaging). In a source checkout,
run `agentInstall` before `tools/ui up` so the sandbox can mount them. On launch, the sandbox
adds `-javaagent` to `JAVA_TOOL_OPTIONS` and sets the token and display permissions.

After the event dispatch thread starts, the agent prints its listening address to standard
error. For direct requests inside the container, send `Authorization: Bearer <token>` and a
`Host` header naming `localhost`, `127.0.0.1` or `[::1]` with the listening port. The
[HTTP endpoint](../mcp/README.md) also checks browser origins.

The agent reads these environment variables at startup.

| Variable | Meaning | Default |
| --- | --- | --- |
| `SWING_AGENT_TOKEN` | The bearer token every request must present. Required. | none |
| `SWING_AGENT_HOST` | The interface to bind. A request through another interface must still name the server as `localhost`, `127.0.0.1` or `[::1]` with its port. | `127.0.0.1` |
| `SWING_AGENT_PORT` | One port, a range such as `7800-7815`, or `0` for any free port. The agent takes the first free port of a range. | `7800-7815` |
| `SWING_AGENT_PLUGIN_DIR` | A directory of plugin JARs to load. | `plugins`, beside the agent JAR |
| `SWING_AGENT_OWN_DISPLAY` | `yes` when the display belongs to the application alone, as in a container. Only then does the agent move the pointer, press keys, and capture the screen. | `no` |

The agent is a guest in the application's JVM. It links against the JDK alone, loads its classes
in a class loader of its own, writes no file, and sets nothing for the JVM as a whole.

## Tools

| Tool | What it does |
| --- | --- |
| `observe` | Looks at one window, or under one node: its components, each with a ref. |
| `locate` | Finds the components a query names, and can wait until what it names is so. |
| `describe` | Says what one component is: its role, its texts, its state, and where it is. |
| `perform` | Acts on a component or an item inside one: a click, a selection, typed text, a drag. |
| `settle` | Waits for the Swing event queue to settle. Use the recipe's idle tool for background work. |
| `read` | Reads a component's value: a text, a tree's nodes, a table's rows. |
| `screenshot` | Takes a picture of the display, a window, or one component. |

The agent's HTTP endpoint speaks the stateless MCP revision `2026-07-28`. Every request stands
alone. The host stdio server also accepts clients that use the `initialize` handshake.

### Nodes

Each node returned by `observe`, `locate` and `describe` carries `ref`, `role` and `bounds`.
Optional fields include `name`, `text`, `state`, `accessibleName`, `label` and `tooltip`.
Flags such as `enabled`, `selected`, `editable`, `focused`, `active` and `modal` appear when
they differ from their defaults.

- For a plugin-described widget, `text` is only the letters the widget paints, and `state` is
  carried apart from it. A query matches `text` and `state` separately (`{"text": "Connected",
  "state": "green"}`, not a combined text).
- `accessibleName` is left out where it repeats `text`, though a query by `label` still matches
  it. `tooltip` is left out where it repeats `text` or `accessibleName`.

## Plugins

A plugin runs in the application's JVM and can link against the application's classes. It
extends the agent in two ways.

- **What a component is**, where the agent cannot read it from the component. A
  `ComponentDescriber` gives a custom-painted control its role, label, text, state, and items, so
  the agent's own tools can find it and act on it. The text is the letters the control paints. The
  state is what it shows some other way, such as `red` or `amber, pulsing`, and each node reports
  it as its `state`.
- **What the UI does not show**. An `AgentTool` exposes application state or a wait condition to
  every client.

A plugin tool that changes application state implements `AgentTool.ForFixtures` instead. The agent
lists and runs such a tool only for a client that declares the
`com.digitalpetri.swingagent/audience` extension among its capabilities. To every other client the
tool does not exist.

See the [plugin API](plugin-api/README.md) for how to write and package a plugin, and the
[sample plugin](sample-plugin/README.md) for a small example.
