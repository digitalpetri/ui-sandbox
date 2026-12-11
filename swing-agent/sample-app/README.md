# Sample Swing application

`sample-app` is a standalone Swing application for exercising the [agent](../agent/README.md). It
contains menus, dialogs, tables, delayed tree items, and a custom-painted valve. Its optional web
page shares a setpoint with the Swing window. Its optional data file gives a test an independent
way to verify what the UI changed.

The agent's integration tests launch the application as a separate JVM. The
[sample plugin](../sample-plugin/README.md) links to the application's painted valve and supplies
a semantic description for it.

## Run in the sandbox

From the repository root, build the sample, agent and plugin on the host. Then start the
[`sample` recipe](../../ui-sandbox.json) on the sandbox's Java 17 desktop with its echo service.

```bash
mise exec -- ./gradlew :swing-agent:agent:agentInstall \
  :swing-agent:sample-app:jar :swing-agent:agent:samplePluginDirectory
tools/ui up --service echo --size 1280x800
tools/ui app start sample
tools/ui idle sample
tools/ui perform select query.name=tabs item=Process
tools/ui perform click query.name=mimic
tools/ui call sample_valve
tools/ui shot --out build/ui/valve.png
tools/ui down
```

On a fresh launch, the plugin reports `"open": true` and `"turns": 1`. The screenshot in
`build/ui/valve.png` survives teardown. To watch the interaction, run `tools/ui watch` after
startup and open the local link. Keep the link private because it contains a password.

To try the application's own MCP endpoint, use `tools/ui app start sample --mcp` in place
of the start command above. While the sample is running, `tools/ui mcp --json` reports the
relayed URL and settings. That server exposes `sample_state`. The Swing agent provides
`sample_valve` and `sample_idle` through the plugin independently of the relay.

## Settings

System properties take precedence over environment variables. With no settings, the application
opens a plain window, listens on no ports and writes no files.

| Property | Variable | What it switches on |
| --- | --- | --- |
| `sample.data.file` | `SAMPLE_DATA_FILE` | The data file, at this path. |
| `sample.data.dir` | `SAMPLE_DATA_DIR` | Fresh data directory, where rendered `mcp.json` settings may sit. |
| `sample.mcp.port` | `SAMPLE_MCP_PORT` | Sample MCP server on `127.0.0.1` at this port (`0` is any free port). |
| `sample.echo.url` | `SAMPLE_ECHO_URL` | HTTP echo service URL; adds a `Fetch Echo` toolbar button. |
| `sample.page.port` | `SAMPLE_PAGE_PORT` | The web page, on this port. `0` is any free port. |
| `sample.page.host` | `SAMPLE_PAGE_HOST` | The interface the page listens on. `127.0.0.1` unless given. |
| `sample.page.gestures` | `SAMPLE_PAGE_GESTURES` | `on`: the page's surfaces for a context menu, a click with a key held, a drag and a scroll. |
| `sample.process.tab` | `SAMPLE_PROCESS_TAB` | `on`: the Process tab, with the setpoint, the painted valve and the viewer. |
| `sample.process.spare` | `SAMPLE_PROCESS_SPARE` | `on`: a spare part on the Process tab, which the application's own listener drags onto a line. |
| `sample.process.drags.lost` | `SAMPLE_PROCESS_DRAGS_LOST` | How many drags out of each source on the Process tab come to nothing before one is taken up, from 0 to 9. |
| `sample.reports.menu` | `SAMPLE_REPORTS_MENU` | `on`: the Reports menu, with a summary window that opens late, an item that keeps the event thread, and one that covers the window. |
| `sample.clock.ms` | `SAMPLE_CLOCK_MS` | The clock runs from the start, advancing every so many milliseconds. |
