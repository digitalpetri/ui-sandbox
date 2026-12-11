# Project configuration (`ui-sandbox.json`)

Each project configures `ui-sandbox` with one JSON file, `ui-sandbox.json`, at the project's root.
Both `tools/ui` and `tools/ui-mcp` read it through `lib/ui-sandbox/config.py`, using Python 3.9+'s
standard library alone.

Unknown keys are refused (with nearest-match suggestions and the reading release's version). Every
validation error is reported together before exiting non-zero.

## Project root discovery

When you run `tools/ui` (or `bin/ui`), it finds the project root as follows:

1. Start from the caller's working directory (`tools/ui` preserves it across `mise -C <root>` via
   `UI_SANDBOX_CALLER_DIR`). Starting from inside any `build/ui/` directory is refused before
   consulting git.
2. Walk up to the root of the current git worktree (`git rev-parse --show-toplevel`), taking the
   first directory outside `build/ui/` that contains `ui-sandbox.json` (which must resolve inside
   the project without traversing `build/ui/` at any symlink step).
3. Outside git, check only the working directory.

Stopping at the worktree root ensures a nested git worktree without a config never inherits a
parent directory's sandbox.

Commands that work without `ui-sandbox.json`: `help`, `version`, and `init`.

## Value forms

| Form | Rules |
| --- | --- |
| App name | `^[A-Za-z0-9][A-Za-z0-9._-]{0,63}$` |
| Project, service, image, context, or command name | `^[a-z][a-z0-9-]{0,31}$` |
| Service network alias | `^[a-z][a-z0-9-]{0,62}$` |
| Base image name | `desktop`, `java-17`, `java-21`, `java-25`. Project images cannot be named `desktop` or start with `java-`. |
| Tool name (`idleTool`) | `^[A-Za-z0-9_][A-Za-z0-9_.-]{0,127}$` |
| Project path | Relative, `/`-separated, normalized, and inside the project root after symlink resolution. Paths under `build/ui/` are refused for commands and config discovery. |
| Variable name | `^[A-Za-z_][A-Za-z0-9_]*$`. Application variables (`env`, `freshDir`, `mcp.portVariable`) cannot name reserved sandbox variables: `PATH`, `DISPLAY`, `XDG_RUNTIME_DIR`, `JAVA_HOME`, `JAVA_TOOL_OPTIONS`, `VNC_PASSWORD`, or anything starting with `DESKTOP_`, `SCREEN_`, `VIDEO_`, `SWING_AGENT_`, or `UI_SANDBOX_`. |
| Setting | A string, `{"fromEnv": "VAR"}`, or `{"fromEnv": "VAR", "default": "text"}`. Uses the caller's environment variable when set and non-empty, otherwise `default`, otherwise absent (not passed). |

## Top-level keys

| Key | Type | Default | Meaning |
| --- | --- | --- | --- |
| `name` | project name (required) | — | Project identifier used for the `ui-sandbox.project` Docker label, project image and service repository names, MCP instructions, and `AGENTS.md`. |
| `image` | base or project image name | `"desktop"` | Default image started by `tools/ui up` and `sandbox_open` when no image is specified. |
| `apps` | object: app name -> recipe | `{}` | Application launch recipes. Key order is preserved in `tools/ui help`, MCP instructions, and `AGENTS.md`. |
| `services` | object: service name -> service | `{}` | Companion containers on the sandbox network, plus named service groups. |
| `images` | object: image name -> project image | `{}` | Project Docker images built on a base image or another project image. See [images.md](images.md). |
| `commands` | project path (directory) | none | Directory holding host-side project command executables. |
| `notes` | list of strings | `[]` | Extra project notes included in MCP `initialize` instructions and the generated `AGENTS.md` section. |

## App recipes (`apps.<name>`)

| Key | Type | Default | Meaning |
| --- | --- | --- | --- |
| `command` | non-empty list of strings (required) | — | Command and arguments started in the project root inside the container (no shell unless invoked directly). |
| `java` | feature version string or object | none | Java runtime for the recipe: `"17"`, `"21"`, `"25"` (or any positive integer feature version for `/opt/java/<version>` in the image); `{"home": "<rel or abs path>"}` for a runtime in the project or container image; or `{"host": "<abs or ~/ path, or setting>"}` for a tarball JDK on a Linux host. |
| `agent` | boolean | `true` when `java` is set, else `false` | Whether `app start` attaches the Swing agent. Omit `java` and set `"agent": true` for launchers that manage their own JVM (such as a `jpackage` launcher). |
| `description` | string | none | One-line summary shown in `tools/ui help`, MCP instructions, and `AGENTS.md`. |
| `displayName` | string | the app name | Human-facing name (used by future VM backends). |
| `build` | string | none | Host command that builds the recipe's artifacts. Shown in `help`, MCP instructions, `AGENTS.md`, and missing-artifact hints. `ui` never runs it automatically. |
| `plugins` | project path | none | Directory of Swing agent plugins passed via `--plugins`. |
| `env` | object: variable name -> setting | `{}` | Environment variables passed to the application. |
| `freshDir` | variable name | none | Creates a fresh empty directory under `build/ui/<sandbox>/data/<name>/<UTC-timestamp>` on every start and restart and sets this environment variable to it. Removed at `down`. |
| `idleTool` | tool name | none | Plugin MCP tool implementing the idle contract (see below). Used by `tools/ui idle` and documented in MCP instructions. |
| `waitSeconds` | integer, `0` to `30` | `30` | Seconds `app start` waits for the Swing agent to answer. |
| `image` | base or project image name | none | Required image. `app start` fails if the running desktop does not include this image in its `ui-sandbox.images` chain. |
| `mcp` | object | none | Application MCP server configuration: `portVariable` (variable name receiving the relayed loopback port) and/or `settings` (`{"template": "<project path>", "file": "<filename>"}`). At least one is required; `settings` requires `freshDir`. |
| `stage` | list of project paths | `[]` | Paths to stage into future VM guests (validated now, ignored by Docker). |
| `backends` | object: `macos` / `windows` -> `{"command", "env", "stage", "java"}` | `{}` | Per-backend overrides for future VM backends (validated now, ignored by Docker). |

### Idle tool contract

A recipe's `idleTool` names a Swing agent plugin tool that:

- accepts `{"wait": true}` (boolean) and optional `timeout_ms` (integer);
- without `wait`, answers immediately with current status;
- with `{"wait": true}`, waits until background work is idle and the Swing event dispatch thread has
  processed what that work queued, or fails on timeout.

From the CLI, `tools/ui idle [<app>]` invokes the recipe's `idleTool` with `wait:=true`.

### Application MCP settings (`apps.<name>.mcp`)

When an application is started with `tools/ui app start <name> --mcp` (or `app_start` with
`mcp: true`):

- `tools/ui` starts the sandbox's MCP relay if it is not already running and obtains its published
  port on `127.0.0.1`.
- If `portVariable` is set, the application receives that port number in the named environment
  variable so it can bind `127.0.0.1:<port>` inside the container.
- If `settings` is set, `tools/ui` renders `settings.template` by replacing every `{{port}}` token
  (any other `{{...}}` placeholder is an error) into `build/ui/.host/<sandbox>/mcp/<app>/<file>`,
  and `sandbox-app` copies that file into the application's `freshDir` on every start and restart.

Without `--mcp`, neither `portVariable` nor `settings` is passed.

## Services (`services.<name>`)

A service cannot be named `desktop`. Each entry declares exactly one of `directory`, `image`, or
`services`:

- **Built service (`directory`):** Docker context directory (relative to the project root) with a
  `Dockerfile`, built and content-tagged as `ui-sandbox-<project>-service-<name>:<16-hex-tag>`.
- **Pinned image service (`image`):** Image reference pinned by digest,
  `<ref>@sha256:<64 hex digits>`. Unpinned image references are refused.
- **Service group (`services`):** List of concrete service names (groups cannot contain other
  groups). A group accepts only `services` and `description`.

| Key | Type | Default | Meaning |
| --- | --- | --- | --- |
| `directory` | project path | — | Build context directory containing `Dockerfile`. |
| `image` | digest-pinned image ref | — | Pre-built image reference (`<ref>@sha256:<64 hex>`). |
| `services` | non-empty list of service names | — | Service group members (non-groups). |
| `description` | string | none | One-line summary. |
| `alias` | alias name | the service name | Hostname and Docker network alias on the sandbox network. Must be unique across services and cannot be `desktop`. |
| `address` | string | none | Human- and agent-readable connection address (for example `http://echo:8080/`). Shown in `status`, MCP answers, instructions, and `AGENTS.md`. |
| `platform` | Docker platform string (e.g. `linux/amd64`) | none | Passed to `docker build` and `docker create`. |
| `buildArgs` | object: name -> setting | `{}` | Extra `--build-arg` values (allowed only with `directory`). Included in the image content tag. |
| `env` | object: variable name -> setting | `{}` | Container environment variables, passed via Docker's environment rather than command-line values. |
| `mounts` | list of `{"source": "<project path>", "target": "<absolute path>"}` | `[]` | Read-only bind mounts into the service container. |
| `ready` | `{"log": "<text>", "seconds": <1..600>}` or `{"port": <1..65535>, "seconds": <1..600>}` | none | Readiness probe (`seconds` defaults to `60`). `log` waits for a line logged since the container's current start; `port` checks TCP reachability at `<alias>:<port>` from the desktop container. |
| `keep` | list of absolute container file paths | `[]` | Regular files preserved across `service stop`, `service restart`, and `down` under `build/ui/.host/<sandbox>/services/<name>/keep/<path>`. Copied in after `docker create` (before `docker start`), and copied back out after readiness and before stopping. Restored files are root-owned with mode 0600. Cleared by `down --fresh` (or `sandbox_close` with `fresh: true`). |
| `backends` | object: `macos` / `windows` -> `{"command", "env", "stage"}` | `{}` | Overrides for future VM backends (validated now, ignored by Docker). |

## Project images (`images.<name>`)

Project images layer packages, tools, or extra JDKs onto a base image (`desktop`, `java-17`,
`java-21`, `java-25`) or another project image.

| Key | Type | Default | Meaning |
| --- | --- | --- | --- |
| `directory` | project path (required) | — | Docker build context directory (`.dockerignore` honored). |
| `dockerfile` | project path | `<directory>/Dockerfile` | Dockerfile whose final stage must begin `FROM ${BASE}` (or `FROM $BASE`). |
| `on` | base or project image name | `"desktop"` | Parent image. Cycles are refused. |
| `description` | string | none | One-line summary. |
| `buildArgs` | object: name -> setting | `{}` | Extra build arguments. `BASE` and `IMAGE` are reserved for `ui`. |
| `contexts` | object: context name -> path or setting | `{}` | Additional BuildKit named contexts (`--build-context <name>=<path>`). Paths may be relative to the project root, absolute, or begin with `~/`. Every file in each context is hashed into the image tag. |

See [images.md](images.md) for the full Dockerfile contract, reserved paths and ports, examples,
and pruning behavior.

## Project commands (`commands`)

Setting `"commands": "<dir>"` lets a project add host-side subcommands to `tools/ui` for any verb
not built into `ui`:

- Each command is a regular, executable file `<root>/<commands>/<verb>` whose name matches
  `^[a-z][a-z0-9-]{0,31}$` and whose resolution stays inside the project root without touching
  `build/ui/` at any step of a symlink chain (project-authored links directly to another file
  inside the project remain allowed).
- After project root discovery, verbs containing `/`, `.`, or a leading `-` are rejected before
  reading `ui-sandbox.json` or looking up any command file.
- Built-in `ui` commands always win. If a file in `commands` has a built-in name, it never runs and
  both `tools/ui help` and `tools/ui config check` warn about it.
- `tools/ui <verb> [<args>...]` executes the file directly via `exec` in the caller's working
  directory, preserving standard input, output, error, and exit code. Docker is not required unless
  the command invokes it.
- `tools/ui help` lists runnable project commands with the first comment line below their shebang.
- Project commands are CLI-only and are never exposed as MCP tools.

Every project command receives these environment variables:

| Variable | Value |
| --- | --- |
| `UI_SANDBOX_ROOT` | Absolute path of the project root. |
| `UI_SANDBOX_PROJECT` | Project `name` from `ui-sandbox.json`. |
| `UI_SANDBOX_NAME` | Sandbox name (`ui-sandbox-<slug>-<checksum>`). A service container is `$UI_SANDBOX_NAME-service-<service>`. |
| `UI_SANDBOX_DESKTOP` | Desktop container name (`$UI_SANDBOX_NAME-desktop`). |
| `UI_SANDBOX_NETWORK` | Sandbox Docker network name. |
| `UI_SANDBOX_OUTPUT` | Sandbox output directory (`<root>/build/ui/<sandbox>`). |
| `UI_SANDBOX_UI` | Absolute path of the `ui` executable invoking this command (for calling back, e.g. `"$UI_SANDBOX_UI" service restart echo`). |

## Validation and inspection

- `tools/ui config` prints the normalized configuration with all defaults applied as JSON.
- `tools/ui config check` validates `ui-sandbox.json`, verifies every existing project image
  Dockerfile's final stage begins `FROM ${BASE}`, warns if a default `ARG BASE=...` names a
  different `ui-sandbox` version than the pinned release, and checks `commands` for names that
  shadow built-in `ui` verbs. Run it in CI beside `tools/ui init --check`.

## Complete example

```json
{
  "name": "example",
  "image": "extras",
  "apps": {
    "demo": {
      "description": "Main Swing application on Java 17.",
      "build": "mise exec -- ./gradlew :app:installDist",
      "command": ["app/build/install/app/bin/app"],
      "java": "17",
      "plugins": "app/build/swing-plugins",
      "freshDir": "APP_DATA_DIR",
      "idleTool": "app_idle",
      "mcp": {
        "portVariable": "APP_MCP_PORT",
        "settings": {
          "template": "sandbox/mcp/agent.json",
          "file": "agent.json"
        }
      }
    },
    "demo-25": {
      "description": "Same application running on Java 25.",
      "command": ["app/build/install/app/bin/app"],
      "java": "25",
      "freshDir": "APP_DATA_DIR"
    },
    "xclock": {
      "description": "Non-Java window driven by display tools alone.",
      "command": ["xclock"]
    }
  },
  "services": {
    "echo": {
      "description": "Local HTTP echo server.",
      "directory": "sandbox/services/echo",
      "address": "http://echo:8080/",
      "ready": {"port": 8080, "seconds": 30},
      "keep": ["/data/id"]
    }
  },
  "images": {
    "extras": {
      "description": "Java 17 with Java 25 alongside and x11-apps.",
      "directory": "sandbox/image",
      "on": "java-17"
    }
  },
  "commands": "sandbox/commands",
  "notes": [
    "The main window is named mainFrame."
  ]
}
```
