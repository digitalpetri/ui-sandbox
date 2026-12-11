# UI sandbox

A Linux desktop in a Docker container, for running a Swing application (or any other GUI
application, driven by the display alone) where a coding agent can look at it and drive it. The
application shows on a virtual display inside the container. Nothing appears on the developer's
own desktop. On the host, `tools/ui` needs Docker, bash, coreutils, and Python 3.9+ (for
`ui-sandbox.json`); `tools/ui-mcp` needs Python 3.9+ and git.

`tools/ui` is the command to use from a shell. Run `tools/ui help` for every command, recipe,
service, image, and project command. For coding agents, see [MCP tools](mcp.md).
For direct HTTP clients, see the [display API](display.md). For project configuration and custom images, see
[config.md](config.md) and [images.md](images.md). This repository's root
[`ui-sandbox.json`](../ui-sandbox.json) and `sample/` directory serve as a complete worked example
exercising recipes, project images, sidecar services, MCP settings, idle tools, and project
commands.

## Quick start

Run this from the root of a ui-sandbox **source checkout**. The first image build may take
several minutes. To set up a separate project, use the [installation guide](install.md).

```bash
tools/ui up --image java-17 --size 1280x800         # build the images if missing, start the desktop
tools/ui app start smoke --no-agent -- java sandbox/smoke/SmokeWindow.java
# Wait until the window titled Sandbox smoke appears in the list.
for attempt in {1..100}; do
  tools/ui windows | grep -q 'Sandbox smoke' && break
  sleep 0.2
done
tools/ui windows
tools/ui shot --out build/ui/display.png                # look at the picture
tools/ui click 301 212                              # click Count
tools/ui click 401 268                              # focus the field
tools/ui type "hello"
tools/ui logs smoke                                 # what the application printed
tools/ui down
```

`sandbox/smoke/SmokeWindow.java` is a small window for trying the sandbox out: a button that
counts its clicks, a text field, and a label. The quick start uses `--no-agent` because it drives
the window by display pixels, so it runs on a fresh checkout before the Swing agent is built. To
attach the Swing agent (next section), run `mise exec -- ./gradlew :swing-agent:agent:agentInstall`
before `tools/ui up` — or run `tools/ui down` and `tools/ui up` if the sandbox started before the
first build.

## How it fits together

- **One sandbox to a project root.** `tools/ui` finds the nearest directory containing
  `ui-sandbox.json`, walking up from the caller's working directory and stopping at the git
  worktree root (never reading anything under `build/ui/`). Its sandbox name
  (`ui-sandbox-<slug>-<checksum>`) comes from a checksum of that root path, so two worktrees (or
  nested projects) each get their own container, network, and published ports. `tools/ui status`
  prints the name, project, images, and active services.
- **The repository is mounted read-only at the same path it has on the host.** A classpath, JAR,
  or staged launcher from the host's build runs in the container as it is. Rebuild on the host,
  then `tools/ui app restart <name>`. The image never holds the application.
- **Output goes to `build/ui/<sandbox>/`**: `logs/<name>.log` for each application,
  `shots/` for screenshots, `video/<name>.mp4` for each video, and ephemeral `data/` directories
  for recipes with `freshDir` (removed on `down`). The host creates the output directory before
  Docker mounts it so it stays owned by the host user (if the host user is not uid 1000, `tools/ui`
  opens write permissions for the container user). The container sees `build/ui/<sandbox>/` at the
  same path as the host. Host-only state that containers must not write to lives separately under
  `build/ui/.host/<sandbox>/` (kept service files and rendered MCP settings) and
  `build/ui/.broker/<sandbox>/` (MCP broker locks and open logs). Output files and evidence stay
  after `down` and after `mise exec -- ./gradlew clean` in this checkout.
- **Only the watch page and the port of `mcp` are published**, on `127.0.0.1`, on ports Docker
  chooses. `tools/ui watch` prints the watch page's address. It is noVNC, view-only by default so
  a stray click never disturbs an agent; `tools/ui watch --control` turns mouse and keyboard input
  on in the running desktop without restarting it, and `tools/ui watch --view` locks it back to
  view-only. `tools/ui watch --share` (Linux with Bash 4.3+, `systemd-run`, `tailscale`, `socat`, `jq`, and
  `curl`) opens a second, permanently view-only VNC viewer and publishes it over Tailscale
  (`range=100.64.0.0/10`) with a per-desktop password in the URL fragment, so unlocking the local
  viewer never unlocks a shared tailnet link. While active, `tools/ui status` reports `share: <url>`,
  and `tools/ui down` stops the share unit. The port of `mcp` leads nowhere until `tools/ui mcp`
  starts its relay: see
  [An application's MCP server, from the host](#an-applications-mcp-server-from-the-host).
- **Commands start in the directory `tools/ui` is run from**, if that is inside the repository, so
  relative paths mean the same on both sides. Paths outside the repository do not exist in the
  container.
- From inside the desktop, the host is `host.docker.internal`.
- **Backend selection.** `UI_SANDBOX_BACKEND` defaults to `linux` (Docker). The switch also
  reserves `macos` and `windows` for future VM backends; selecting an uninstalled backend fails
  with an explicit error naming the missing script.

## Two ways to look and act

**The display** is what a person sees: every window, with menus, popups, and dialogs. `shot`,
`windows`, `click`, `move`, `drag`, `scroll`, `type`, and `key` work in the display's pixels,
from its top left, and work with any application regardless of toolkit. Take a `shot`, read the
picture, and act on the coordinates in it. `windows` gives each window's `x`, `y`, `width`, and
`height`: the area the application draws, without the title bar.

**The Swing agent** works with components instead of pixels. No image holds the agent: `tools/ui up`
mounts the agent's JARs (`/opt/swing-agent/`) and driver scripts (`/opt/ui-sandbox/swing/`)
read-only from the tool's home, and `app start` attaches the agent to the started application. Using
this repository's root sample project ([`ui-sandbox.json`](../ui-sandbox.json), `sample/`):

```bash
mise exec -- ./gradlew :swing-agent:agent:agentInstall :swing-agent:sample-app:jar :swing-agent:agent:samplePluginDirectory
tools/ui up --size 1280x800 --service echo           # uses the default `extras` image (Java 17 + Java 25 + x11-apps)
tools/ui echo-id                                     # project command querying the `echo` service
tools/ui app start sample --mcp                      # starts the `sample` recipe on Java 17 with live :mcp

tools/ui observe                                     # the component tree, with a ref for each
tools/ui locate query.role=button query.text=Refresh
tools/ui perform select query.name=tabs item=Process # select a tab
tools/ui perform click query.name=mimic              # act on a plugin-described custom widget
tools/ui call sample_valve                           # call a plugin tool
tools/ui perform select query.name=tabs item=Items   # switch back to the Items tab
tools/ui perform click query.name=fetchEcho          # async HTTP fetch from the `echo` service
tools/ui idle                                        # wait on the recipe's `sample_idle` tool
tools/ui settle                                      # wait until the UI is quiet
tools/ui read query.name=itemsTable
tools/ui shot --out /tmp/table.png --component '{"name": "itemsTable"}'
tools/ui tools                                       # every tool, with the schema of its arguments
tools/ui down
```

You can also start a second Java version beside it (`tools/ui app start sample-25`), run a non-Java
window (`tools/ui app start xclock`), or bypass recipes with an ad hoc command such as
`tools/ui app start sample --plugins swing-agent/agent/build/plugins -- java -Dsample.process.tab=on -jar swing-agent/sample-app/build/libs/sample-app.jar`.

A tool's arguments are a JSON object, or fields: `name=text`, or `name:=JSON` for a number, a
boolean, or a list, with a dot for a field inside an object. `query.text=Refresh max_nodes:=50` is
`{"query": {"text": "Refresh"}, "max_nodes": 50}`. Each command prints the tool's result as JSON,
and exits non-zero with the tool's error on stderr when it fails. A wait follows the tool's own
`timeout_ms`.

`app start` sets `-javaagent` in `JAVA_TOOL_OPTIONS` for that application only, never for every
JVM in the container, with `SWING_AGENT_OWN_DISPLAY=yes`, and `SWING_AGENT_PLUGIN_DIR` if
`--plugins <directory>` is given. It then waits until the agent answers, and prints it as `agent`,
with the agent's jar as `agentJar`. An agent serves once its application shows a window.

```bash
tools/ui app start sample --plugins swing-agent/agent/build/plugins -- <command...>   # with plugins
tools/ui app start sample --agent swing-agent/agent/build/agent -- <command...>       # another agent
tools/ui app start other --no-agent -- <command...>                                   # no agent
```

- `--agent <directory>` gives the application another build of the agent in place of the image's:
  a directory that holds the agent's jar and `swing-agent-plugin-api.jar` side by side, as
  `:swing-agent:agent:agentInstall` leaves them in `swing-agent/agent/build/agent`. It is for work
  on the agent itself. If that agent does not answer, `app start` fails.
- `--no-agent` gives none, and does not wait.
- An application that does not take the mounted agent up still starts. `app start` prints
  `"agent": null` and says why: the application ended, or no process of it opened the agent's jar
  within 10 s (for example a command that is not Java), or no window showed within `--wait` (30 s
  by default). A JVM that shows no window keeps it waiting that long: start one with `--no-agent`.

`shot --component` paints one component by itself, so what lies over it, such as an open menu or
tooltip, is not in the picture. Use a plain `shot` to see those.

## Java runtimes

The base `desktop` image contains every native library and font a JVM needs to draw on X11, and
sets `JAVA_TOOL_OPTIONS=-Dawt.useSystemAAFontSettings=on`, but carries no JVM of its own. The
Swing agent is compiled to Java 17 bytecode and mounted read-only at `up`, so it attaches to any
JVM from Java 17 upward regardless of where that Java comes from.

### Where an application's Java comes from

| Source | Recipe (`ui-sandbox.json`) | How `tools/ui` runs it |
| --- | --- | --- |
| An image JDK | `"java": "17"`, `"21"`, `"25"` (or another version installed in `/opt/java/<ver>`) | Runs with `--java-home /opt/java/<ver>` (`JAVA_HOME` and `PATH` set for that app alone). |
| A runtime in the project's build output (unpacked JDK, `jlink`, or `jpackage` runtime) | `"java": {"home": "app/build/jpackage/app/lib/runtime"}` | Uses the project's read-only mount directly (`--java-home <root>/<path>`). |
| A runtime baked into a project image (such as a vendor JRE) | `"java": {"home": "/opt/vendor/jre"}` | Runs with `--java-home /opt/vendor/jre`. |
| A tarball JDK on a Linux host (BYO Java) | `"java": {"host": {"fromEnv": "APP_JDK", "default": "~/.local/share/mise/installs/java/temurin-21"}}` | `tools/ui up` mounts the directory read-only at its real path; `--java-home` points to it. |
| A launcher that starts its own JVM (`jpackage`, `install4j`) | omit `java`, set `"agent": true` | Leaves `JAVA_HOME` unset; the JVM still reads `JAVA_TOOL_OPTIONS` for the Swing agent. Naming `java.home` as well adds pre-start module checks without affecting launchers that ignore `JAVA_HOME`. |
| Non-Java application | omit `java` (and `agent`) | Sets no Java and attaches no agent (`agent` defaults to `false` when `java` is omitted). |

At the CLI, `tools/ui app start <name> --java <version | path>` (and `app_start`'s `java`
argument) accepts a feature version (`17`), a relative project path, or an absolute container
path. Host JDKs cannot be selected ad hoc at `app start` because container bind mounts are fixed
at `up`.

### BYO Java from a Linux host (`java.host`)

`java.host` lets a Linux developer mount an existing local JDK (for example one installed by
`mise` or Gradle toolchains) read-only into the sandbox without adding it to an image. It has
explicit limits enforced at `up`:

- **Linux hosts only.** A macOS JDK contains macOS binaries and cannot execute inside the Linux
  container; `up` refuses `java.host` on non-Linux hosts. Use an image JDK (`java-17`/`21`/`25`),
  a project image, or a Linux runtime in the project instead.
- **Standalone tarball JDKs only.** The directory must contain `bin/java` and `release`. System
  package JDKs under `/usr/lib/jvm` symlink into `/etc` (such as `cacerts` and `jvm.cfg`), which
  do not exist inside the container, so `/usr/lib/jvm` is refused.
- **No overlapping container paths.** Paths at or under `/`, `/usr`, `/etc`, `/opt/java`,
  `/opt/ui-sandbox`, `/opt/swing-agent`, `/home/desktop`, `/sandbox`, `/run`, `/tmp`, or the
  sandbox output directory are refused.
- **Changes require restart.** If you add or change a `java.host` path while the sandbox is
  running, run `tools/ui down` and `tools/ui up` so the new mount is attached.

### Running two Javas side by side

Because `sandbox-app` sets `JAVA_HOME` and `PATH` per application rather than globally, two
applications on different Java versions run side by side in the same sandbox, each with its own
Swing agent port. Provide a second JDK in any of three ways:

1. **Copy a second Temurin JDK into a project image** (also works with plain `docker build`):

   ```dockerfile
   ARG BASE
   FROM eclipse-temurin:25.0.3_9-jdk-noble@sha256:e94f1dc880339ab3884b69176b79c8dc4124b722e059c7ff7f0bf53b603a46f8 AS java-25
   FROM ${BASE}
   USER root
   COPY --from=java-25 /opt/java/openjdk /opt/java/25
   USER desktop
   ```

   Then point one recipe at `"java": "17"` and the second at `"java": "25"`.
2. **Use a runtime in the project's build output** via `"java": {"home": "<relative path>"}`.
3. **Mount a Linux host JDK** via `"java": {"host": ...}`.

### Runtime checks and Swing agent requirements

The Swing agent requires Java 17 or later, `java.instrument` (for `-javaagent`), `java.desktop`,
and `jdk.httpserver` (for its local MCP endpoint). Every full JDK or JRE from Java 17 upward
includes all four; custom `jlink` runtimes must list them in `--add-modules`.

- **Pre-start checks (`--java-home`):** Before starting the application, `sandbox-app` verifies
  that the directory exists, checks the ELF architecture of `bin/java` (when present) against the
  container's architecture, and reads `release` (when present) to verify `JAVA_VERSION >= 17` and
  that `MODULES` includes `java.instrument` and `jdk.httpserver`.
- **Declining cleanly without `jdk.httpserver`:** If a runtime was not checked via `release` and
  lacks `jdk.httpserver`, the agent checks `ModuleLayer.boot().findModule("jdk.httpserver")` in
  `premain`, prints `swing-agent: not started: this Java lacks jdk.httpserver`, and returns
  without aborting the JVM. `app start` reports `"agent": null` with that reason, and display
  tools continue to work on the running application.
- **Log diagnostics:** When a JVM fails to start because of missing `java.instrument` or an older
  Java version (`UnsupportedClassVersionError`), `app start` reports the specific cause from the
  application log.

## Recipes, services, and project commands

Projects declare reusable recipes, companion services, custom images, and host-side commands in
`ui-sandbox.json` (see [config.md](config.md)). This repository's root
[`ui-sandbox.json`](../ui-sandbox.json) and `sample/` directory (`sample/image/`,
`sample/services/echo/`, `sample/mcp/settings.json`, `sample/commands/echo-id`) are a live worked
example verified end to end by `tools/sample-test`.

### App recipes and `idle`

Once an app recipe is configured under `apps`, start it by name without repeating its flags or
command:

```bash
tools/ui app start demo
tools/ui idle                 # invokes the recipe's idleTool with wait:=true
tools/ui app restart demo
```

- Caller flags (`--mcp`, `--java`, `--plugins`, `--agent`, `--no-agent`, `--env`, `--wait`)
  override the recipe. Passing `-- <command...>` ignores the recipe and runs an ad hoc command in
  the caller's directory (with a note on stderr).
- Recipes with `freshDir` receive a new empty directory under `build/ui/<sandbox>/data/<app>/` on
  every start and restart; `tools/ui down` removes `data/`.
- Recipes with `image` verify that the running desktop's `ui-sandbox.images` chain includes that
  image and fail with the exact `down`/`up --image` fix otherwise.
- After an action that triggers background work, call `tools/ui idle [<app>]` (or `agent_call`
  with the recipe's `idleTool` and `{"wait": true}`), then `settle`.

### Companion services

Start configured services alongside the desktop at `up`, or manage them while the sandbox runs:

```bash
tools/ui up --size 1280x800 --service echo
tools/ui service logs echo --tail 50
tools/ui service restart echo
tools/ui service stop echo
tools/ui down --fresh         # also clears kept service files
```

- `--service` is repeatable and expands named service groups. All requested services are created
  and started before readiness checks run, so multi-service groups boot in parallel.
- Readiness probes wait for a log line logged since the current start (`ready.log`) or a TCP
  connection from the desktop container (`ready.port`).
- Files listed in `keep` are stored on the host under
  `build/ui/.host/<sandbox>/services/<name>/keep/`. They are copied into the container after
  `docker create` and before `docker start`, and copied back out after readiness, on `service stop`
  and `service restart`, and on `down`. `down --fresh` (or `sandbox_close` with `fresh: true`)
  removes them. The host keeps copies with mode 0600 and Docker restores them as root.
  A service running as another user must arrange access before reading restored files.
- `tools/ui status` emits a `service:` JSON line per service container with its `name`, `state`,
  and configured `address`.

### Project commands

Any verb not built into `tools/ui` is dispatched to `<commands>/<verb>` from `ui-sandbox.json`
when it is a regular executable inside the project root (not under `build/ui/`). Commands run on
the host in the caller's working directory with `UI_SANDBOX_ROOT`, `UI_SANDBOX_PROJECT`,
`UI_SANDBOX_NAME`, `UI_SANDBOX_DESKTOP`, `UI_SANDBOX_NETWORK`, `UI_SANDBOX_OUTPUT`, and
`UI_SANDBOX_UI` exported. Use `"$UI_SANDBOX_UI"` inside a project command to invoke `ui`
subcommands (for example `"$UI_SANDBOX_UI" service restart echo`).

`tools/ui help` lists project commands with the first comment line below their shebang, and both
`tools/ui help` and `tools/ui config check` warn if a file shadows a built-in `ui` command name.

## An application's MCP server, from the host

An application running in the sandbox may serve an MCP server of its own (for example built on
[`mcp/`](../mcp/README.md)), listening on the container's loopback (`127.0.0.1`), which nothing on
the host reaches directly. `tools/ui mcp` starts a relay and prints a URL on the host's loopback
that reaches it, and the MCP tool `mcp_url` returns both `url` and `port`:

```bash
tools/ui up --size 1280x800
url="$(tools/ui mcp)"                                # http://127.0.0.1:<port>/mcp
port="${url#http://127.0.0.1:}"
port="${port%/mcp}"
# Start the application configured to listen on 127.0.0.1:$port inside the container.
```

For a recipe with `mcp` configured in `ui-sandbox.json` (such as this repository's `sample` recipe,
which serves a live `:mcp` `sample_state` tool using `sample/mcp/settings.json`),
`tools/ui app start <name> --mcp` (or
`app_start` with `mcp: true`) automates this: it starts the relay if needed, passes the published
port in `portVariable`, renders any `settings.template` (`{{port}}`) into
`build/ui/.host/<sandbox>/mcp/<app>/<file>`, and copies that file into the recipe's `freshDir` on
every start and restart. `tools/ui mcp --json` prints `{"url", "port", "settings"}` (and `mcp_url`
returns `settings` whenever recipes declare `mcp.settings`).

- **The application listens on the host's published port number.** Docker forwards a published
  port to the container's address on its network, never to its loopback. The relay
  (`/usr/local/lib/desktop/mcp-relay`, baked into the desktop image) listens on the container's network address at its published internal
  port and forwards each connection byte for byte to `127.0.0.1:<port>` inside the container.
- **Host headers stay intact.** Because the relay copies bytes unchanged, each request keeps the
  `Host` header the host client sent (`127.0.0.1:<port>`). An endpoint that checks `Host` against
  its own bound port (as `mcp/` does) accepts the request when the application listens on that
  same port number inside the container.
- **Lifecycle.** `tools/ui mcp` starts the relay once and logs to `logs/mcp-relay.log`
  (`tools/ui logs mcp-relay`). Each sandbox has its own published port, and both the relay and the
  port go away with the container on `tools/ui down` or `sandbox_close`, leaving nothing running
  on the host.

## Things to know

- An application is the command `app start` ran and everything in its process group. `app stop`
  sends SIGTERM to the group, then SIGKILL after 10 s.
- Start applications with `app start`, not with a hook in `/etc/desktop/start.d/`: a failing hook
  terminates the container.
- `logs` with no name prints the whole container's output (services and applications prefixed by
  source). A named log never resolves outside `build/ui/<sandbox>/logs/`.
- Every command except `help`, `version`, `init`, `config`, `build --names`, and project commands
  checks Docker first and fails if Docker does not answer: an unreachable Docker daemon never reads
  as a sandbox that is down. `down` fails if Docker cannot list or remove the sandbox's
  containers/network, or if any remain afterward.
- `record start` and `record stop` write `build/ui/<sandbox>/video/<name>.mp4`. Recording stops
  automatically after `VIDEO_MAX_SECONDS`.
- `down` copies kept service files out of running services, stops applications, removes all
  sandbox containers and the network, and stops any active `watch --share` unit for the desktop.
  `down --fresh` also deletes kept service files under `build/ui/.host/<sandbox>/services/*/keep/`.
  `sweep` removes sandboxes left behind by a missing project or stopped desktop. Both locate
  sandboxes by the label `ui-sandbox.sandbox`. Never run `sweep --all` on a shared machine: it
  removes every sandbox on the host, including other sessions'.
