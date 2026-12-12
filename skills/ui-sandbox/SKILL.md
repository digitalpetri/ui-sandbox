---
name: ui-sandbox
description: Set up ui-sandbox in a Git project or drive an existing Docker desktop through tools/ui or MCP. Use for launching Linux GUI apps, inspecting Swing components, testing interactions and collecting screenshots away from the user's desktop.
---

# UI Sandbox

Work in the **application's repository**. Run the GUI only in the sandbox. The desktop can read
the project, including ignored files, and reach the network. Review unfamiliar wrappers, builds
and Dockerfiles before running them. Keep secrets outside the mount. Never share the viewer URL
or paste raw `up` or `status` output into reports. Both can contain the viewer password.

## Find the right application

Read the project's instructions and look for `ui-sandbox.json` and `tools/ui`. If configured,
read the recipes and run `tools/ui help`. Use the project's pinned tools. Reuse the existing setup
when possible. If a pin or wrapper is missing, inspect the project history before replacing it.

For a new setup, inspect the build, launch scripts and packaging. Identify the actual GUI entry
point, its Linux runtime, the host build that produces it, and any services it needs. Ask which
app to use if several are plausible. Avoid substituting a demo for the user's app.

## Set up a project

1. Check for Linux, working Docker with BuildKit (`docker info`), Git, Bash 3.2+, coreutils,
   Python 3.9+ and mise. If mise is unavailable, see the
   [manual install](https://github.com/digitalpetri/ui-sandbox/blob/v0.1.0/docs/install.md#install-without-mise).
2. Work at the Git worktree root. Check `git ls-files -- build/ui` and
   `git check-ignore build/ui/probe`. If any output is tracked, stop and report it. If needed,
   append `/build/ui/` to the root `.gitignore` without disturbing existing rules.
3. Build on the host. The container sees the worktree read-only at the same path. Use a
   launch command that runs there without writing into the source tree. Keep build and
   launch separate. For example, adapt **all** the app-specific arguments below.

   ```bash
   MISE_USE_VERSIONS_HOST=false mise exec github:digitalpetri/ui-sandbox@0.1.0 -- \
     ui init --app editor --java 21 --build './gradlew :editor:jar' -- \
     java -jar editor/build/libs/editor.jar
   ```

   `--build` only records the build command. Choose Java 17, 21 or 25 for Swing.
   For a non-Java app, omit `--java`. If it needs packages, add `--image sandbox/image`
   before `--` and [complete the generated Dockerfile](https://github.com/digitalpetri/ui-sandbox/blob/v0.1.0/docs/images.md).
   The base desktop is minimal. Arguments after `--` are an argument vector, without shell expansion.
4. Review the config, mise pin and lock, wrappers, `.mcp.json` and generated section of
   `AGENTS.md`. Preserve existing instructions and client settings. Avoid `--force`.
   To add a recipe to an existing setup, edit
   [ui-sandbox.json](https://github.com/digitalpetri/ui-sandbox/blob/v0.1.0/docs/config.md)
   and run `tools/ui init` without creation flags. Keep `--no-mise` for manual installs.
5. Run `tools/ui config check` and `tools/ui init --check` (add `--no-mise` to the latter
   for manual installs). Verify the app below.
   The CLI works immediately. A client may need to reload its
   [MCP configuration](https://github.com/digitalpetri/ui-sandbox/blob/v0.1.0/docs/mcp.md)
   before the `ui` tools appear.

## Run and verify

Use the project instructions for the recipe, services and build. Check `tools/ui status`
or `sandbox_list` first. A down sandbox returns CLI status 1. If a session is already running,
check what is open before sending input. Pass the absolute project root as `worktree` on MCP calls.

| Step | CLI example | MCP |
| --- | --- | --- |
| Open | `tools/ui up --size 1280x800` | `sandbox_open` again while state is `starting` |
| Launch | `tools/ui app start editor` | `app_start` with the recipe name |
| Inspect Swing | `tools/ui observe`, then `tools/ui locate query.name=preview` | `observe`, `locate`, `describe` |
| Act on Swing | `tools/ui perform click query.name=preview` | `perform` with a query or current ref |
| Inspect any app | `tools/ui windows`, then `tools/ui shot --out build/ui/before.png` | `display_screenshot` |
| After rebuilding | `tools/ui app restart editor` | `app_restart` |
| Troubleshoot | `tools/ui logs editor` | `app_logs` |

For setup verification, choose a benign interaction with a visible result. Use a component
name you found during inspection.
Without a Swing agent, use current screenshot coordinates with `tools/ui click X Y` or
`display_click`. Reinspect after timeouts before repeating any action.

For asynchronous work, use the recipe's idle tool if present (`tools/ui idle editor` or
`agent_call` with `{"wait":true}`), then `settle` for Swing. Check the expected state explicitly.
Capture the result with `tools/ui shot --out build/ui/after.png` or an MCP screenshot with a
name and caption. Inspect the image. Report what changed, the evidence path and any blockers.

Close the sandbox you opened with `tools/ui down` or `sandbox_close` when finished unless
asked to leave it running. Leave existing sessions, kept service files and other worktrees alone.
