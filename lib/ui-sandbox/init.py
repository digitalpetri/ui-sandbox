#!/usr/bin/env python3
"""Implements `ui init`: creates or updates ui-sandbox project files.

Flags only (no interactive prompts), so agents and CI can run it repeatably:
  ui init [--name <name>] [--app <name> [--java <ver>] [--plugins <dir>]
          [--build <cmd>] [--fresh-dir <VAR>] [--idle-tool <tool>]
          [--description <text>] -- <command...>]
          [--image <dir>] [--no-mise] [--force] [--check]

Requires Python 3.9 or later and its standard library alone.
"""

import contextlib
import hashlib
import importlib.util
import json
import os
import posixpath
import re
import shutil
import stat
import subprocess
import sys
import tempfile

HOME = os.path.dirname(os.path.dirname(os.path.dirname(os.path.realpath(__file__))))
TEMPLATES_DIR = os.path.join(HOME, "lib", "ui-sandbox", "templates")
MISE_TOOL = "github:digitalpetri/ui-sandbox"

MCP_UI_ENTRY = {
    "command": "tools/ui-mcp",
    "args": ["--worktree", "."],
}

AGENTS_BEGIN = (
    "<!-- ui-sandbox: begin. `tools/ui init` writes this section from ui-sandbox.json: "
    "edit that, and run it again. -->"
)
AGENTS_END = "<!-- ui-sandbox: end -->"


def _load_config_module():
    path = os.path.join(HOME, "lib", "ui-sandbox", "config.py")
    spec = importlib.util.spec_from_file_location("ui_sandbox_config", path)
    module = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(module)
    return module


CONFIG = _load_config_module()

# Earlier wrapper templates (SHA-256 of UTF-8 bytes) that `ui init` upgrades automatically
# without needing `--force`. Current templates from lib/ui-sandbox/templates/ are added at load.
_LEGACY_TOOLS_UI_DRAFT = (
    "#!/usr/bin/env bash\n"
    "# Runs ui-sandbox's ui at the version mise.toml pins, in this worktree. Written by `ui init`.\n"
    "set -euo pipefail\n"
    'root="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd -P)"\n'
    'command -v mise > /dev/null || { echo "tools/ui needs mise: https://mise.jdx.dev/installing-mise.html" >&2; exit 127; }\n'
    'unset "${!__MISE_@}"\n'
    'UI_SANDBOX_CALLER_DIR="$(pwd -P)" exec mise -C "$root" exec -- ui "$@"\n'
).encode("utf-8")

_LEGACY_TOOLS_UI_MCP_DRAFT = (
    "#!/usr/bin/env bash\n"
    "# Runs ui-sandbox's ui-mcp at the version mise.toml pins, in this worktree. Written by `ui init`.\n"
    "set -euo pipefail\n"
    'root="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd -P)"\n'
    'command -v mise > /dev/null || { echo "tools/ui-mcp needs mise: https://mise.jdx.dev/installing-mise.html" >&2; exit 127; }\n'
    'unset "${!__MISE_@}"\n'
    'exec mise -C "$root" exec -- ui-mcp "$@"\n'
).encode("utf-8")

EARLIER_WRAPPER_HASHES = {
    "tools/ui": {hashlib.sha256(_LEGACY_TOOLS_UI_DRAFT).hexdigest()},
    "tools/ui-mcp": {hashlib.sha256(_LEGACY_TOOLS_UI_MCP_DRAFT).hexdigest()},
}


class InitError(Exception):
    """User-facing error reported with a `ui: ` prefix."""


USAGE = """\
Usage: tools/ui init [<option>...] [-- <command...>]

Creates or refreshes ui-sandbox project files without prompts.

Options:
  --name <name>          Project name (default: main worktree's directory name)
  --app <name>           Add one app recipe to a new ui-sandbox.json (command follows --)
  --java <version>       Java feature version for the recipe and default image (e.g. 17, 21, 25)
  --plugins <dir>        Swing agent plugins directory (with --app)
  --build <command>      Host build command shown in help and docs (with --app)
  --fresh-dir <VAR>      Environment variable receiving a fresh data directory (with --app)
  --idle-tool <tool>     Plugin idle tool name (with --app)
  --description <text>   One-line recipe description (with --app)
  --image <dir>          Add a project image and starter Dockerfile in <dir>
  --no-mise              Skip mise pin, lock, and wrappers; print what to put in tools/ui
  --force                Replace hand-edited wrappers and a differing .mcp.json ui entry
  --check                Change nothing; exit 1 naming each file a run would change
  -h, --help             Print this message\
"""


def _sha256(data):
    return hashlib.sha256(data).hexdigest()


def _inside(path, root):
    root_norm = root.rstrip("/") or "/"
    if root_norm == "/":
        return path.startswith("/")
    return path == root_norm or path.startswith(root_norm + "/")


def _git(directory, *arguments):
    env = {k: v for k, v in os.environ.items() if not k.startswith("GIT_")}
    try:
        ran = subprocess.run(
            ["git", "-C", directory, *arguments],
            stdin=subprocess.DEVNULL,
            capture_output=True,
            text=True,
            timeout=10,
            check=False,
            env=env,
        )
    except (OSError, subprocess.SubprocessError):
        return None
    return ran


def _clean_mise_env():
    return {
        k: v
        for k, v in os.environ.items()
        if not k.startswith("__MISE_") and k != "UI_SANDBOX_CALLER_DIR"
    }


def _assert_not_in_build_ui(cwd):
    candidates = [cwd, os.path.abspath(cwd), os.path.realpath(cwd)]
    pwd_env = os.environ.get("PWD")
    if pwd_env:
        try:
            if os.path.samefile(pwd_env, cwd):
                candidates.append(pwd_env)
        except OSError:
            pass
    for path in candidates:
        if CONFIG.has_build_ui_segment(path):
            raise InitError(
                f"{path}: inside build/ui/, which is sandbox output; run 'ui init' from your project directory"
            )


def _resolve_root(cwd):
    """Returns (project_root, in_git, main_worktree_dir)."""
    _assert_not_in_build_ui(cwd)
    ran = _git(cwd, "rev-parse", "--show-toplevel")
    if ran is None or ran.returncode != 0 or not ran.stdout.strip():
        real_cwd = os.path.realpath(cwd)
        return real_cwd, False, real_cwd

    root = os.path.realpath(ran.stdout.strip())
    if CONFIG.has_build_ui_segment(root):
        raise InitError(
            f"{root}: inside build/ui/, which is sandbox output; run 'ui init' from your project directory"
        )
    main_wt = root
    listed = _git(root, "worktree", "list", "--porcelain")
    if listed is not None and listed.returncode == 0:
        for line in listed.stdout.splitlines():
            if line.startswith("worktree "):
                main_wt = os.path.realpath(line[len("worktree ") :])
                break
    return root, True, main_wt


def _default_project_name(directory):
    raw = os.path.basename(directory.rstrip("/")) or "project"
    cleaned = re.sub(r"[^a-z0-9]+", "-", raw.lower()).strip("-")
    if not cleaned:
        cleaned = "project"
    if not cleaned[0].isalpha():
        cleaned = "p-" + cleaned
    cleaned = cleaned[:32].rstrip("-")
    if not cleaned or not re.fullmatch(CONFIG.DNS_NAME, cleaned):
        return "project"
    return cleaned


def _project_image_name(project_name):
    if project_name != "desktop" and not project_name.startswith("java-"):
        return project_name
    return "project"


def _assert_safe_target(root, rel_path):
    """Verifies that <root>/<rel_path> stays inside root with no symlink traversal."""
    real_root = os.path.realpath(root)
    norm = posixpath.normpath(rel_path)
    if norm in ("", ".", "..") or norm.startswith("../") or norm.startswith("/"):
        raise InitError(f"{rel_path}: invalid project path")

    parts = norm.split("/")
    cur = real_root
    for part in parts:
        cur = os.path.join(cur, part)
        if os.path.islink(cur):
            raise InitError(f"{rel_path}: refuses to write through symbolic link {cur}")
    if not _inside(os.path.realpath(cur), real_root):
        raise InitError(f"{rel_path}: leaves the project")
    if CONFIG._in_build_ui(cur, real_root):
        raise InitError(f"{rel_path}: lies under build/ui/, which ui init never writes to")
    return cur


def _current_umask():
    cur = os.umask(0)
    os.umask(cur)
    return cur


def _write_atomically(path, data, mode=None, executable=False):
    parent = os.path.dirname(path)
    os.makedirs(parent, exist_ok=True)
    if mode is None:
        if os.path.exists(path):
            mode = stat.S_IMODE(os.stat(path).st_mode)
        else:
            mode = (0o777 if executable else 0o666) & ~_current_umask()
    fd, tmp_path = tempfile.mkstemp(dir=parent, prefix=".ui-init-")
    try:
        with os.fdopen(fd, "wb") as handle:
            handle.write(data)
        os.chmod(tmp_path, mode)
        os.replace(tmp_path, path)
    except BaseException:
        with contextlib.suppress(OSError):
            os.remove(tmp_path)
        raise


def _read_template(name):
    path = os.path.join(TEMPLATES_DIR, name)
    try:
        with open(path, "rb") as handle:
            return handle.read()
    except OSError as exc:
        raise InitError(f"missing template {path}: {exc.strerror or exc}") from exc


def _parse_args(argv):
    opts = {
        "name": None,
        "app": None,
        "java": None,
        "plugins": None,
        "build": None,
        "fresh_dir": None,
        "idle_tool": None,
        "description": None,
        "image_dir": None,
        "no_mise": False,
        "force": False,
        "check": False,
        "command": None,
        "help": False,
    }

    value_flags = {
        "--name": "name",
        "--app": "app",
        "--java": "java",
        "--plugins": "plugins",
        "--build": "build",
        "--fresh-dir": "fresh_dir",
        "--idle-tool": "idle_tool",
        "--description": "description",
        "--image": "image_dir",
    }

    idx = 0
    while idx < len(argv):
        arg = argv[idx]
        if arg == "--":
            opts["command"] = list(argv[idx + 1 :])
            break
        if arg in ("-h", "--help"):
            opts["help"] = True
            return opts
        if arg == "--no-mise":
            opts["no_mise"] = True
            idx += 1
            continue
        if arg == "--force":
            opts["force"] = True
            idx += 1
            continue
        if arg == "--check":
            opts["check"] = True
            idx += 1
            continue
        if arg in value_flags:
            if idx + 1 >= len(argv):
                raise InitError(f"init: {arg} takes a value")
            opts[value_flags[arg]] = argv[idx + 1]
            idx += 2
            continue
        raise InitError(f"init: unknown option '{arg}': run 'tools/ui init --help'")

    if opts["app"] is not None:
        if opts["command"] is None or len(opts["command"]) == 0:
            raise InitError("init: --app requires a command after --")
    else:
        if opts["command"] is not None:
            raise InitError("init: a command after -- requires --app <name>")
        for flag, key in (
            ("--plugins", "plugins"),
            ("--build", "build"),
            ("--fresh-dir", "fresh_dir"),
            ("--idle-tool", "idle_tool"),
            ("--description", "description"),
        ):
            if opts[key] is not None:
                raise InitError(f"init: {flag} requires --app <name>")

    return opts


def _has_config_creation_flags(opts):
    return any(
        opts[key] is not None
        for key in (
            "name",
            "app",
            "java",
            "plugins",
            "build",
            "fresh_dir",
            "idle_tool",
            "description",
            "image_dir",
            "command",
        )
    )


def _build_new_config(root, main_wt, opts):
    project_name = opts["name"] if opts["name"] is not None else _default_project_name(main_wt)
    base_imgs = CONFIG.base_images()

    java_ver = opts["java"]
    if java_ver is not None:
        if not re.fullmatch(CONFIG.JAVA_VERSION, java_ver):
            raise InitError(f'init: --java "{java_ver}" is not a Java feature version, such as "17" or "25"')
        if f"java-{java_ver}" not in base_imgs:
            avail = ", ".join(img[len("java-") :] for img in base_imgs if img.startswith("java-"))
            raise InitError(f'init: no base image for Java {java_ver}: available base Java versions are {avail}')

    data = {"name": project_name}

    image_dir = opts["image_dir"]
    if image_dir is not None:
        img_name = _project_image_name(project_name)
        on_img = f"java-{java_ver}" if java_ver is not None else "desktop"
        data["image"] = img_name
    elif java_ver is not None:
        data["image"] = f"java-{java_ver}"

    if opts["app"] is not None:
        recipe = {}
        if opts["description"] is not None:
            recipe["description"] = opts["description"]
        if opts["build"] is not None:
            recipe["build"] = opts["build"]
        recipe["command"] = opts["command"]
        if java_ver is not None:
            recipe["java"] = java_ver
        if opts["plugins"] is not None:
            recipe["plugins"] = opts["plugins"]
        if opts["fresh_dir"] is not None:
            recipe["freshDir"] = opts["fresh_dir"]
        if opts["idle_tool"] is not None:
            recipe["idleTool"] = opts["idle_tool"]
        data["apps"] = {opts["app"]: recipe}

    if image_dir is not None:
        img_name = _project_image_name(project_name)
        on_img = f"java-{java_ver}" if java_ver is not None else "desktop"
        img_entry = {"directory": image_dir}
        if on_img != "desktop":
            img_entry["on"] = on_img
        data["images"] = {img_name: img_entry}

    # Validate the generated config with config.py's exact schema validator before writing anything.
    validator = CONFIG._Validator(root)
    normalized = validator.validate(data)
    if validator.problems:
        raise CONFIG.ConfigError(validator.problems)

    # Normalize paths inside data to match what config.py accepts.
    if image_dir is not None:
        img_name = _project_image_name(project_name)
        data["images"][img_name]["directory"] = normalized["images"][img_name]["directory"]
    if opts["app"] is not None and opts["plugins"] is not None:
        data["apps"][opts["app"]]["plugins"] = normalized["apps"][opts["app"]]["plugins"]

    return data, normalized


COMMITTED_MISE_FILES = ("mise.toml", ".mise.toml", "mise/config.toml", ".mise/config.toml")


def _extract_toml_pin_value(val):
    if isinstance(val, str):
        return val
    if isinstance(val, dict) and isinstance(val.get("version"), str):
        return val["version"]
    if isinstance(val, list) and val:
        return _extract_toml_pin_value(val[0])
    return "pinned"


def _parse_mise_pin_from_file(path):
    """Fallback TOML parser for when mise itself is unavailable or fails ls --local --json."""
    try:
        with open(path, encoding="utf-8") as handle:
            text = handle.read()
    except (OSError, UnicodeDecodeError):
        return None

    try:
        import tomllib  # Python 3.11+
    except ImportError:
        tomllib = None

    if tomllib is not None:
        try:
            parsed = tomllib.loads(text)
        except ValueError:
            return None
        tools = parsed.get("tools")
        if isinstance(tools, dict) and MISE_TOOL in tools:
            return _extract_toml_pin_value(tools[MISE_TOOL])
        return None

    # Python 3.9–3.10 fallback covering [tools] assignments, [tools."<tool>"] subtables,
    # and dotted tools."<tool>" keys.
    quoted = r"""(?:"github:digitalpetri/ui-sandbox"|'github:digitalpetri/ui-sandbox')"""
    assign_re = re.compile(rf"^\s*{quoted}\s*=\s*(.+?)\s*$")
    dotted_re = re.compile(rf"^\s*tools\s*\.\s*{quoted}(?:\s*\.\s*version)?\s*=\s*(.+?)\s*$")
    subtable_re = re.compile(rf"^\s*\[\s*tools\s*\.\s*{quoted}\s*\]\s*$")
    version_re = re.compile(r"^\s*version\s*=\s*(.+?)\s*$")

    section = ""
    in_tool_subtable = False
    for raw in text.splitlines():
        line = raw.split("#", 1)[0].strip()
        if not line:
            continue
        if line.startswith("["):
            if subtable_re.match(line):
                in_tool_subtable = True
                section = "tool_subtable"
            else:
                in_tool_subtable = False
                section = line
            continue
        if in_tool_subtable:
            m = version_re.match(line)
            if m:
                return m.group(1).strip().strip('"').strip("'")
            return "pinned"
        if section == "[tools]":
            m = assign_re.match(line)
            if m:
                raw_val = m.group(1).strip()
                vm = re.search(r"""version\s*=\s*(?:"([^"]+)"|'([^']+)')""", raw_val)
                if vm:
                    return vm.group(1) or vm.group(2)
                return raw_val.strip('"').strip("'")
        elif section == "":
            m = dotted_re.match(line)
            if m:
                return m.group(1).strip().strip('"').strip("'")
    if in_tool_subtable:
        return "pinned"
    return None


def _find_existing_mise_pin(root, mise_env):
    """Checks committed mise config files in <root> for an existing ui-sandbox pin.

    Prefers asking `mise -C <root> ls --local --json` directly (so every TOML form mise
    accepts is recognized) and filters strictly by source.path inside <root>. Falls back to
    parsing committed files only when mise is unavailable or `ls` fails.

    Returns (rel_filename, version_string) or (None, None).
    """
    real_root = os.path.realpath(root)
    committed_map = {}
    for rel in COMMITTED_MISE_FILES:
        full = os.path.join(real_root, rel)
        if os.path.isfile(full):
            committed_map[os.path.realpath(full)] = rel

    if not committed_map:
        return None, None

    if shutil.which("mise", path=mise_env.get("PATH")) is not None:
        query_env = dict(mise_env)
        trusted = query_env.get("MISE_TRUSTED_CONFIG_PATHS", "")
        query_env["MISE_TRUSTED_CONFIG_PATHS"] = f"{real_root}:{trusted}" if trusted else real_root
        ran = subprocess.run(
            ["mise", "-C", real_root, "ls", "--local", "--json"],
            stdin=subprocess.DEVNULL,
            capture_output=True,
            text=True,
            env=query_env,
            check=False,
        )
        if ran.returncode == 0:
            try:
                data = json.loads(ran.stdout)
            except ValueError:
                data = None
            if isinstance(data, dict):
                entries = data.get(MISE_TOOL)
                if isinstance(entries, list):
                    for entry in entries:
                        if not isinstance(entry, dict):
                            continue
                        src = entry.get("source")
                        src_path = src.get("path") if isinstance(src, dict) else None
                        if isinstance(src_path, str):
                            real_src = os.path.realpath(src_path)
                            if real_src in committed_map:
                                ver = entry.get("requested_version") or entry.get("version") or "pinned"
                                return committed_map[real_src], str(ver)
                return None, None

    for rel in COMMITTED_MISE_FILES:
        full = os.path.join(real_root, rel)
        if os.path.isfile(full):
            found = _parse_mise_pin_from_file(full)
            if found is not None:
                return rel, found
    return None, None


def _has_mise_lock_for_tool(root):
    """True when <root>/mise.lock exists as a regular file and locks MISE_TOOL."""
    lock_path = os.path.join(root, "mise.lock")
    if not os.path.isfile(lock_path):
        return False
    try:
        with open(lock_path, encoding="utf-8") as handle:
            text = handle.read()
    except (OSError, UnicodeDecodeError):
        return False

    try:
        import tomllib  # Python 3.11+
    except ImportError:
        tomllib = None

    if tomllib is not None:
        try:
            parsed = tomllib.loads(text)
        except ValueError:
            return False
        tools = parsed.get("tools")
        return isinstance(tools, dict) and bool(tools.get(MISE_TOOL))

    quoted = r"""(?:"github:digitalpetri/ui-sandbox"|'github:digitalpetri/ui-sandbox')"""
    return bool(re.search(rf"^\s*\[{{1,2}}\s*tools\s*\.\s*{quoted}(?:\s*\.|\s*\])", text, re.MULTILINE))


def _mise_target_file(root):
    for rel in (".mise.toml", "mise.toml", ".mise/config.toml", "mise/config.toml"):
        if os.path.isfile(os.path.join(root, rel)):
            return rel
    return "mise.toml"


def _format_cell(text):
    return text.replace("|", "\\|").replace("\n", " ")


def _example_up(cfg, app):
    """Keep the project's default image when it already includes the required base."""
    required = app["image"]
    image = cfg["image"]
    while required not in (None, "desktop", image):
        if image not in cfg["images"]:
            return f"tools/ui up --image {required}"
        image = cfg["images"][image]["on"]
    return "tools/ui up"


def render_agents_section(cfg, root):
    """Generates the AGENTS.md section between ui-sandbox markers from cfg and commands/."""
    lines = [
        AGENTS_BEGIN,
        "## Running and Viewing a UI",
        "",
        "Run every window in the UI sandbox, never on the developer's desktop. "
        "Each project root gets its own private Docker desktop. `tools/ui help` lists every command.",
    ]

    apps = cfg["apps"]
    if apps:
        lines.append("")
        lines.append("| Application | Java | Build it with | What it is |")
        lines.append("| --- | --- | --- | --- |")
        for app_name, app in apps.items():
            what_parts = []
            if app.get("description"):
                what_parts.append(CONFIG.sentence(app["description"]))
            if app.get("image"):
                what_parts.append(f"Needs image `{app['image']}`.")
            if app.get("idleTool"):
                what_parts.append(f"Idle tool: `{app['idleTool']}`.")
            if app.get("mcp") is not None:
                what_parts.append("Supports `--mcp`.")
            build_cell = f"`{_format_cell(app['build'])}`" if app.get("build") else ""
            lines.append(
                f"| `{_format_cell(app_name)}` | {_format_cell(CONFIG.describe_java(app, markdown=True))} "
                f"| {build_cell} | {_format_cell(' '.join(what_parts))} |"
            )

    services = cfg["services"]
    meta_lines = []
    if services:
        svc_parts = []
        for svc_name, svc in services.items():
            if svc.get("kind") == "group":
                members = ", ".join(f"`{m}`" for m in (svc.get("services") or ()))
                svc_parts.append(f"`{svc_name}` ({members})")
            elif svc.get("address"):
                svc_parts.append(f"`{svc_name}`, at `{svc['address']}`")
            else:
                svc_parts.append(f"`{svc_name}`")
        meta_lines.append(
            "Services, for `sandbox_open`'s `services` or `tools/ui up --service`: "
            + "; ".join(svc_parts)
            + "."
        )

    default_img = cfg["image"]
    base_imgs = CONFIG.base_images()
    project_images = cfg["images"]
    base_parts = [
        f"`{b}` (the default)" if b == default_img else f"`{b}`"
        for b in base_imgs
    ]
    if project_images:
        proj_parts = []
        for img_name, img in project_images.items():
            details = []
            if img_name == default_img:
                details.append("the default")
            details.append(f"`{img['dockerfile']}`")
            details.append(f"on `{img['on']}`")
            proj_parts.append(f"`{img_name}` ({'; '.join(details)})")
        meta_lines.append(
            "Images, for `image` or `--image`: "
            + ", ".join(proj_parts)
            + ", and the base's "
            + ", ".join(base_parts)
            + "."
        )
    else:
        meta_lines.append("Images, for `image` or `--image`: " + ", ".join(base_parts) + ".")

    if meta_lines:
        lines.append("")
        lines.extend(meta_lines)

    start_args = "the recipe's `name`" if apps else "a `name` and `command`"
    controls = "Use `display_screenshot`, `display_click`, `display_type` and `display_key` for any window."
    if any(app["agent"] for app in apps.values()):
        controls += (
            " For Swing apps with the agent, inspect components with `observe`, `locate` and `describe`, "
            "act with `perform`, wait for the event queue with `settle` and capture components with `screenshot`."
        )
    if any(app["agent"] and app["idleTool"] for app in apps.values()):
        controls += (
            " If the recipe lists an idle tool and an action starts background work, "
            'call that tool through `agent_call` with `{"wait": true}` before `settle`.'
        )
    img_dirs = sorted({img["directory"].rstrip("/") + "/" for img in project_images.values()})
    if img_dirs:
        dirs_text = ", ".join(f"`{d}`" for d in img_dirs)
        step4_img = f" After a change to {dirs_text}, `sandbox_close` and `sandbox_open`."
    else:
        step4_img = ""

    lines.extend(
        [
            "",
            "### With the `ui` tools",
            "",
            "1. Build on the host. Call `sandbox_open` with any required image and services, "
            f"then `app_start` with {start_args}. Pass the absolute project root in `worktree` "
            "unless the server has that default.",
            f"2. {controls}",
            "3. Capture each visible change with `name` and `caption` to keep the screenshot as evidence. "
            "Include its file path in your report.",
            f"4. After a rebuild, `app_restart`.{step4_img} `sandbox_close` when you finish.",
            "",
            "### From the shell",
            "",
            "```bash",
        ]
    )

    if apps:
        name, app = next(iter(apps.items()))
        lines.append(_example_up(cfg, app))
        lines.append(f"tools/ui app start {name}")
        if app["agent"] and app["idleTool"]:
            lines.append(f"tools/ui idle {name}")
        lines.append("tools/ui observe" if app["agent"] else "tools/ui windows")
    else:
        lines.extend(["tools/ui up", "tools/ui windows"])
    lines.append("tools/ui shot --out build/ui/shot.png")
    lines.append("tools/ui down")
    lines.append("```")

    runnable_cmds, _ = CONFIG.discover_commands(root, cfg["commands"])
    if runnable_cmds:
        cmd_parts = []
        for entry in runnable_cmds:
            if entry["summary"]:
                cmd_parts.append(f"`tools/ui {entry['name']}` ({entry['summary']})")
            else:
                cmd_parts.append(f"`tools/ui {entry['name']}`")
        lines.append("")
        lines.append("Project commands: " + "; ".join(cmd_parts) + ".")

    if cfg["notes"]:
        lines.append("")
        for note in cfg["notes"]:
            lines.append(f"- {note}")

    lines.append(AGENTS_END)
    return "\n".join(lines)


def _merge_agents_md(existing_text, section):
    """Replaces the marked ui-sandbox section in existing_text, or appends it.

    Preserves bytes outside the markers verbatim, including CRLF/LF line endings and trailing
    blank lines, across both initial append and refresh.
    """
    nl = "\r\n" if (existing_text is not None and "\r\n" in existing_text) else "\n"
    rendered = section.replace("\n", nl)

    if existing_text is None or existing_text == "":
        return rendered + nl

    begin_re = re.compile(r"^<!--\s*ui-sandbox:\s*begin\b.*?-->[ \t]*(?=\r?\n|$)", re.MULTILINE)
    end_re = re.compile(r"^<!--\s*ui-sandbox:\s*end\s*-->[ \t]*(?=\r?\n|$)", re.MULTILINE)

    begin_match = begin_re.search(existing_text)
    end_match = end_re.search(existing_text)

    if (begin_match is None) != (end_match is None):
        raise InitError("AGENTS.md: unmatched ui-sandbox marker (expected both begin and end markers)")

    if begin_match is not None and end_match is not None:
        if end_match.start() < begin_match.end():
            raise InitError("AGENTS.md: ui-sandbox end marker appears before begin marker")
        return existing_text[: begin_match.start()] + rendered + existing_text[end_match.end() :]

    if existing_text.endswith("\r\n\r\n") or existing_text.endswith("\n\n"):
        sep = ""
    elif existing_text.endswith("\r\n") or existing_text.endswith("\n"):
        sep = nl
    else:
        sep = nl + nl
    return existing_text + sep + rendered + nl


def _run_init(argv):
    opts = _parse_args(argv)
    if opts["help"]:
        print(USAGE)
        return 0

    root, in_git, main_wt = _resolve_root(os.getcwd())
    version = CONFIG.tool_version()
    is_release = version != "checkout"
    is_self_checkout = (not is_release) and (os.path.realpath(root) == os.path.realpath(HOME))

    check_mode = opts["check"]
    force = opts["force"]
    no_mise = opts["no_mise"]

    changed_files = []
    messages = []
    warnings = []
    planned_writes = []  # list of (rel_path, target_path, data_bytes, mode_or_None)

    if not in_git:
        warnings.append("ui: not in a git worktree: the MCP server (tools/ui-mcp) requires a git worktree")

    # ---- Phase 1: preflight every check and target before writing anything ----

    # 0. Check gitignore for build/ui/ before touching any file.
    if in_git:
        ignored = _git(root, "check-ignore", "-q", "build/ui/probe")
        if ignored is not None and ignored.returncode != 0:
            print("ui: git does not ignore build/ui/: add 'build/ui/' to .gitignore", file=sys.stderr)
            return 1

    # 1. ui-sandbox.json
    config_path = _assert_safe_target(root, CONFIG.CONFIG_FILE)
    config_exists = os.path.exists(config_path)

    if config_exists:
        if not os.path.isfile(config_path):
            raise InitError(f"{CONFIG.CONFIG_FILE} exists and is not a regular file")
        if _has_config_creation_flags(opts):
            raise InitError("ui-sandbox.json exists: edit it")
        cfg = CONFIG.load(root)
        messages.append(f"unchanged {CONFIG.CONFIG_FILE}")
    else:
        raw_cfg, cfg = _build_new_config(root, main_wt, opts)
        config_bytes = (json.dumps(raw_cfg, indent=2, ensure_ascii=False) + "\n").encode("utf-8")
        changed_files.append(CONFIG.CONFIG_FILE)
        planned_writes.append((CONFIG.CONFIG_FILE, config_path, config_bytes, None))
        messages.append(f"wrote {CONFIG.CONFIG_FILE}")

    # 2. <dir>/Dockerfile when --image was given on a fresh config
    if opts["image_dir"] is not None:
        img_name = _project_image_name(cfg["name"])
        dockerfile_rel = cfg["images"][img_name]["dockerfile"]
        dockerfile_path = _assert_safe_target(root, dockerfile_rel)
        if os.path.exists(dockerfile_path):
            if not os.path.isfile(dockerfile_path):
                raise InitError(f"{dockerfile_rel} exists and is not a regular file")
            messages.append(f"kept {dockerfile_rel} (already exists)")
        else:
            starter_bytes = _read_template("Dockerfile.starter")
            changed_files.append(dockerfile_rel)
            planned_writes.append((dockerfile_rel, dockerfile_path, starter_bytes, None))
            messages.append(f"wrote {dockerfile_rel}")

    # 3. mise.toml (or existing .mise.toml / mise/config.toml) and mise.lock
    mise_env = _clean_mise_env()
    need_mise_use = False
    need_mise_lock = False
    mise_target_rel = None
    mise_target_path = None
    if no_mise:
        messages.append("skipped mise.toml (--no-mise)")
    elif not is_release:
        messages.append("skipped mise.toml (running from a checkout, not a release)")
    else:
        pinned_file, pinned_ver = _find_existing_mise_pin(root, mise_env)
        mise_target_rel = pinned_file if pinned_file is not None else _mise_target_file(root)
        mise_target_path = _assert_safe_target(root, mise_target_rel)
        lock_path = _assert_safe_target(root, "mise.lock")
        if os.path.exists(lock_path) and not os.path.isfile(lock_path):
            raise InitError("mise.lock exists and is not a regular file")

        if pinned_file is not None:
            messages.append(f"kept {pinned_file} (already pinned to {pinned_ver})")
        else:
            need_mise_use = True
            changed_files.append(mise_target_rel)
            messages.append(f"wrote {mise_target_rel}")

        has_lock = _has_mise_lock_for_tool(root)
        if need_mise_use or not has_lock:
            need_mise_lock = True
            changed_files.append("mise.lock")
            messages.append("wrote mise.lock")
        else:
            messages.append("unchanged mise.lock")

        if (need_mise_use or need_mise_lock) and not check_mode:
            if shutil.which("mise", path=mise_env.get("PATH")) is None:
                raise InitError(
                    "init needs mise to pin ui-sandbox (or pass --no-mise): "
                    "https://mise.jdx.dev/installing-mise.html"
                )

    # 4. Wrappers: tools/ui and tools/ui-mcp
    if no_mise:
        messages.append("skipped tools/ui (--no-mise)")
        messages.append("skipped tools/ui-mcp (--no-mise)")
    elif is_self_checkout:
        messages.append("kept tools/ui (ui-sandbox checkout wrapper)")
        messages.append("kept tools/ui-mcp (ui-sandbox checkout wrapper)")
    else:
        for rel_path, tpl_name in (("tools/ui", "tools-ui.sh"), ("tools/ui-mcp", "tools-ui-mcp.sh")):
            target_path = _assert_safe_target(root, rel_path)
            template_bytes = _read_template(tpl_name)
            current_hash = _sha256(template_bytes)
            known_hashes = {current_hash} | EARLIER_WRAPPER_HASHES.get(rel_path, set())

            if not os.path.exists(target_path):
                changed_files.append(rel_path)
                planned_writes.append((rel_path, target_path, template_bytes, 0o755))
                messages.append(f"wrote {rel_path}")
                continue

            if not os.path.isfile(target_path):
                raise InitError(f"{rel_path} exists and is not a regular file")

            with open(target_path, "rb") as handle:
                existing_bytes = handle.read()
            existing_hash = _sha256(existing_bytes)
            existing_mode = stat.S_IMODE(os.stat(target_path).st_mode)

            if existing_hash == current_hash and existing_mode == 0o755:
                messages.append(f"unchanged {rel_path}")
            elif existing_hash in known_hashes or force:
                changed_files.append(rel_path)
                planned_writes.append((rel_path, target_path, template_bytes, 0o755))
                messages.append(f"wrote {rel_path}")
            else:
                warnings.append(f"ui: {rel_path} was edited by hand and kept (pass --force to replace)")
                messages.append(f"kept {rel_path} (edited by hand; pass --force to replace)")

    # 5. .mcp.json (preserve existing mode when updating, honor umask when creating)
    mcp_rel = ".mcp.json"
    mcp_path = _assert_safe_target(root, mcp_rel)
    if not os.path.exists(mcp_path):
        mcp_data = {"mcpServers": {"ui": dict(MCP_UI_ENTRY)}}
        mcp_bytes = (json.dumps(mcp_data, indent=2, ensure_ascii=False) + "\n").encode("utf-8")
        changed_files.append(mcp_rel)
        planned_writes.append((mcp_rel, mcp_path, mcp_bytes, None))
        messages.append(f"wrote {mcp_rel}")
    else:
        if not os.path.isfile(mcp_path):
            raise InitError(f"{mcp_rel} exists and is not a regular file")
        mcp_mode = stat.S_IMODE(os.stat(mcp_path).st_mode)
        try:
            with open(mcp_path, encoding="utf-8") as handle:
                mcp_data = json.load(handle)
        except (OSError, ValueError) as exc:
            raise InitError(f"{mcp_rel}: cannot parse JSON: {exc}") from exc
        if not isinstance(mcp_data, dict):
            raise InitError(f"{mcp_rel}: top level must be a JSON object")

        servers = mcp_data.get("mcpServers")
        if servers is None:
            servers = {}
            mcp_data["mcpServers"] = servers
        elif not isinstance(servers, dict):
            raise InitError(f"{mcp_rel}: mcpServers must be a JSON object")

        if "ui" not in servers:
            servers["ui"] = dict(MCP_UI_ENTRY)
            mcp_bytes = (json.dumps(mcp_data, indent=2, ensure_ascii=False) + "\n").encode("utf-8")
            changed_files.append(mcp_rel)
            planned_writes.append((mcp_rel, mcp_path, mcp_bytes, mcp_mode))
            messages.append(f"wrote {mcp_rel}")
        elif servers["ui"] == MCP_UI_ENTRY:
            messages.append(f"unchanged {mcp_rel}")
        elif force:
            servers["ui"] = dict(MCP_UI_ENTRY)
            mcp_bytes = (json.dumps(mcp_data, indent=2, ensure_ascii=False) + "\n").encode("utf-8")
            changed_files.append(mcp_rel)
            planned_writes.append((mcp_rel, mcp_path, mcp_bytes, mcp_mode))
            messages.append(f"wrote {mcp_rel}")
        else:
            warnings.append(f"ui: {mcp_rel}: existing mcpServers.ui differs and was kept (pass --force to replace)")
            messages.append(f"kept {mcp_rel} (mcpServers.ui differs; pass --force to replace)")

    # 6. AGENTS.md (preserve exact bytes outside markers, line endings, and existing mode)
    agents_rel = "AGENTS.md"
    agents_path = _assert_safe_target(root, agents_rel)
    existing_agents = None
    agents_mode = None
    if os.path.exists(agents_path):
        if not os.path.isfile(agents_path):
            raise InitError(f"{agents_rel} exists and is not a regular file")
        agents_mode = stat.S_IMODE(os.stat(agents_path).st_mode)
        try:
            with open(agents_path, "r", encoding="utf-8", newline="") as handle:
                existing_agents = handle.read()
        except (OSError, UnicodeDecodeError) as exc:
            raise InitError(f"{agents_rel}: cannot read UTF-8 text: {exc}") from exc

    section = render_agents_section(cfg, root)
    new_agents = _merge_agents_md(existing_agents, section)
    if existing_agents == new_agents:
        messages.append(f"unchanged {agents_rel}")
    else:
        changed_files.append(agents_rel)
        planned_writes.append((agents_rel, agents_path, new_agents.encode("utf-8"), agents_mode))
        messages.append(f"wrote {agents_rel}")

    # ---- Phase 2: check mode or commit planned operations ----

    if check_mode:
        for warning in warnings:
            print(warning, file=sys.stderr)
        if changed_files:
            for rel in changed_files:
                print(f"would change {rel}")
            return 1
        print("ui-sandbox init check passed")
        return 0

    # Perform mise pin & lock before writing ui-sandbox.json so a lock failure leaves
    # creation flags retryable on the exact same command once the release is reachable.
    if need_mise_use:
        ran_use = subprocess.run(
            ["mise", "-C", root, "use", "--path", mise_target_path, f"{MISE_TOOL}@{version}"],
            stdin=subprocess.DEVNULL,
            capture_output=True,
            text=True,
            env=mise_env,
            check=False,
        )
        if ran_use.returncode != 0:
            detail = ran_use.stderr.strip() or ran_use.stdout.strip() or f"exit {ran_use.returncode}"
            raise InitError(f"mise use failed: {detail}")

    if need_mise_lock:
        ran_lock = subprocess.run(
            ["mise", "-C", root, "lock"],
            stdin=subprocess.DEVNULL,
            capture_output=True,
            text=True,
            env=mise_env,
            check=False,
        )
        if ran_lock.returncode != 0 or not _has_mise_lock_for_tool(root):
            detail = ran_lock.stderr.strip() or ran_lock.stdout.strip() or f"exit {ran_lock.returncode}"
            last_line = detail.splitlines()[-1] if detail else f"exit {ran_lock.returncode}"
            raise InitError(
                f"mise lock failed ({last_line}): rerun 'tools/ui init' once the release is available"
            )

    for _rel, target_path, data_bytes, mode in planned_writes:
        _write_atomically(target_path, data_bytes, mode=mode)

    for warning in warnings:
        print(warning, file=sys.stderr)

    for line in messages:
        print(line)

    # Next-step hints.
    if no_mise:
        print(
            "next: create executable tools/ui and tools/ui-mcp wrappers pointing to your installed "
            "ui-sandbox bin/ui (passing UI_SANDBOX_CALLER_DIR=\"$(pwd -P)\") and bin/ui-mcp"
        )
    if cfg["apps"]:
        name, app = next(iter(cfg["apps"].items()))
        build = f"build on the host ({app['build']}), then " if app["build"] else ""
        print(f"next: {build}run '{_example_up(cfg, app)}' and 'tools/ui app start {name}'")
    else:
        print("next: run 'tools/ui up' to start the sandbox")

    claude_md = os.path.join(root, "CLAUDE.md")
    has_claude_ref = False
    if os.path.isfile(claude_md):
        try:
            with open(claude_md, encoding="utf-8") as handle:
                has_claude_ref = "@AGENTS.md" in handle.read()
        except OSError:
            pass
    if not has_claude_ref:
        print("next: Claude Code reads AGENTS.md only through a CLAUDE.md containing '@AGENTS.md'")

    return 0


def main(argv=None):
    args = sys.argv[1:] if argv is None else list(argv)
    try:
        return _run_init(args)
    except CONFIG.ConfigError as exc:
        for problem in exc.problems:
            print(problem, file=sys.stderr)
        return 1
    except InitError as exc:
        print(f"ui: {exc}", file=sys.stderr)
        return 1


if __name__ == "__main__":
    sys.exit(main())
