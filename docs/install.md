# Install ui-sandbox

Run these commands in the **root of your project's Git worktree**. Use a Linux host with
Docker and BuildKit, Git, Bash 3.2+, coreutils and Python 3.9+. The recommended install uses
[mise](https://mise.jdx.dev/) to download and pin the host tools. Your project can use
any build system. The desktop builds locally the first time you start it.

Read the [trust model](../SECURITY.md) before running an unfamiliar project. The host must
be able to run `docker info`. You don't need a host JDK for the one-file demo below.

## Let an agent set up an existing app

[Copy the setup prompt](../README.md#set-up-your-project-with-an-agent) into a coding agent
working in your project. It points directly to the [ui-sandbox skill](../skills/ui-sandbox/SKILL.md),
which the agent can read as plain Markdown. Review the changes and the screenshot it returns.

To keep the skill available for later tasks, use the optional
[Skills CLI](https://github.com/vercel-labs/skills) from your project root and select your agent.

```bash
npx skills add digitalpetri/ui-sandbox --skill ui-sandbox
```

This installs instructions. The setup step still needs to configure the app and install
the host tools. Once configured, try asking your agent to “Launch the app in ui-sandbox,
open the settings dialog, and show me a screenshot.”

## Start from an empty directory

This installs the host release and launches a Swing window from source using the container's
JDK. You can also use the example as a check after upgrading. The inline
`MISE_USE_VERSIONS_HOST=false` asks GitHub directly so setup works before the mise
version index picks up a release.

```bash
git init --quiet hello-ui
cd hello-ui
printf 'build/ui/\n' > .gitignore
cat > Hello.java <<'JAVA'
import javax.swing.*;

class Hello {
  public static void main(String[] args) {
    SwingUtilities.invokeLater(() -> {
      var window = new JFrame("Hello");
      var button = new JButton("Click me");
      button.setName("greeting");
      button.addActionListener(event -> button.setText("Hello from Docker"));
      window.add(button);
      window.setSize(360, 160);
      window.setDefaultCloseOperation(JFrame.EXIT_ON_CLOSE);
      window.setVisible(true);
    });
  }
}
JAVA
MISE_USE_VERSIONS_HOST=false mise exec github:digitalpetri/ui-sandbox@0.1.0 -- \
  ui init --app hello --java 17 -- java Hello.java
tools/ui config check
tools/ui up --size 1280x800
tools/ui app start hello
tools/ui perform click query.name=greeting
tools/ui locate query.name=greeting
tools/ui shot --out build/ui/hello.png
tools/ui down
```

Both `tools/ui up` and `tools/ui status` print a private viewer URL. Redact it before sharing logs.

The match should contain `Hello from Docker`. The screenshot remains in
`build/ui/hello.png` after teardown. If a command fails, use `tools/ui logs hello` and
`tools/ui status` to inspect the running sandbox, then `tools/ui down` to remove it.

## Add an existing application

1. Build the application on the host. Its runtime and other dependencies must work on Linux.
2. Add `build/ui/` to `.gitignore` if needed. Check with `git check-ignore build/ui/probe`.
   Init stops before writing project files if this path is tracked or unignored.
3. Substitute your own app name and command after `--` in the example above. A launch
   command is an argument list. Use `--build` for a build hint, which the tool displays
   without executing it. For a native app, omit `--java` and use `--image sandbox/image`
   to create a starter Dockerfile. [Install your application in that image](images.md).
4. Review and commit the generated files. To add recipes later, edit
   [ui-sandbox.json](config.md) and rerun `tools/ui init` without creation flags.

| File | What to review |
| --- | --- |
| `ui-sandbox.json` | Default image, applications, launch arguments and build hints |
| `mise.toml` or existing mise config, `mise.lock` | Tool version and locked download |
| `tools/ui`, `tools/ui-mcp` | Executable wrappers for that version |
| `.mcp.json` | The `ui` server alongside existing servers |
| `AGENTS.md` | Generated instructions between the marked comments |

Start your [MCP client](mcp.md) in the project root or pass the absolute path to the server.
If you use a `CLAUDE.md` file, include `@AGENTS.md` to share the same instructions.
The CLI and broker can select nested project roots at runtime. Inside a Git worktree
`ui init` writes to its top level, even when invoked from a subdirectory.

## Install without mise

Download the tarball and its matching `.sha256` file from the
[release](https://github.com/digitalpetri/ui-sandbox/releases/tag/v0.1.0).
In the download directory, verify and unpack them.

```bash
sha256sum -c ui-sandbox-0.1.0.tar.gz.sha256
mkdir -p "$HOME/.local/share"
tar -xzf ui-sandbox-0.1.0.tar.gz -C "$HOME/.local/share"
```

Back in your project root, prepare the app and ignore rule as above. Use the absolute
installation path and add `--no-mise` to skip the mise files and wrappers.

```bash
"$HOME/.local/share/ui-sandbox-0.1.0/bin/ui" init --no-mise --app hello --java 17 -- java Hello.java
mkdir -p tools
```

Create these executables under `tools/` and run `chmod +x tools/ui tools/ui-mcp`. Everyone
using these example wrappers needs the same installation relative to their home directory.

**tools/ui**

```bash
#!/usr/bin/env bash
export UI_SANDBOX_CALLER_DIR="$(pwd -P)"
exec "$HOME/.local/share/ui-sandbox-0.1.0/bin/ui" "$@"
```

**tools/ui-mcp**

```bash
#!/usr/bin/env bash
exec "$HOME/.local/share/ui-sandbox-0.1.0/bin/ui-mcp" "$@"
```

Use `tools/ui init --no-mise` and `tools/ui init --check --no-mise` on subsequent runs.

## Update a pin

Read **What a project must change** in the [changelog](../CHANGELOG.md). Replace the
version below with the release you want, stop the old desktop, then update the project.

```bash
tools/ui down
MISE_USE_VERSIONS_HOST=false mise use github:digitalpetri/ui-sandbox@0.1.0
mise lock
tools/ui init
tools/ui init --check
tools/ui config check
```

Restart the MCP client to pick up changed tools and instructions. Init refreshes the
marked section of `AGENTS.md` and recognizes its own wrapper templates. Use `--force`
only if you intend to replace edited wrappers or a conflicting `ui` server entry.
