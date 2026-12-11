# ui-sandbox

`ui-sandbox` provides a Docker-based virtual desktop, an HTTP display control server, an in-process
Swing instrumentation agent, a host CLI (`tools/ui`), and a stdio MCP server (`tools/ui-mcp`).

## Tech Stack

- Java 25 toolchain, managed through `mise` using `.mise.toml`, targeting Java 17 bytecode
  (`options.release = 17`). Run every Gradle and Java command through `mise exec --`.
- Gradle with the wrapper and the Kotlin DSL. Versions live in `gradle/libs.versions.toml`, and
  shared build conventions live in `build-logic/`.
- Spotless with google-java-format (`reflowLongStrings`). The format check runs as part of `check`.
- JUnit 6 for Java tests, and JSpecify for nullness annotations.
- Python 3.9+ standard library only for host tools (`bin/ui-mcp`, `lib/ui-sandbox/config.py`,
  `lib/ui-sandbox/init.py`, `tools/ui-tour-review`, `tools/scrub-check`) and
  `images/desktop/lib/mcp-relay`. The desktop control server (`images/desktop/lib/`) also uses
  NumPy and Pillow, which the desktop Docker image supplies (`python3-numpy`, `python3-pil`).

## Project Layout

| Path | Purpose |
| --- | --- |
| `mcp/` | Stateless Streamable HTTP MCP server on the JDK alone. Start at `mcp/README.md`. |
| `swing-agent/` | Java agent for inspecting and driving Swing applications, plus its protocol, plugin API, sample app, and sample plugin. Start at `swing-agent/README.md`. |
| `images/desktop/` | Java-free desktop Docker image, HTTP display control server (`desktop-control`), and MCP relay. |
| `images/java/` | Base Java images (`java-17`, `java-21`, `java-25`) on top of `desktop`, pinned by digest in `versions`. |
| `lib/swing/` | Swing driver scripts (`sandbox-app`, `agent-call`, `agent-find`, `agents.sh`), mounted read-only at `up`. |
| `lib/ui-sandbox/` | Config reader (`config.py`), `ui init` scaffolding (`init.py` and `templates/`), and Tailscale relay (`watch-share`). |
| `sandbox/` | Smoke window and display test runner (`sandbox/agent-tests/`). |
| `ui-sandbox.json`, `sample/` | Root sample project: recipes (`sample`, `sample-25`, `smoke`, `xclock`), `extras` image (`sample/image/`), `echo` service (`sample/services/echo/`), MCP settings template (`sample/mcp/`), and `sample/commands/echo-id`. |
| `docs/` | Usage guide (`guide.md`), config reference (`config.md`), and project image contract (`images.md`). |
| `bin/ui`, `tools/ui` | Host CLI (`bin/ui`) and checkout wrapper (`tools/ui`) for starting, driving, and removing one sandbox per project root. |
| `bin/ui-mcp`, `tools/ui-mcp` | MCP server (`ui`) over stdio (`bin/ui-mcp`) and checkout wrapper (`tools/ui-mcp`). |
| `tools/release-tarball` | Deterministic release tarball packer and publisher. |
| `tools/release-test` | End-to-end test of a packaged archive in a fresh consumer project. |
| `tools/sample-test` | End-to-end Docker sandbox test script driving the root sample project (run locally and in CI). |
| `tools/ui-tour-review` | Offline comparison page builder for paired screenshot captures. |
| `build-logic/` | Gradle convention plugins: `jdk.module` and `swing-agent.module`. |

## Common Commands

| Command | Purpose |
| --- | --- |
| `mise install` | Install the pinned JDK. |
| `mise exec -- ./gradlew build` | Compile (targeting Java 17), run `:mcp:test`, `:swing-agent:agent:test`, `:swing-agent:agent:headlessTest`, and check formatting. |
| `mise exec -- ./gradlew test headlessTest -PtestJava=17` | Run the headless Java test suites on Java 17. |
| `mise exec -- ./gradlew spotlessApply` | Format Java sources. |
| `mise exec -- ./gradlew :swing-agent:agent:test --tests '*ClassName*'` | Run one test class. |
| `tools/config-test` | Run the `ui-sandbox.json` config reader and validator tests. |
| `tools/ui-test` | Run the headless CLI tests (with a fake `docker` on `PATH`). |
| `tools/ui-mcp-test` | Run the headless MCP broker tests. |
| `tools/init-test` | Run the `ui init` scaffolding and `--check` tests. |
| `tools/ui-tour-review-test` | Run the tour review generator tests. |
| `tools/scrub-check-test` | Run the scrub check unit tests and verify every tracked file is clean. |
| `tools/mcp-relay-test` | Run the MCP relay tests. |
| `tools/ui init --check` | Verify generated project files (`AGENTS.md`, `.mcp.json`, wrappers) are up to date. |
| `tools/ui config check` | Validate `ui-sandbox.json`, project Dockerfiles, and project command names. |
| `tools/release-tarball 0.0.0-ci build/release` | Build and deterministically pack a CI release tarball. |
| `tools/sample-test` | Drive the root sample project end to end in Docker (images, recipes, `:mcp`, `sample_idle`, `echo`, screenshot, restart persistence). |
| `tools/ui agent-tests [--java 17\|25]` | Run the Swing agent's real-display suites in a sandbox of their own on Java 25 or Java 17 (about 8 minutes). |
| `tools/ui help` | List every sandbox command. |

<!-- ui-sandbox: begin. `tools/ui init` writes this section from ui-sandbox.json: edit that, and run it again. -->
## Running and Viewing a UI

Run every window in the UI sandbox, never on the developer's desktop. Each project root gets its own private Docker desktop. `tools/ui help` lists every command.

| Application | Java | Build it with | What it is |
| --- | --- | --- | --- |
| `sample` | 17, with the Swing agent | `mise exec -- ./gradlew :swing-agent:agent:agentInstall :swing-agent:sample-app:jar :swing-agent:agent:samplePluginDirectory` | The Swing agent's sample application on Java 17, with its Process tab, and the sample plugin. Idle tool: `sample_idle`. Supports `--mcp`. |
| `sample-25` | 25, with the Swing agent | `mise exec -- ./gradlew :swing-agent:agent:agentInstall :swing-agent:sample-app:jar :swing-agent:agent:samplePluginDirectory` | The same application on Java 25, beside the one on 17. |
| `smoke` | 17, with the Swing agent | `mise exec -- ./gradlew :swing-agent:agent:agentInstall` | A one-file window, for trying the sandbox. |
| `xclock` | none |  | A window that is not Java, driven by the display alone. Needs image `extras`. |

Services, for `sandbox_open`'s `services` or `tools/ui up --service`: `echo`, at `http://echo:8080/`.
Images, for `image` or `--image`: `extras` (the default; `sample/image/Dockerfile`; on `java-17`), and the base's `desktop`, `java-17`, `java-21`, `java-25`.

### With the `ui` tools

1. Build on the host. Call `sandbox_open` with any required image and services, then `app_start` with the recipe's `name`. Pass the absolute project root in `worktree` unless the server has that default.
2. Use `display_screenshot`, `display_click`, `display_type` and `display_key` for any window. For Swing apps with the agent, inspect components with `observe`, `locate` and `describe`, act with `perform`, wait for the event queue with `settle` and capture components with `screenshot`. If the recipe lists an idle tool and an action starts background work, call that tool through `agent_call` with `{"wait": true}` before `settle`.
3. Capture each visible change with `name` and `caption` to keep the screenshot as evidence. Include its file path in your report.
4. After a rebuild, `app_restart`. After a change to `sample/image/`, `sandbox_close` and `sandbox_open`. `sandbox_close` when you finish.

### From the shell

```bash
tools/ui up
tools/ui app start sample
tools/ui idle sample
tools/ui observe
tools/ui shot --out build/ui/shot.png
tools/ui down
```

Project commands: `tools/ui echo-id` (prints the id the echo service keeps).

- The sample's main window is named mainWindow.
- Bare `tools/ui up` defaults to `1920x1080`; pass `--size 1280x800` to match `sandbox_open`'s default.
- Never run `tools/ui sweep --all` on a shared machine: it removes every sandbox on the host.
<!-- ui-sandbox: end -->

## Conventions

- Run host helpers from the tool home with isolated Python. Project commands are trusted host
  code. Treat guest output as data. Use `lib/ui-sandbox/capture.py` for capture file operations.
- The CLI owns Docker lifecycle. The broker selects a worktree, invokes its wrapper and owns
  cancellation, joined opens and evidence. Preserve the CLI status format across versions.
- Update shared recipe interpretation in `lib/ui-sandbox/config.py` before changing the CLI,
  broker or generated instructions. Keep generated project guidance in `init.py`.

- Read `swing-agent/AGENTS.md` before changing the Swing agent or `:mcp`.
- Every new Java package has a `package-info.java` annotated with JSpecify's `@NullMarked`. Use
  `@Nullable` only for values that intentionally accept or return `null`.
- Add dependency and plugin versions to `gradle/libs.versions.toml`, not to a module's build file.
- Keep host Python tools (`bin/ui-mcp`, `lib/ui-sandbox/config.py`, `lib/ui-sandbox/init.py`,
  `tools/ui-tour-review`, `tools/scrub-check`) and `images/desktop/lib/mcp-relay` on the Python 3.9
  standard library with no third-party dependencies. Only the desktop control server
  (`images/desktop/lib/`) uses NumPy and Pillow, supplied by the desktop image.

## Testing

Keep a deliberately small, high-signal test suite:

- Write tests freely during development, then prune before merge to keep only tests that reproduce
  a real bug/regression or guard a tricky, non-obvious constraint (an invariant, ordering or
  concurrency requirement, boundary condition, or external specification rule).
- Give each kept test a comment explaining the bug it reproduces or the constraint it protects.
- Fix flaky tests with deterministic waits, not retries.
- Run the full suite before and after pruning.

### Bounds and output

JUnit fails a `:mcp` test that runs past 30 seconds, and Gradle stops that task past 10 minutes.
Test output appears in XML reports under `build/test-results/`, not on the console.

## Verification

Before reporting a change as done:

1. `mise exec -- ./gradlew spotlessApply`
2. `mise exec -- ./gradlew build`
3. `mise exec -- ./gradlew test headlessTest -PtestJava=17 --rerun-tasks --no-build-cache`
4. Python tool tests and checks:
   - `tools/config-test`
   - `tools/ui-test`
   - `tools/ui-mcp-test`
   - `tools/init-test`
   - `tools/ui-tour-review-test`
   - `tools/scrub-check-test`
   - `tools/mcp-relay-test`
   - `tools/ui init --check`
   - `tools/ui config check`
5. For UI or sandbox changes, exercise the sandbox directly and inspect any captured screenshots.
6. For release changes, pack committed HEAD and run `tools/release-test` on that archive.
   See [CONTRIBUTING.md](CONTRIBUTING.md) for the commands.

Report failures with their actual output, and state plainly when a step was skipped.
