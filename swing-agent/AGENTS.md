# Swing agent

- When changing the agent JAR layout, check `agentInstall` and the packaged tests in
  `agent/src/integrationTest`. The agent manifest names the companion API JAR, which every
  installation puts beside the agent JAR.
- When a public tool schema or description changes, regenerate `docs/tool-schemas.json` and
  `docs/tool-descriptions.json` with `:swing-agent:agent:generateToolSchemas`. `ToolSchemasTest`
  and `EndpointIT` hold the running agent to both files.
- A new tool or field is named in `protocol` first: the agent names it from there, and
  `ToolSchemasTest` fails on a schema that names one the protocol does not.
- A tool name, a field name, and an environment variable name are a contract with clients. Do not
  rename one alone.
- The MCP endpoint and the JSON it reads and writes are the repository's `:mcp` module (`mcp/`),
  which other servers share. It uses the JDK alone and names no server that uses it: what is the
  agent's own goes in `server/SwingServed` and `server/AgentServer`. The agent's jar carries its
  classes, so `MainSourcesTest` and `AgentJarIT` hold them to the agent's rules.
- The agent brings no library into the application's JVM. `AgentJarIT` and `MainSourcesTest` hold
  it to that.
- A test that needs real input or a real screen carries the tag `display`. It runs only through
  `windowedTest`, on an isolated Linux X11 display.
- Java sources are formatted with Spotless (google-java-format), checked by `check` and applied
  with `mise exec -- ./gradlew spotlessApply`.
