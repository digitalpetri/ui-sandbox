# MCP endpoint

`mcp` is an MCP server on the JDK alone: the stateless revision `2026-07-28` of the Model Context
Protocol, over its Streamable HTTP transport, for a server that offers tools. Any server in this
repository can serve from it, and it names none of them.

| Type | What it is |
| --- | --- |
| `McpServer` | The server: the endpoint at `/mcp` on the JDK's HTTP server, its worker threads, and its port. |
| `Served` | What a server serves: its name, version and instructions, its tools for each caller, and what its answers carry besides. `Served.of` gives a fixed list. |
| `Tool` | A tool: name, description, input and output schemas, hints, `_meta`, and the handler that answers a call. |
| `ToolCall`, `Client` | A call as its handler gets it: the arguments, and who calls, from the request's `_meta`. |
| `ToolResult`, `Content` | What a handler answers: text, pictures, structured content, or a failure of the tool. |
| `McpEndpoint`, `Workers` | The endpoint and its threads, for a server that mounts the endpoint on an HTTP server of its own. |
| `json.Json` | RFC 8259 JSON, read and written by the module itself. |

```java
McpServer server =
    McpServer.builder("example")
        .served(() -> Served.of("example", "1.0", "Reads the example's values.", tools))
        .port(7840)
        .start();
```

## What it answers

- `server/discover`: the revision, the capabilities, the server's name and version, and its
  instructions. The revision has no `initialize`: a client that sends one is told, in the error,
  the revision it would need.
- `tools/list`: the caller's tools, in the order the server gives them.
- `tools/call`: the tool's result. A failure of the tool, a handler that throws included, is a
  result with `isError` set. A fault in the request is a JSON-RPC error.
- `subscriptions/listen`: an acknowledgment that names no notification, and the end of the
  subscription.

## What it refuses

The checks run in a fixed order:

1. The token, where the server wants one (`McpServer.Builder.token`): 401 without it.
2. The body size: 413 above 640 KiB (read before further checks so responses never leave an unread request body).
3. The path and the method: 404 for any path but `/mcp`, 405 for anything but a POST.
4. `Origin`: absent, or a page of this machine's (`localhost`, `127.x.x.x`, `[::1]`), or 403.
5. `Host`: `localhost`, `127.0.0.1` or `[::1]`, with the server's own port, or 400. A page from
   elsewhere whose name was made to resolve here names itself, and is refused.
6. JSON parsing and value count: 413 above 1,000 JSON values, or as many as
   `McpServer.Builder.maxValues` says; 400 for malformed JSON.
7. The revision and the headers that repeat the body: 400.

A client has 10 seconds to send a whole request and 60 to take an answer; a stalled client is let
go of when its time is up. A server built with a drain (`McpServer.Builder.drain`) stops listening
first, and gives the calls under way that long to answer before it closes their connections. A picture in an answer goes out as Base64 a piece at a time, and is
never held as one text.

## Rules

- It uses the JDK and nothing else, so that a server built on it can be a guest in an
  application's JVM and bring no library into it. It follows a guest's rules: it sets nothing for
  the whole JVM, formats nothing through a locale, writes no file and logs nothing. A server that is
  such a guest checks these classes with its own.
- It names no server that uses it.
