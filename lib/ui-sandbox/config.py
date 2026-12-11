#!/usr/bin/env python3
"""Reads, validates, and normalizes ui-sandbox.json.

Used directly by bin/ui-mcp (imported) and invoked by bin/ui as:
  python3 config.py check <root>
  python3 config.py check-dockerfile <root> <dockerfile-rel> <on>
  python3 config.py show <root>
  python3 config.py fields <root>

Requires Python 3.9 or later and its standard library alone.
"""

import difflib
import json
import os
import posixpath
import re
import sys
import tempfile

HOME = os.path.dirname(os.path.dirname(os.path.dirname(os.path.realpath(__file__))))

CONFIG_FILE = "ui-sandbox.json"

APP_NAME = r"^[A-Za-z0-9][A-Za-z0-9._-]{0,63}$"
DNS_NAME = r"^[a-z][a-z0-9-]{0,31}$"
ALIAS_NAME = r"^[a-z][a-z0-9-]{0,62}$"
TOOL_NAME = r"^[A-Za-z0-9_][A-Za-z0-9_.-]{0,127}$"
VARIABLE_NAME = r"^[A-Za-z_][A-Za-z0-9_]*$"
JAVA_VERSION = r"^[1-9][0-9]*$"
DIGEST_IMAGE = r"^[A-Za-z0-9][A-Za-z0-9._:/-]*@sha256:[0-9a-f]{64}$"
PLATFORM_RE = r"^[a-z0-9._-]+/[a-z0-9._-]+(/[a-z0-9._-]+)?$"

# Environment variables reserved for the sandbox, the desktop session, and the Swing agent.
SANDBOX_VARIABLES = (
    "PATH",
    "DISPLAY",
    "XDG_RUNTIME_DIR",
    "JAVA_HOME",
    "JAVA_TOOL_OPTIONS",
    "VNC_PASSWORD",
)
SANDBOX_PREFIXES = (
    "DESKTOP_",
    "SCREEN_",
    "VIDEO_",
    "SWING_AGENT_",
    "UI_SANDBOX_",
)

BACKENDS = ("macos", "windows")

# Built-in CLI verbs that a project command cannot shadow.
BUILTIN_COMMANDS = (
    "agent-tests",
    "agents",
    "app",
    "build",
    "call",
    "click",
    "config",
    "describe",
    "desktop",
    "down",
    "drag",
    "exec",
    "help",
    "idle",
    "images",
    "init",
    "key",
    "locate",
    "logs",
    "mcp",
    "move",
    "observe",
    "perform",
    "pointer",
    "read",
    "record",
    "scroll",
    "service",
    "settle",
    "shot",
    "status",
    "sweep",
    "tools",
    "type",
    "up",
    "version",
    "watch",
    "windows",
)

TOP_LEVEL_KEYS = ("name", "image", "apps", "services", "images", "commands", "notes")
APP_KEYS = (
    "command",
    "java",
    "agent",
    "description",
    "displayName",
    "build",
    "plugins",
    "env",
    "freshDir",
    "idleTool",
    "waitSeconds",
    "image",
    "mcp",
    "stage",
    "backends",
)
APP_BACKEND_KEYS = ("command", "env", "stage", "java")
MCP_KEYS = ("portVariable", "settings")
MCP_SETTINGS_KEYS = ("template", "file")
SERVICE_KEYS = (
    "directory",
    "image",
    "services",
    "description",
    "alias",
    "address",
    "platform",
    "buildArgs",
    "env",
    "mounts",
    "ready",
    "keep",
    "backends",
)
SERVICE_GROUP_KEYS = ("services", "description")
SERVICE_MOUNT_KEYS = ("source", "target")
SERVICE_READY_KEYS = ("log", "port", "seconds")
SERVICE_BACKEND_KEYS = ("command", "env", "stage")
IMAGE_KEYS = ("directory", "dockerfile", "on", "description", "buildArgs", "contexts")
SETTING_KEYS = ("fromEnv", "default")
JAVA_OBJECT_KEYS = ("home", "host")


class ConfigError(Exception):
    """One or more validation or parse problems in ui-sandbox.json."""

    def __init__(self, problems):
        self.problems = list(problems)
        super().__init__("\n".join(self.problems))


def tool_version():
    version_file = os.path.join(HOME, "lib", "ui-sandbox", "VERSION")
    try:
        with open(version_file, encoding="utf-8") as handle:
            value = handle.read().strip()
            if value:
                return value
    except OSError:
        pass
    return "checkout"


def base_images():
    """Returns the available base images: desktop plus java-<version> from images/java/versions."""
    images = ["desktop"]
    versions_file = os.path.join(HOME, "images", "java", "versions")
    found = []
    try:
        with open(versions_file, encoding="utf-8") as handle:
            for raw in handle:
                line = raw.strip()
                if not line or line.startswith("#"):
                    continue
                parts = line.split()
                if parts:
                    found.append(parts[0])
    except OSError:
        found = ["17", "21", "25"]
    for ver in found:
        images.append(f"java-{ver}")
    return tuple(images)


def is_sandbox_variable(name):
    return name in SANDBOX_VARIABLES or name.startswith(SANDBOX_PREFIXES)


def _no_constant(name):
    raise ValueError(f"{name} is not valid JSON")


def _type_name(value):
    if value is None:
        return "null"
    if isinstance(value, bool):
        return "a boolean"
    if isinstance(value, int):
        return "an integer"
    if isinstance(value, float):
        return "a number"
    if isinstance(value, str):
        return "a string"
    if isinstance(value, list):
        return "a list"
    if isinstance(value, dict):
        return "an object"
    return type(value).__name__


def _inside(path, root):
    root_norm = root.rstrip("/") or "/"
    if root_norm == "/":
        return path.startswith("/")
    return path == root_norm or path.startswith(root_norm + "/")


def has_build_ui_segment(path):
    """True when normpath(path) contains a consecutive 'build/ui' directory segment."""
    norm = os.path.normpath(path)
    parts = [p for p in norm.split(os.sep) if p]
    for idx in range(len(parts) - 1):
        if parts[idx] == "build" and parts[idx + 1] == "ui":
            return True
    return False


def _in_build_ui_lexical(path, real_root):
    """True when path lies inside <real_root>/build/ui (or any build/ui outside real_root)."""
    norm = os.path.normpath(path)
    if _inside(norm, real_root):
        rel = os.path.relpath(norm, real_root)
        if rel == ".":
            return False
        parts = rel.split(os.sep)
        return any(parts[idx] == "build" and parts[idx + 1] == "ui" for idx in range(len(parts) - 1))
    return has_build_ui_segment(norm)


def _in_build_ui(path, root):
    real_path = os.path.realpath(path)
    real_root = os.path.realpath(root)
    return _in_build_ui_lexical(real_path, real_root)


def resolve_trusted_path(root, rel_path, max_links=40):
    """Resolves <root>/<rel_path> step by step, refusing any symlink step through build/ui/
    and any final path outside root.

    Returns (status, resolved_path) where status is one of:
      'ok'       - resolved inside real_root without touching build/ui/
      'build_ui' - a path component or intermediate symlink step touched build/ui/
      'outside'  - final resolved path lies outside real_root
      'loop'     - exceeded max_links symbolic link hops
    """
    real_root = os.path.realpath(root)
    cur = real_root
    pending = [p for p in rel_path.replace("\\", "/").split("/") if p]
    links = 0

    while pending:
        part = pending.pop(0)
        if part in ("", "."):
            continue
        if part == "..":
            cur = os.path.dirname(cur)
        else:
            cur = os.path.join(cur, part)

        if _in_build_ui_lexical(cur, real_root):
            return "build_ui", cur

        if os.path.islink(cur):
            links += 1
            if links > max_links:
                return "loop", cur
            target = os.readlink(cur)
            target_parts = [p for p in target.split(os.sep) if p]
            if os.path.isabs(target):
                cur = os.path.sep
            else:
                cur = os.path.dirname(cur)
            pending = target_parts + pending

    final = os.path.normpath(cur)
    if _in_build_ui_lexical(final, real_root):
        return "build_ui", final
    if not _inside(final, real_root):
        return "outside", final
    return "ok", final


def _is_int(value):
    return isinstance(value, int) and not isinstance(value, bool)


class _Validator:
    def __init__(self, root):
        self.root = os.path.realpath(root)
        self.version = tool_version()
        self.base_images = base_images()
        self.problems = []

    def error(self, path, message):
        if path:
            self.problems.append(f"ui: {CONFIG_FILE}: {path}: {message}")
        else:
            self.problems.append(f"ui: {CONFIG_FILE}: {message}")

    def check_unknown_keys(self, obj, known, path):
        known_set = set(known)
        for key in obj:
            if key not in known_set:
                matches = difflib.get_close_matches(key, known, n=1, cutoff=0.6)
                hint = f': did you mean "{matches[0]}"?' if matches else ""
                self.error(
                    path,
                    f'no key "{key}"{hint} (ui-sandbox {self.version} reads this file; '
                    "a newer release may know the key)",
                )

    def check_string(self, value, path, allow_empty=True):
        if not isinstance(value, str):
            self.error(path, f"a string, not {_type_name(value)}")
            return None
        if "\x00" in value:
            self.error(path, "must not contain a NUL character")
            return None
        if not allow_empty and not value:
            self.error(path, "must not be empty")
            return None
        return value

    def check_string_list(self, value, path, min_items=0, non_empty_first=False):
        if not isinstance(value, list):
            self.error(path, f"a list of strings, not {_type_name(value)}")
            return None
        if len(value) < min_items:
            self.error(path, f"must hold at least {min_items} item" + ("" if min_items == 1 else "s"))
            return None
        result = []
        ok = True
        for idx, item in enumerate(value):
            if not isinstance(item, str):
                self.error(f"{path}[{idx}]", f"a string, not {_type_name(item)}")
                ok = False
                continue
            if "\x00" in item:
                self.error(f"{path}[{idx}]", "must not contain a NUL character")
                ok = False
                continue
            if non_empty_first and idx == 0 and not item:
                self.error(f"{path}[0]", "must not be empty")
                ok = False
                continue
            result.append(item)
        return result if ok else None

    def check_project_path(self, value, path):
        raw = self.check_string(value, path, allow_empty=False)
        if raw is None:
            return None
        if "\\" in raw:
            self.error(path, f'"{raw}" must use "/" as its separator')
            return None
        if raw.startswith("/"):
            self.error(path, f'"{raw}" must be relative to the project root')
            return None

        norm = posixpath.normpath(raw)
        if norm == ".." or norm.startswith("../"):
            self.error(path, f'"{raw}" leaves the project')
            return None

        # Follow symlinks (including dangling ones) on both the raw and normalized paths so
        # neither a direct link nor a `link/../inside` traversal can escape the project root.
        for candidate in (raw, norm):
            resolved = os.path.realpath(os.path.join(self.root, candidate))
            if not _inside(resolved, self.root):
                self.error(path, f'"{raw}" leaves the project')
                return None

        return norm

    def check_abs_container_path(self, value, path, allow_root=True):
        raw = self.check_string(value, path, allow_empty=False)
        if raw is None:
            return None
        if "\n" in raw or "\r" in raw:
            self.error(path, "must not contain a line break")
            return None
        if not raw.startswith("/"):
            self.error(path, f'"{raw}" must be an absolute path')
            return None
        norm = posixpath.normpath(raw)
        if not allow_root and norm == "/":
            self.error(path, '"/" is not a file path')
            return None
        return norm

    def check_variable_name(self, name, path, check_reserved=False):
        if not isinstance(name, str) or not re.fullmatch(VARIABLE_NAME, name):
            self.error(path, f'"{name}" is not a variable name')
            return False
        if check_reserved and is_sandbox_variable(name):
            if name == "JAVA_HOME":
                self.error(path, 'JAVA_HOME is the sandbox\'s own: name the Java in "java"')
            else:
                self.error(path, f"{name} is the sandbox's own")
            return False
        return True

    def check_setting(self, value, path):
        if isinstance(value, str):
            if "\x00" in value:
                self.error(path, "must not contain a NUL character")
                return None
            return value
        if not isinstance(value, dict):
            self.error(path, f'a string or {{"fromEnv": ...}}, not {_type_name(value)}')
            return None

        self.check_unknown_keys(value, SETTING_KEYS, path)
        if "fromEnv" not in value:
            self.error(path, 'missing required key "fromEnv"')
            return None

        env_var = self.check_string(value["fromEnv"], f"{path}.fromEnv", allow_empty=False)
        if env_var is not None and not re.fullmatch(VARIABLE_NAME, env_var):
            self.error(f"{path}.fromEnv", f'"{env_var}" is not a variable name')
            env_var = None

        normalized = {"fromEnv": env_var} if env_var is not None else None
        if "default" in value:
            default = self.check_string(value["default"], f"{path}.default", allow_empty=True)
            if normalized is not None and default is not None:
                normalized["default"] = default
        return normalized

    def check_env_map(self, value, path, check_reserved=False):
        if not isinstance(value, dict):
            self.error(path, f"an object, not {_type_name(value)}")
            return {}
        result = {}
        for var, spec in value.items():
            if not self.check_variable_name(var, path, check_reserved=check_reserved):
                continue
            normalized = self.check_setting(spec, f"{path}.{var}")
            if normalized is not None:
                result[var] = normalized
        return result

    def check_build_args(self, value, path, forbidden=()):
        if not isinstance(value, dict):
            self.error(path, f"an object, not {_type_name(value)}")
            return {}
        result = {}
        for var, spec in value.items():
            if not self.check_variable_name(var, path, check_reserved=False):
                continue
            if var in forbidden:
                self.error(path, f"{var} is ui's own build argument")
                continue
            normalized = self.check_setting(spec, f"{path}.{var}")
            if normalized is not None:
                result[var] = normalized
        return result

    def check_host_path_value(self, value, path):
        if not value.startswith("/") and not value.startswith("~/"):
            self.error(path, f'"{value}" must be an absolute path or begin with "~/"')
            return False
        return True

    def check_java(self, value, path):
        if isinstance(value, str):
            if not re.fullmatch(JAVA_VERSION, value):
                self.error(path, f'"{value}" is not a Java feature version, such as "25"')
                return None
            return value

        if not isinstance(value, dict):
            self.error(path, f'a Java feature version or {{"home"|"host": ...}}, not {_type_name(value)}')
            return None

        self.check_unknown_keys(value, JAVA_OBJECT_KEYS, path)
        present = [key for key in JAVA_OBJECT_KEYS if key in value]
        if len(present) == 0:
            self.error(path, 'give one of "home" and "host"')
            return None
        if len(present) > 1:
            self.error(path, 'give one of "home" and "host", not both')
            return None

        if "home" in value:
            raw = self.check_string(value["home"], f"{path}.home", allow_empty=False)
            if raw is None:
                return None
            if raw.startswith("/"):
                return {"home": posixpath.normpath(raw)}
            rel = self.check_project_path(raw, f"{path}.home")
            return {"home": rel} if rel is not None else None

        host_spec = value["host"]
        if isinstance(host_spec, str):
            raw = self.check_string(host_spec, f"{path}.host", allow_empty=False)
            if raw is None or not self.check_host_path_value(raw, f"{path}.host"):
                return None
            return {"host": raw}
        setting = self.check_setting(host_spec, f"{path}.host")
        if setting is None:
            return None
        if isinstance(setting, dict) and "default" in setting:
            if not setting["default"] or not self.check_host_path_value(setting["default"], f"{path}.host.default"):
                return None
        return {"host": setting}

    def validate(self, data):
        if not isinstance(data, dict):
            self.error("", f"top level must be an object, not {_type_name(data)}")
            return None

        self.check_unknown_keys(data, TOP_LEVEL_KEYS, "")

        # name (required)
        project_name = None
        if "name" not in data:
            self.error("name", "required")
        else:
            raw_name = self.check_string(data["name"], "name", allow_empty=False)
            if raw_name is not None:
                if not re.fullmatch(DNS_NAME, raw_name):
                    self.error(
                        "name",
                        f'"{raw_name}" is not a project\'s name: lowercase letters, digits and \'-\', '
                        "from a letter, at most 32",
                    )
                else:
                    project_name = raw_name

        # images (validated before top-level image and apps, so image references can be checked)
        images = {}
        raw_images = data.get("images", {})
        if not isinstance(raw_images, dict):
            self.error("images", f"an object, not {_type_name(raw_images)}")
            raw_images = {}
        else:
            for img_name, img_spec in raw_images.items():
                if not re.fullmatch(DNS_NAME, img_name):
                    self.error(
                        "images",
                        f'"{img_name}" is not an image\'s name: lowercase letters, digits and \'-\', '
                        "from a letter, at most 32",
                    )
                    continue
                if img_name == "desktop" or img_name.startswith("java-"):
                    self.error(
                        "images",
                        f'"{img_name}" is a base image\'s name: a project image may not be "desktop" '
                        'nor begin with "java-"',
                    )
                    continue
                images[img_name] = self.validate_image(img_name, img_spec)

        known_images = list(self.base_images) + list(images.keys())
        known_image_set = set(known_images)

        # Check images.*.on references and cycles.
        for img_name, img in images.items():
            on = img["on"]
            if on is not None and on not in known_image_set:
                self.error(
                    f"images.{img_name}.on",
                    f'no image "{on}": the images are {", ".join(known_images)}',
                )
        self.check_image_cycles(images)

        # Top-level image
        default_image = "desktop"
        if "image" in data:
            raw_image = self.check_string(data["image"], "image", allow_empty=False)
            if raw_image is not None:
                if raw_image not in known_image_set:
                    self.error(
                        "image",
                        f'no image "{raw_image}": the images are {", ".join(known_images)}',
                    )
                else:
                    default_image = raw_image

        # apps
        apps = {}
        raw_apps = data.get("apps", {})
        if not isinstance(raw_apps, dict):
            self.error("apps", f"an object, not {_type_name(raw_apps)}")
        else:
            for app_name, app_spec in raw_apps.items():
                if not re.fullmatch(APP_NAME, app_name):
                    self.error(
                        "apps",
                        f'"{app_name}" is not an application\'s name: letters, digits, \'.\', \'_\' '
                        "and '-', from a letter or digit, at most 64",
                    )
                    continue
                apps[app_name] = self.validate_app(app_name, app_spec, known_images, known_image_set)

        # services
        services = {}
        raw_services = data.get("services", {})
        if not isinstance(raw_services, dict):
            self.error("services", f"an object, not {_type_name(raw_services)}")
        else:
            for svc_name, svc_spec in raw_services.items():
                if not re.fullmatch(DNS_NAME, svc_name):
                    self.error(
                        "services",
                        f'"{svc_name}" is not a service\'s name: lowercase letters, digits and \'-\', '
                        "from a letter, at most 32",
                    )
                    continue
                if svc_name == "desktop":
                    self.error("services", '"desktop" is the desktop\'s own name: name the service something else')
                    continue
                services[svc_name] = self.validate_service(svc_name, svc_spec)

            self.check_service_references(services)

        # commands
        commands = None
        if "commands" in data:
            commands = self.check_project_path(data["commands"], "commands")
            if commands is not None and _in_build_ui(os.path.join(self.root, commands), self.root):
                self.error("commands", f'"{data["commands"]}" lies under build/ui/, which is never run on the host')
                commands = None

        # notes
        notes = []
        if "notes" in data:
            checked_notes = self.check_string_list(data["notes"], "notes", min_items=0)
            if checked_notes is not None:
                notes = checked_notes

        return {
            "name": project_name,
            "image": default_image,
            "apps": apps,
            "services": services,
            "images": images,
            "commands": commands,
            "notes": notes,
        }

    def validate_app(self, name, spec, known_images, known_image_set):
        path = f"apps.{name}"
        if not isinstance(spec, dict):
            self.error(path, f"an object, not {_type_name(spec)}")
            return {}

        self.check_unknown_keys(spec, APP_KEYS, path)

        command = None
        if "command" not in spec:
            self.error(f"{path}.command", "required")
        else:
            command = self.check_string_list(spec["command"], f"{path}.command", min_items=1, non_empty_first=True)

        java = None
        if "java" in spec:
            java = self.check_java(spec["java"], f"{path}.java")

        if "agent" in spec:
            if not isinstance(spec["agent"], bool):
                self.error(f"{path}.agent", f"a boolean, not {_type_name(spec['agent'])}")
                agent = java is not None
            else:
                agent = spec["agent"]
        else:
            agent = "java" in spec and spec["java"] is not None

        description = None
        if "description" in spec:
            description = self.check_string(spec["description"], f"{path}.description")

        display_name = name
        if "displayName" in spec:
            checked = self.check_string(spec["displayName"], f"{path}.displayName", allow_empty=False)
            if checked is not None:
                display_name = checked

        build = None
        if "build" in spec:
            build = self.check_string(spec["build"], f"{path}.build", allow_empty=False)

        plugins = None
        if "plugins" in spec:
            plugins = self.check_project_path(spec["plugins"], f"{path}.plugins")

        env = {}
        if "env" in spec:
            env = self.check_env_map(spec["env"], f"{path}.env", check_reserved=True)

        fresh_dir = None
        if "freshDir" in spec:
            raw_fd = self.check_string(spec["freshDir"], f"{path}.freshDir", allow_empty=False)
            if raw_fd is not None and self.check_variable_name(raw_fd, f"{path}.freshDir", check_reserved=True):
                fresh_dir = raw_fd

        idle_tool = None
        if "idleTool" in spec:
            raw_it = self.check_string(spec["idleTool"], f"{path}.idleTool", allow_empty=False)
            if raw_it is not None:
                if not re.fullmatch(TOOL_NAME, raw_it):
                    self.error(f"{path}.idleTool", f'"{raw_it}" is not a tool name')
                else:
                    idle_tool = raw_it

        wait_seconds = 30
        if "waitSeconds" in spec:
            raw_ws = spec["waitSeconds"]
            if not _is_int(raw_ws):
                self.error(f"{path}.waitSeconds", f"an integer from 0 to 30, not {_type_name(raw_ws)}")
            elif raw_ws < 0 or raw_ws > 30:
                self.error(f"{path}.waitSeconds", f"must be from 0 to 30, not {raw_ws}")
            else:
                wait_seconds = raw_ws

        image = None
        if "image" in spec:
            raw_img = self.check_string(spec["image"], f"{path}.image", allow_empty=False)
            if raw_img is not None:
                if raw_img not in known_image_set:
                    self.error(
                        f"{path}.image",
                        f'no image "{raw_img}": the images are {", ".join(known_images)}',
                    )
                else:
                    image = raw_img

        mcp = None
        if "mcp" in spec:
            mcp = self.validate_app_mcp(spec["mcp"], f"{path}.mcp", fresh_dir, "freshDir" in spec)

        stage = []
        if "stage" in spec:
            if not isinstance(spec["stage"], list):
                self.error(f"{path}.stage", f"a list of paths, not {_type_name(spec['stage'])}")
            else:
                for idx, item in enumerate(spec["stage"]):
                    checked = self.check_project_path(item, f"{path}.stage[{idx}]")
                    if checked is not None:
                        stage.append(checked)

        backends = {}
        if "backends" in spec:
            backends = self.validate_app_backends(spec["backends"], f"{path}.backends")

        return {
            "command": command,
            "java": java,
            "agent": agent,
            "description": description,
            "displayName": display_name,
            "build": build,
            "plugins": plugins,
            "env": env,
            "freshDir": fresh_dir,
            "idleTool": idle_tool,
            "waitSeconds": wait_seconds,
            "image": image,
            "mcp": mcp,
            "stage": stage,
            "backends": backends,
        }

    def validate_app_mcp(self, spec, path, fresh_dir, has_fresh_dir):
        if not isinstance(spec, dict):
            self.error(path, f"an object, not {_type_name(spec)}")
            return None

        self.check_unknown_keys(spec, MCP_KEYS, path)
        if "portVariable" not in spec and "settings" not in spec:
            self.error(path, 'give at least one of "portVariable" and "settings"')
            return None

        port_variable = None
        if "portVariable" in spec:
            raw_pv = self.check_string(spec["portVariable"], f"{path}.portVariable", allow_empty=False)
            if raw_pv is not None and self.check_variable_name(raw_pv, f"{path}.portVariable", check_reserved=True):
                port_variable = raw_pv

        settings = None
        if "settings" in spec:
            raw_s = spec["settings"]
            if not isinstance(raw_s, dict):
                self.error(f"{path}.settings", f"an object, not {_type_name(raw_s)}")
            else:
                self.check_unknown_keys(raw_s, MCP_SETTINGS_KEYS, f"{path}.settings")
                template = None
                if "template" not in raw_s:
                    self.error(f"{path}.settings.template", "required")
                else:
                    template = self.check_project_path(raw_s["template"], f"{path}.settings.template")

                file_name = None
                if "file" not in raw_s:
                    self.error(f"{path}.settings.file", "required")
                else:
                    raw_f = self.check_string(raw_s["file"], f"{path}.settings.file", allow_empty=False)
                    if raw_f is not None:
                        if "\n" in raw_f or "\r" in raw_f:
                            self.error(f"{path}.settings.file", "must not contain a line break")
                        elif "/" in raw_f or "\\" in raw_f or raw_f in (".", ".."):
                            self.error(f"{path}.settings.file", f'"{raw_f}" must be a single file name')
                        else:
                            file_name = raw_f

                if fresh_dir is None and not has_fresh_dir:
                    self.error(f"{path}.settings", "needs freshDir, the directory the file is written to")

                if template is not None and file_name is not None:
                    settings = {"template": template, "file": file_name}

        return {"portVariable": port_variable, "settings": settings}

    def validate_app_backends(self, spec, path):
        if not isinstance(spec, dict):
            self.error(path, f"an object, not {_type_name(spec)}")
            return {}

        self.check_unknown_keys(spec, BACKENDS, path)
        result = {}
        for backend in BACKENDS:
            if backend not in spec:
                continue
            bpath = f"{path}.{backend}"
            bspec = spec[backend]
            if not isinstance(bspec, dict):
                self.error(bpath, f"an object, not {_type_name(bspec)}")
                continue
            self.check_unknown_keys(bspec, APP_BACKEND_KEYS, bpath)
            entry = {}
            if "command" in bspec:
                cmd = self.check_string_list(bspec["command"], f"{bpath}.command", min_items=1, non_empty_first=True)
                if cmd is not None:
                    entry["command"] = cmd
            if "env" in bspec:
                entry["env"] = self.check_env_map(bspec["env"], f"{bpath}.env", check_reserved=True)
            if "stage" in bspec:
                if not isinstance(bspec["stage"], list):
                    self.error(f"{bpath}.stage", f"a list of paths, not {_type_name(bspec['stage'])}")
                else:
                    stage = []
                    for idx, item in enumerate(bspec["stage"]):
                        checked = self.check_project_path(item, f"{bpath}.stage[{idx}]")
                        if checked is not None:
                            stage.append(checked)
                    entry["stage"] = stage
            if "java" in bspec:
                java = self.check_java(bspec["java"], f"{bpath}.java")
                if java is not None:
                    entry["java"] = java
            result[backend] = entry
        return result

    def validate_service(self, name, spec):
        path = f"services.{name}"
        if not isinstance(spec, dict):
            self.error(path, f"an object, not {_type_name(spec)}")
            return {"kind": None}

        self.check_unknown_keys(spec, SERVICE_KEYS, path)

        kinds = [k for k in ("directory", "image", "services") if k in spec]
        if len(kinds) == 0:
            self.error(path, "give one of directory, image and services")
            return {"kind": None}
        if len(kinds) > 1:
            self.error(path, f"give one of directory, image and services, not {' and '.join(kinds)}")

        description = None
        if "description" in spec:
            description = self.check_string(spec["description"], f"{path}.description")

        if "services" in spec:
            for key in spec:
                if key in SERVICE_KEYS and key not in SERVICE_GROUP_KEYS and key not in ("directory", "image"):
                    self.error(path, f'a service group takes only services and description, not "{key}"')
            members = self.check_string_list(spec["services"], f"{path}.services", min_items=1)
            return {
                "kind": "group",
                "services": members or [],
                "description": description,
            }

        kind = "directory" if "directory" in spec else "image"
        directory = None
        image = None

        if "directory" in spec:
            directory = self.check_project_path(spec["directory"], f"{path}.directory")

        if "image" in spec:
            raw_img = self.check_string(spec["image"], f"{path}.image", allow_empty=False)
            if raw_img is not None:
                if not re.fullmatch(DIGEST_IMAGE, raw_img):
                    self.error(f"{path}.image", "pin it by digest: <ref>@sha256:<64 hex digits>")
                else:
                    image = raw_img

        alias = name
        if "alias" in spec:
            raw_alias = self.check_string(spec["alias"], f"{path}.alias", allow_empty=False)
            if raw_alias is not None:
                if not re.fullmatch(ALIAS_NAME, raw_alias):
                    self.error(
                        f"{path}.alias",
                        f'"{raw_alias}" is not a host name: lowercase letters, digits and \'-\', '
                        "from a letter, at most 63",
                    )
                elif raw_alias == "desktop":
                    self.error(f"{path}.alias", '"desktop" is the desktop\'s own host name')
                else:
                    alias = raw_alias

        address = None
        if "address" in spec:
            address = self.check_string(spec["address"], f"{path}.address", allow_empty=False)

        platform = None
        if "platform" in spec:
            raw_plat = self.check_string(spec["platform"], f"{path}.platform", allow_empty=False)
            if raw_plat is not None:
                if not re.fullmatch(PLATFORM_RE, raw_plat):
                    self.error(f"{path}.platform", f'"{raw_plat}" is not a platform such as "linux/amd64"')
                else:
                    platform = raw_plat

        build_args = {}
        if "buildArgs" in spec:
            if kind != "directory":
                self.error(f"{path}.buildArgs", "only for a service built from a directory")
            else:
                build_args = self.check_build_args(spec["buildArgs"], f"{path}.buildArgs")

        env = {}
        if "env" in spec:
            env = self.check_env_map(spec["env"], f"{path}.env", check_reserved=False)

        mounts = []
        if "mounts" in spec:
            if not isinstance(spec["mounts"], list):
                self.error(f"{path}.mounts", f"a list of objects, not {_type_name(spec['mounts'])}")
            else:
                for idx, item in enumerate(spec["mounts"]):
                    mpath = f"{path}.mounts[{idx}]"
                    if not isinstance(item, dict):
                        self.error(mpath, f"an object, not {_type_name(item)}")
                        continue
                    self.check_unknown_keys(item, SERVICE_MOUNT_KEYS, mpath)
                    src = None
                    tgt = None
                    if "source" not in item:
                        self.error(f"{mpath}.source", "required")
                    else:
                        src = self.check_project_path(item["source"], f"{mpath}.source")
                    if "target" not in item:
                        self.error(f"{mpath}.target", "required")
                    else:
                        tgt = self.check_abs_container_path(item["target"], f"{mpath}.target", allow_root=False)
                    if src is not None and tgt is not None:
                        mounts.append({"source": src, "target": tgt})

        ready = None
        if "ready" in spec:
            ready = self.validate_service_ready(spec["ready"], f"{path}.ready")

        keep = []
        if "keep" in spec:
            if not isinstance(spec["keep"], list):
                self.error(f"{path}.keep", f"a list of absolute file paths, not {_type_name(spec['keep'])}")
            else:
                for idx, item in enumerate(spec["keep"]):
                    checked = self.check_abs_container_path(item, f"{path}.keep[{idx}]", allow_root=False)
                    if checked is not None:
                        keep.append(checked)

        backends = {}
        if "backends" in spec:
            backends = self.validate_service_backends(spec["backends"], f"{path}.backends")

        return {
            "kind": kind,
            "directory": directory,
            "image": image,
            "description": description,
            "alias": alias,
            "address": address,
            "platform": platform,
            "buildArgs": build_args,
            "env": env,
            "mounts": mounts,
            "ready": ready,
            "keep": keep,
            "backends": backends,
        }

    def validate_service_ready(self, spec, path):
        if not isinstance(spec, dict):
            self.error(path, f"an object, not {_type_name(spec)}")
            return None

        self.check_unknown_keys(spec, SERVICE_READY_KEYS, path)
        kinds = [k for k in ("log", "port") if k in spec]
        if len(kinds) == 0:
            self.error(path, 'give one of "log" and "port"')
            return None
        if len(kinds) > 1:
            self.error(path, 'give one of "log" and "port", not both')
            return None

        seconds = 60
        if "seconds" in spec:
            raw_s = spec["seconds"]
            if not _is_int(raw_s):
                self.error(f"{path}.seconds", f"an integer from 1 to 600, not {_type_name(raw_s)}")
            elif raw_s < 1 or raw_s > 600:
                self.error(f"{path}.seconds", f"must be from 1 to 600, not {raw_s}")
            else:
                seconds = raw_s

        if "log" in spec:
            text = self.check_string(spec["log"], f"{path}.log", allow_empty=False)
            return {"log": text, "seconds": seconds} if text is not None else None

        port = spec["port"]
        if not _is_int(port):
            self.error(f"{path}.port", f"an integer from 1 to 65535, not {_type_name(port)}")
            return None
        if port < 1 or port > 65535:
            self.error(f"{path}.port", f"must be from 1 to 65535, not {port}")
            return None
        return {"port": port, "seconds": seconds}

    def validate_service_backends(self, spec, path):
        if not isinstance(spec, dict):
            self.error(path, f"an object, not {_type_name(spec)}")
            return {}

        self.check_unknown_keys(spec, BACKENDS, path)
        result = {}
        for backend in BACKENDS:
            if backend not in spec:
                continue
            bpath = f"{path}.{backend}"
            bspec = spec[backend]
            if not isinstance(bspec, dict):
                self.error(bpath, f"an object, not {_type_name(bspec)}")
                continue
            self.check_unknown_keys(bspec, SERVICE_BACKEND_KEYS, bpath)
            entry = {}
            if "command" in bspec:
                cmd = self.check_string_list(bspec["command"], f"{bpath}.command", min_items=1, non_empty_first=True)
                if cmd is not None:
                    entry["command"] = cmd
            if "env" in bspec:
                entry["env"] = self.check_env_map(bspec["env"], f"{bpath}.env", check_reserved=False)
            if "stage" in bspec:
                if not isinstance(bspec["stage"], list):
                    self.error(f"{bpath}.stage", f"a list of paths, not {_type_name(bspec['stage'])}")
                else:
                    stage = []
                    for idx, item in enumerate(bspec["stage"]):
                        checked = self.check_project_path(item, f"{bpath}.stage[{idx}]")
                        if checked is not None:
                            stage.append(checked)
                    entry["stage"] = stage
            result[backend] = entry
        return result

    def check_service_references(self, services):
        aliases = {}
        for svc_name, svc in services.items():
            kind = svc.get("kind")
            if kind in ("directory", "image"):
                alias = svc["alias"]
                if alias in aliases:
                    self.error(
                        f"services.{svc_name}.alias",
                        f'alias "{alias}" is already used by service "{aliases[alias]}"',
                    )
                else:
                    aliases[alias] = svc_name
            elif kind == "group":
                for idx, member in enumerate(svc["services"]):
                    mpath = f"services.{svc_name}.services[{idx}]"
                    if member not in services:
                        available = ", ".join(s for s, v in services.items() if v.get("kind") != "group")
                        suffix = f": the services are {available}" if available else ""
                        self.error(mpath, f'no service "{member}"{suffix}')
                    elif services[member].get("kind") == "group":
                        self.error(mpath, f'"{member}" is a service group: a group\'s members may not be groups')

    def validate_image(self, name, spec):
        path = f"images.{name}"
        if not isinstance(spec, dict):
            self.error(path, f"an object, not {_type_name(spec)}")
            return {"directory": None, "dockerfile": None, "on": None, "description": None, "buildArgs": {}, "contexts": {}}

        self.check_unknown_keys(spec, IMAGE_KEYS, path)

        directory = None
        if "directory" not in spec:
            self.error(f"{path}.directory", "required")
        else:
            directory = self.check_project_path(spec["directory"], f"{path}.directory")

        dockerfile = None
        if "dockerfile" in spec:
            dockerfile = self.check_project_path(spec["dockerfile"], f"{path}.dockerfile")
        elif directory is not None:
            dockerfile = posixpath.normpath(posixpath.join(directory, "Dockerfile"))

        on = "desktop"
        if "on" in spec:
            raw_on = self.check_string(spec["on"], f"{path}.on", allow_empty=False)
            on = raw_on

        description = None
        if "description" in spec:
            description = self.check_string(spec["description"], f"{path}.description")

        build_args = {}
        if "buildArgs" in spec:
            build_args = self.check_build_args(spec["buildArgs"], f"{path}.buildArgs", forbidden=("BASE", "IMAGE"))

        contexts = {}
        if "contexts" in spec:
            if not isinstance(spec["contexts"], dict):
                self.error(f"{path}.contexts", f"an object, not {_type_name(spec['contexts'])}")
            else:
                for ctx_name, ctx_spec in spec["contexts"].items():
                    if not re.fullmatch(DNS_NAME, ctx_name):
                        self.error(
                            f"{path}.contexts",
                            f'"{ctx_name}" is not a context\'s name: lowercase letters, digits and \'-\', '
                            "from a letter, at most 32",
                        )
                        continue
                    cpath = f"{path}.contexts.{ctx_name}"
                    if isinstance(ctx_spec, str):
                        checked = self.check_string(ctx_spec, cpath, allow_empty=False)
                        if checked is not None:
                            contexts[ctx_name] = checked
                    else:
                        setting = self.check_setting(ctx_spec, cpath)
                        if setting is not None:
                            if isinstance(setting, dict) and "default" in setting and not setting["default"]:
                                self.error(f"{cpath}.default", "must not be empty")
                            else:
                                contexts[ctx_name] = setting

        return {
            "directory": directory,
            "dockerfile": dockerfile,
            "on": on,
            "description": description,
            "buildArgs": build_args,
            "contexts": contexts,
        }

    def check_image_cycles(self, images):
        reported = set()
        for start in images:
            if start in reported:
                continue
            trail = []
            seen = {}
            cur = start
            while cur in images:
                if cur in seen:
                    cycle = trail[seen[cur] :] + [cur]
                    cycle_members = set(cycle)
                    if not cycle_members.issubset(reported):
                        self.error("images", f"{cycle[0]} is built on itself: {', '.join(cycle)}")
                        reported.update(cycle_members)
                    break
                seen[cur] = len(trail)
                trail.append(cur)
                cur = images[cur].get("on")


def load(root):
    """Loads, validates, and normalizes <root>/ui-sandbox.json.

    Returns the normalized config dict with every default filled in, or raises ConfigError.
    """
    status, resolved = resolve_trusted_path(root, CONFIG_FILE)
    if status == "build_ui":
        raise ConfigError([f"ui: {CONFIG_FILE}: resolves through build/ui/, which is never read on the host"])
    if status == "outside":
        raise ConfigError([f"ui: {CONFIG_FILE}: leaves the project"])
    if status == "loop":
        raise ConfigError([f"ui: {CONFIG_FILE}: too many symbolic links"])

    try:
        with open(resolved, encoding="utf-8") as handle:
            text = handle.read()
    except OSError as exc:
        raise ConfigError([f"ui: {CONFIG_FILE}: cannot read: {exc.strerror or exc}"]) from exc
    except UnicodeDecodeError as exc:
        raise ConfigError([f"ui: {CONFIG_FILE}: not valid UTF-8: {exc}"]) from exc

    try:
        data = json.loads(text, parse_constant=_no_constant)
    except json.JSONDecodeError as exc:
        raise ConfigError([f"ui: {CONFIG_FILE}:{exc.lineno}:{exc.colno}: {exc.msg}"]) from exc
    except ValueError as exc:
        raise ConfigError([f"ui: {CONFIG_FILE}: {exc}"]) from exc

    validator = _Validator(root)
    normalized = validator.validate(data)
    if validator.problems:
        raise ConfigError(validator.problems)
    return normalized


def _parse_dockerfile_instructions(text):
    """Yields logical Dockerfile instructions, respecting escape directives, comments, and continuations."""
    lines = text.splitlines()
    escape = "\\"
    idx = 0
    while idx < len(lines):
        stripped = lines[idx].strip()
        match = re.match(r"^#\s*([A-Za-z]+)\s*=\s*(.+?)\s*$", stripped)
        if match:
            if match.group(1).lower() == "escape" and len(match.group(2)) == 1:
                escape = match.group(2)
            idx += 1
            continue
        break

    buf = ""
    while idx < len(lines):
        raw = lines[idx]
        idx += 1
        stripped = raw.strip()
        if not buf:
            if not stripped or stripped.startswith("#"):
                continue
        else:
            if not stripped or stripped.startswith("#"):
                continue

        # Handle line continuation with the active escape character.
        rstrip = raw.rstrip(" \t")
        if rstrip.endswith(escape):
            buf += rstrip[:-1]
            continue

        buf += raw
        yield buf.strip()
        buf = ""

    if buf.strip():
        yield buf.strip()


def check_dockerfile(root, dockerfile_rel, on_image, require_exists=False):
    """Checks that a project image's Dockerfile has a last stage beginning FROM ${BASE}.

    Returns (errors, warnings).
    """
    real_root = os.path.realpath(root)
    full_path = os.path.join(real_root, dockerfile_rel)
    resolved = os.path.realpath(full_path)
    if not _inside(resolved, real_root):
        return [f'ui: {dockerfile_rel}: leaves the project'], []

    if not os.path.exists(full_path):
        if require_exists:
            return [f"ui: {dockerfile_rel}: Dockerfile does not exist"], []
        return [], []

    if not os.path.isfile(full_path):
        return [f"ui: {dockerfile_rel}: not a regular file"], []

    try:
        with open(full_path, encoding="utf-8") as handle:
            text = handle.read()
    except OSError as exc:
        return [f"ui: {dockerfile_rel}: cannot read: {exc.strerror or exc}"], []

    errors = []
    warnings = []
    has_global_base_arg = False
    seen_from = False
    base_arg_default = None
    last_from_ref = None

    for instr in _parse_dockerfile_instructions(text):
        parts = instr.split()
        if not parts:
            continue
        keyword = parts[0].upper()

        if keyword == "ARG" and not seen_from:
            for arg_spec in parts[1:]:
                arg_name, sep, default_val = arg_spec.partition("=")
                if arg_name == "BASE":
                    has_global_base_arg = True
                    if sep:
                        base_arg_default = default_val.strip().strip('"').strip("'")
        elif keyword == "FROM":
            seen_from = True
            rest = parts[1:]
            while rest and rest[0].startswith("--"):
                rest = rest[1:]
            last_from_ref = rest[0] if rest else ""

    if last_from_ref is None:
        errors.append(f"ui: {dockerfile_rel}: contains no FROM instruction: ui could not put it on {on_image}")
        return errors, warnings

    if last_from_ref not in ("${BASE}", "$BASE"):
        errors.append(
            f"ui: {dockerfile_rel}: its last stage begins FROM {last_from_ref}, not FROM ${{BASE}}: "
            f"ui could not put it on {on_image}"
        )
    elif not has_global_base_arg:
        errors.append(
            f"ui: {dockerfile_rel}: missing ARG BASE before FROM {last_from_ref}: "
            f"ui could not put it on {on_image}"
        )

    ver = tool_version()
    if ver != "checkout" and base_arg_default:
        # Warn when a pinned default image tag names a different release version than this tool.
        ref_no_digest = base_arg_default.split("@", 1)[0]
        if ":" in ref_no_digest:
            tag = ref_no_digest.rsplit(":", 1)[1]
            if re.fullmatch(r"[0-9]+\.[0-9]+\.[0-9]+(-[0-9A-Za-z.]+)?", tag) and tag != ver:
                warnings.append(
                    f"ui: {dockerfile_rel}: ARG BASE defaults to version {tag}, while ui-sandbox {ver} is pinned"
                )

    return errors, warnings


def _command_summary(path):
    """Returns the first non-empty comment line below the shebang of a script, or ''."""
    try:
        with open(path, "rb") as handle:
            head = handle.read(4096)
    except OSError:
        return ""
    lines = head.splitlines()
    if not lines or not lines[0].startswith(b"#!"):
        return ""
    for raw in lines[1:]:
        if not raw.startswith(b"#"):
            break
        if b"\x00" in raw:
            return ""
        text = raw.decode("utf-8", "replace").lstrip("#").strip()
        if text:
            return text
    return ""


def discover_commands(root, commands_rel):
    """Inspects <root>/<commands_rel> and returns (runnable, shadowed).

    runnable is a sorted list of {"name": str, "summary": str} for executable regular files
    matching DNS_NAME whose resolution stays inside root and never touches build/ui/.
    shadowed is a sorted list of file names matching BUILTIN_COMMANDS.
    """
    if not commands_rel:
        return [], []
    dir_status, real_dir = resolve_trusted_path(root, commands_rel)
    if dir_status != "ok" or not os.path.isdir(real_dir):
        return [], []

    builtin_set = set(BUILTIN_COMMANDS)
    runnable = []
    shadowed = []
    try:
        entries = sorted(os.listdir(real_dir))
    except OSError:
        return [], []

    for entry in entries:
        entry_rel = f"{commands_rel}/{entry}"
        status, real_entry = resolve_trusted_path(root, entry_rel)
        if status != "ok":
            continue
        if not os.path.isfile(real_entry):
            continue
        if entry in builtin_set:
            shadowed.append(entry)
            continue
        if not re.fullmatch(DNS_NAME, entry):
            continue
        if not os.access(real_entry, os.X_OK):
            continue
        runnable.append({"name": entry, "summary": _command_summary(real_entry)})

    return runnable, shadowed


def check_commands(root, commands_rel):
    """Checks commands directory trust boundaries and shadowed built-in ui verbs."""
    if not commands_rel:
        return []
    dir_status, real_dir = resolve_trusted_path(root, commands_rel)
    if dir_status == "outside":
        return [f"ui: {commands_rel}: leaves the project"]
    if dir_status == "build_ui":
        return [f"ui: {commands_rel}: resolves through build/ui/, which is never run on the host"]
    if dir_status == "loop":
        return [f"ui: {commands_rel}: too many symbolic links"]
    if not os.path.isdir(real_dir):
        return []

    _, shadowed = discover_commands(root, commands_rel)
    return [
        f"ui: {commands_rel}/{entry} has the name of a command of ui's own, and never runs: rename it"
        for entry in shadowed
    ]


def resolve_command_executable(root, commands_rel, verb):
    """Resolves <root>/<commands_rel>/<verb> for host execution.

    Returns (status, value) where status is:
      'ok'        -> value is the resolved executable path
      'not_found' -> value is None
      'error'     -> value is a user-facing error message (without 'ui: ' prefix)
    """
    dir_status, real_dir = resolve_trusted_path(root, commands_rel)
    if dir_status == "outside":
        return "error", f"commands: '{commands_rel}' leaves the project"
    if dir_status == "build_ui":
        return "error", f"commands: '{commands_rel}' resolves through build/ui/, which is never run on the host"
    if dir_status == "loop":
        return "error", f"commands: '{commands_rel}' has too many symbolic links"
    if not os.path.isdir(real_dir):
        return "not_found", None

    entry_path = os.path.join(real_dir, verb)
    if not os.path.lexists(entry_path):
        return "not_found", None

    status, resolved = resolve_trusted_path(root, f"{commands_rel}/{verb}")
    if status == "outside":
        return "error", f"project command '{verb}' ({commands_rel}/{verb}) leaves the project"
    if status == "build_ui":
        return (
            "error",
            f"project command '{verb}' ({commands_rel}/{verb}) resolves through build/ui/, which is never run on the host",
        )
    if status == "loop":
        return "error", f"project command '{verb}' ({commands_rel}/{verb}) has too many symbolic links"
    if not os.path.isfile(resolved):
        return "error", f"project command '{verb}' ({commands_rel}/{verb}) is not a regular file"
    if not os.access(resolved, os.X_OK):
        return "error", f"project command '{verb}' ({commands_rel}/{verb}) is not executable"
    return "ok", resolved


def check_all(root):
    """Validates ui-sandbox.json plus existing project Dockerfiles and project commands.

    Returns (config, warnings) or raises ConfigError with all problems.
    """
    cfg = load(root)
    errors = []
    warnings = []

    for img_name, img in cfg["images"].items():
        img_errors, img_warnings = check_dockerfile(root, img["dockerfile"], img["on"], require_exists=False)
        errors.extend(img_errors)
        warnings.extend(img_warnings)

    errors.extend(check_commands(root, cfg["commands"]))

    if errors:
        raise ConfigError(errors)
    return cfg, warnings


def sentence(text):
    text = text.strip()
    return text if not text or text[-1] in ".!?" else text + "."


def describe_java(app, *, markdown=False):
    """Describe the configured runtime without leaking the host's environment into instructions."""
    java = app["java"]
    agent = "with the Swing agent" if app["agent"] else "without the Swing agent"
    if java is None:
        if app["agent"]:
            return agent if markdown else "With the Swing agent"
        return "none" if markdown else ""

    if isinstance(java, str):
        runtime = java if markdown else f"Java {java}"
    elif "home" in java:
        runtime = f"`{java['home']}`" if markdown else f"Java at {java['home']}"
    else:
        host = java["host"]
        if isinstance(host, str):
            runtime = f"host `{host}`" if markdown else f"host Java at {host}"
        else:
            choices = [host["fromEnv"]]
            if "default" in host:
                choices.append(host["default"])
            if markdown:
                choices = [f"`{value}`" for value in choices]
            label = "host" if markdown else "host Java"
            runtime = f"{label} ({' or '.join(choices)})"

    return f"{runtime}, {agent}"


def resolve_setting(setting, environ=None):
    """Resolves a string or {"fromEnv": ..., "default"?: ...} setting against environ.

    Returns (present, value).
    """
    if environ is None:
        environ = os.environ
    if isinstance(setting, str):
        return True, setting
    var = setting["fromEnv"]
    env_val = environ.get(var)
    if env_val is not None and env_val != "":
        return True, env_val
    if "default" in setting:
        return True, setting["default"]
    return False, None


def _expand_tilde(value):
    if value.startswith("~/"):
        return os.path.expanduser(value)
    return value


def emit_fields(cfg, root, environ=None):
    """Yields (key, value) pairs for bin/ui's bash 3.2 NUL-delimited fields reader."""
    if environ is None:
        environ = os.environ

    real_root = os.path.realpath(root)

    yield "name", cfg["name"]
    yield "image", cfg["image"]
    if cfg["commands"] is not None:
        yield "commands", cfg["commands"]
        runnable, shadowed = discover_commands(root, cfg["commands"])
        for entry in runnable:
            yield "commands.runnable", entry["name"]
            if entry["summary"]:
                yield f"commands.runnable.{entry['name']}.summary", entry["summary"]
        for entry in shadowed:
            yield "commands.shadowed", entry
    for note in cfg["notes"]:
        yield "notes", note

    for app_name, app in cfg["apps"].items():
        prefix = f"apps.{app_name}"
        yield "apps", app_name
        for arg in app["command"]:
            yield f"{prefix}.command", arg
        yield f"{prefix}.agent", "true" if app["agent"] else "false"
        yield f"{prefix}.displayName", app["displayName"]
        yield f"{prefix}.waitSeconds", str(app["waitSeconds"])
        if app["description"] is not None:
            yield f"{prefix}.description", app["description"]
        if app["build"] is not None:
            yield f"{prefix}.build", app["build"]
        if app["plugins"] is not None:
            yield f"{prefix}.plugins", app["plugins"]
        if app["freshDir"] is not None:
            yield f"{prefix}.freshDir", app["freshDir"]
        if app["idleTool"] is not None:
            yield f"{prefix}.idleTool", app["idleTool"]
        if app["image"] is not None:
            yield f"{prefix}.image", app["image"]

        java = app["java"]
        if isinstance(java, str):
            yield f"{prefix}.java.version", java
        elif isinstance(java, dict):
            if "home" in java:
                yield f"{prefix}.java.home", java["home"]
            elif "host" in java:
                host_spec = java["host"]
                if isinstance(host_spec, dict) and "fromEnv" in host_spec:
                    yield f"{prefix}.java.host.fromEnv", host_spec["fromEnv"]
                present, resolved = resolve_setting(host_spec, environ)
                if present:
                    yield f"{prefix}.java.host.raw", resolved
                    yield f"{prefix}.java.host", _expand_tilde(resolved)

        for var, spec in app["env"].items():
            present, resolved = resolve_setting(spec, environ)
            if present:
                yield f"{prefix}.env", f"{var}={resolved}"

        mcp = app["mcp"]
        if mcp is not None:
            yield f"{prefix}.mcp", "true"
            if mcp["portVariable"] is not None:
                yield f"{prefix}.mcp.portVariable", mcp["portVariable"]
            if mcp["settings"] is not None:
                yield f"{prefix}.mcp.settings.template", mcp["settings"]["template"]
                yield f"{prefix}.mcp.settings.file", mcp["settings"]["file"]

    for svc_name, svc in cfg["services"].items():
        prefix = f"services.{svc_name}"
        yield "services", svc_name
        yield f"{prefix}.kind", svc["kind"]
        if svc["description"] is not None:
            yield f"{prefix}.description", svc["description"]

        if svc["kind"] == "group":
            for member in svc["services"]:
                yield f"{prefix}.services", member
            continue

        yield f"{prefix}.alias", svc["alias"]
        if svc["directory"] is not None:
            yield f"{prefix}.directory", svc["directory"]
        if svc["image"] is not None:
            yield f"{prefix}.image", svc["image"]
        if svc["address"] is not None:
            yield f"{prefix}.address", svc["address"]
        if svc["platform"] is not None:
            yield f"{prefix}.platform", svc["platform"]

        for var, spec in svc["buildArgs"].items():
            present, resolved = resolve_setting(spec, environ)
            if present:
                yield f"{prefix}.buildArgs", f"{var}={resolved}"

        for var, spec in svc["env"].items():
            present, resolved = resolve_setting(spec, environ)
            if present:
                yield f"{prefix}.env", f"{var}={resolved}"

        for mount in svc["mounts"]:
            yield f"{prefix}.mounts.source", mount["source"]
            yield f"{prefix}.mounts.target", mount["target"]

        ready = svc["ready"]
        if ready is not None:
            if "log" in ready:
                yield f"{prefix}.ready.kind", "log"
                yield f"{prefix}.ready.log", ready["log"]
            else:
                yield f"{prefix}.ready.kind", "port"
                yield f"{prefix}.ready.port", str(ready["port"])
            yield f"{prefix}.ready.seconds", str(ready["seconds"])

        for keep_path in svc["keep"]:
            yield f"{prefix}.keep", keep_path

    for img_name, img in cfg["images"].items():
        prefix = f"images.{img_name}"
        yield "images", img_name
        yield f"{prefix}.directory", img["directory"]
        yield f"{prefix}.dockerfile", img["dockerfile"]
        yield f"{prefix}.on", img["on"]
        if img["description"] is not None:
            yield f"{prefix}.description", img["description"]

        for var, spec in img["buildArgs"].items():
            present, resolved = resolve_setting(spec, environ)
            if present:
                yield f"{prefix}.buildArgs", f"{var}={resolved}"

        for ctx_name, ctx_spec in img["contexts"].items():
            yield f"{prefix}.contexts", ctx_name
            if isinstance(ctx_spec, dict) and "fromEnv" in ctx_spec:
                yield f"{prefix}.contexts.{ctx_name}.fromEnv", ctx_spec["fromEnv"]
            present, resolved = resolve_setting(ctx_spec, environ)
            if present:
                yield f"{prefix}.contexts.{ctx_name}.raw", resolved
                expanded = _expand_tilde(resolved)
                if not os.path.isabs(expanded):
                    expanded = os.path.normpath(os.path.join(real_root, expanded))
                yield f"{prefix}.contexts.{ctx_name}.path", expanded


def render_mcp_settings(root, template_rel, port, dest_path):
    """Renders a recipe's MCP settings template replacing {{port}} into dest_path atomically.

    Refuses templates leaving root, symlinks at or above dest_path inside root, and any
    placeholder other than {{port}}.
    """
    real_root = os.path.realpath(root)

    if not re.fullmatch(r"[1-9][0-9]{0,4}", str(port)) or not (1 <= int(port) <= 65535):
        raise ConfigError([f"ui: invalid MCP port: {port}"])

    template_path = os.path.join(real_root, template_rel)
    resolved_template = os.path.realpath(template_path)
    if not _inside(resolved_template, real_root):
        raise ConfigError([f'ui: {template_rel}: leaves the project'])
    if not os.path.isfile(template_path):
        raise ConfigError([f"ui: {template_rel}: MCP settings template does not exist"])

    resolved_dest = os.path.realpath(dest_path)
    if not _inside(resolved_dest, real_root):
        raise ConfigError([f"ui: {dest_path}: destination leaves the project"])

    # Walk from root down to dest_path verifying no intermediate or final path is a symlink.
    rel_dest = os.path.relpath(os.path.abspath(dest_path), real_root)
    cur = real_root
    for part in rel_dest.split(os.sep):
        cur = os.path.join(cur, part)
        if os.path.islink(cur):
            raise ConfigError([f"ui: {cur}: must not be a symbolic link"])

    try:
        with open(template_path, encoding="utf-8") as handle:
            text = handle.read()
    except OSError as exc:
        raise ConfigError([f"ui: {template_rel}: cannot read: {exc.strerror or exc}"]) from exc

    errors = []
    for match in re.finditer(r"\{\{([^}]*)\}\}", text):
        token = match.group(1)
        if token != "port":
            errors.append(
                f"ui: {template_rel}: unknown placeholder '{{{{{token}}}}}': only '{{{{port}}}}' is supported"
            )
    if errors:
        raise ConfigError(errors)

    rendered = text.replace("{{port}}", str(port))

    parent = os.path.dirname(os.path.abspath(dest_path))
    os.makedirs(parent, exist_ok=True)
    fd, tmp_path = tempfile.mkstemp(dir=parent, prefix=".mcp-settings-")
    try:
        with os.fdopen(fd, "w", encoding="utf-8") as handle:
            handle.write(rendered)
        os.chmod(tmp_path, 0o644)
        os.replace(tmp_path, dest_path)
    except BaseException:
        try:
            os.remove(tmp_path)
        except OSError:
            pass
        raise


def main(argv=None):
    args = sys.argv[1:] if argv is None else list(argv)
    if len(args) < 2:
        print("usage: config.py <check|check-dockerfile|show|fields|render-mcp> <root> [...]", file=sys.stderr)
        return 2

    action = args[0]
    root = args[1]

    if action == "check":
        if len(args) != 2:
            print("usage: config.py check <root>", file=sys.stderr)
            return 2
        try:
            _, warnings = check_all(root)
        except ConfigError as exc:
            for problem in exc.problems:
                print(problem, file=sys.stderr)
            return 1
        for warning in warnings:
            print(warning, file=sys.stderr)
        return 0

    if action == "check-dockerfile":
        if len(args) != 4:
            print("usage: config.py check-dockerfile <root> <dockerfile-rel> <on>", file=sys.stderr)
            return 2
        errors, warnings = check_dockerfile(root, args[2], args[3], require_exists=True)
        for warning in warnings:
            print(warning, file=sys.stderr)
        if errors:
            for problem in errors:
                print(problem, file=sys.stderr)
            return 1
        return 0

    if action == "show":
        if len(args) != 2:
            print("usage: config.py show <root>", file=sys.stderr)
            return 2
        try:
            cfg = load(root)
        except ConfigError as exc:
            for problem in exc.problems:
                print(problem, file=sys.stderr)
            return 1
        print(json.dumps(cfg, indent=2, ensure_ascii=False))
        return 0

    if action == "fields":
        if len(args) != 2:
            print("usage: config.py fields <root>", file=sys.stderr)
            return 2
        try:
            cfg = load(root)
        except ConfigError as exc:
            for problem in exc.problems:
                print(problem, file=sys.stderr)
            return 1
        out = sys.stdout.buffer
        for key, value in emit_fields(cfg, root):
            out.write(key.encode("utf-8"))
            out.write(b"\x00")
            out.write(value.encode("utf-8"))
            out.write(b"\x00")
        out.flush()
        return 0

    if action == "render-mcp":
        if len(args) != 5:
            print("usage: config.py render-mcp <root> <template-rel> <port> <dest>", file=sys.stderr)
            return 2
        try:
            render_mcp_settings(root, args[2], args[3], args[4])
        except ConfigError as exc:
            for problem in exc.problems:
                print(problem, file=sys.stderr)
            return 1
        return 0

    if action == "resolve-command":
        if len(args) != 4:
            print("usage: config.py resolve-command <root> <commands-rel> <verb>", file=sys.stderr)
            return 2
        status, value = resolve_command_executable(root, args[2], args[3])
        if status == "ok":
            print(value)
            return 0
        if status == "not_found":
            return 3
        print(f"ui: {value}", file=sys.stderr)
        return 1

    print(f"config.py: unknown action '{action}'", file=sys.stderr)
    return 2


if __name__ == "__main__":
    sys.exit(main())
