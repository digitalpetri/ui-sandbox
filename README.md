# ui-sandbox

Give a coding agent its own Linux desktop. It can launch an app, click through a workflow
and bring back screenshots while you keep using your keyboard and mouse. Each project or
Git worktree gets a separate desktop in Docker.

Use the **CLI** from a shell or connect an agent through **Model Context Protocol (MCP)**.
Display controls work with any app that runs on the desktop. For Swing apps, the Java agent
can also find components by name, read tables and act on custom controls through plugins.

| Before the click | After the click |
| :---: | :---: |
| ![Closed valve in the sample app](docs/valve-closed.png) | ![Open valve with flow through the pipe](docs/valve-open.png) |

These are component screenshots from the sample. The valve is custom-painted. A
[sample plugin](swing-agent/sample-plugin/README.md) makes it possible to click the valve
by name and check its state without hardcoding screen coordinates.

## Set up your project with an agent

Open a trusted project in your coding agent and paste this prompt.

```text
Read https://raw.githubusercontent.com/digitalpetri/ui-sandbox/main/skills/ui-sandbox/SKILL.md
Set up ui-sandbox for this project's desktop app. Build it, launch it in Docker,
verify one safe interaction, and show me the screenshot and what you changed.
```

The [agent guide](skills/ui-sandbox/SKILL.md) doubles as an installable skill.
The prompt works without installing it. For an empty project or a manual walkthrough,
start with the [installation guide](docs/install.md).

## Try the sample

Use a Linux host with Docker, Git, Bash, coreutils, Python 3.9+ and
[mise](https://mise.jdx.dev/). The first run builds the desktop image locally and downloads
the JDKs and build dependencies. Run the following from a terminal.

```bash
git clone https://github.com/digitalpetri/ui-sandbox.git
cd ui-sandbox
mise trust
mise install
mise exec -- ./gradlew :swing-agent:agent:agentInstall :swing-agent:sample-app:jar :swing-agent:agent:samplePluginDirectory

tools/ui up --size 1280x800
tools/ui app start sample
tools/ui perform select query.name=tabs item=Process
tools/ui perform click query.name=mimic
tools/ui call sample_valve
tools/ui shot --component '{"name":"mimic"}' --out build/ui/valve.png
tools/ui down
```

Look for `"open":true` and `"turns":1` in the plugin response. Open `build/ui/valve.png`
to see the result. To watch the desktop live, run `tools/ui watch` before `down` and open
the private URL it prints. Both `up` and `status` also print the URL. Redact it before sharing logs.

For a shorter walkthrough using just the display, see the [smoke window](docs/guide.md#quick-start).

## Use it in your project

Build your app on the host. From the root of a Git project, make sure Git ignores
`build/ui/` before running `ui init`. This example assumes a Swing JAR at
`build/libs/myapp.jar` that runs on Java 17.

```bash
git check-ignore -q build/ui/probe || printf '\nbuild/ui/\n' >> .gitignore
MISE_USE_VERSIONS_HOST=false mise exec github:digitalpetri/ui-sandbox@0.1.0 -- \
  ui init --app myapp --java 17 -- java -jar build/libs/myapp.jar
tools/ui up
tools/ui app start myapp
tools/ui observe
tools/ui shot --out build/ui/myapp.png
tools/ui down
```

The installer pins the release, creates launch instructions in `ui-sandbox.json`, and
adds project wrappers, an MCP server entry and a section in `AGENTS.md`. Review the changes
and commit them with your project. The [installation guide](docs/install.md) includes a
standalone example, manual installation and upgrades.

**Use trusted projects.** The desktop can read your project and reach the network.
Project commands run on the host. The sandbox keeps UI activity off your desktop.
Read [what the sandbox can access](SECURITY.md) before connecting an agent.

## Choose your tools

| Goal | Start here |
| --- | --- |
| Run a GUI app, inspect a window or collect screenshots | [User guide](docs/guide.md) |
| Connect a coding agent and retain evidence | [MCP tools](docs/mcp.md) |
| Configure apps, Java runtimes, services and commands | [Configuration](docs/config.md) and [sample project](ui-sandbox.json) |
| Install a native application or extra JDK | [Project images](docs/images.md) |
| Inspect Swing or add custom tools | [Swing agent](swing-agent/README.md) and [plugin API](swing-agent/plugin-api/README.md) |
| Integrate directly with the desktop or a Java server | [Display API](docs/display.md) and [JDK MCP endpoint](mcp/README.md) |

The first release supports a Linux desktop in Docker. Choose the Java-free `desktop`
image, a Temurin 17, 21 or 25 image, or a project image built on one of them. Swing
instrumentation requires Java 17 or newer.

[Contributing](CONTRIBUTING.md) · [Changelog](CHANGELOG.md) · [MIT license](LICENSE)
