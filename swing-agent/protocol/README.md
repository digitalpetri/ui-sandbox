# Swing agent protocol

`protocol` defines the wire names shared by the [Swing agent](../agent/README.md) and JVM
clients. It has no dependencies. The agent bundles its classes in the implementation JAR.

| Type | Holds |
| --- | --- |
| `Tools` | The seven built-in tool names and the `<plugin-id>_<tool-name>` convention for plugins |
| `Fields` | Field names in tool arguments and results |
| `Mcp` | The agent's MCP extension and its keys in `_meta` |

The [`mcp` module](../../mcp/README.md) defines the shared MCP revision, HTTP headers and
protocol metadata keys in `com.digitalpetri.mcp.Mcp`.

Names on the wire are a client contract. Define new tool and field names here first, then
update the agent and [regenerate its schemas](../README.md#build-and-test). The agent's tests
check the schemas against `Tools` and `Fields`. The code that handles a value defines its
meaning, such as which actions `perform` accepts.
