# Project images

`ui-sandbox` provides the desktop infrastructure and computer-use tools. Most projects build one or
more images of their own on top of a base image to install the system packages, tools, extra JDKs,
or desktop applications they need.

## Base images

| Name in `ui-sandbox.json` | Repository | Contents |
| --- | --- | --- |
| `desktop` | `ui-sandbox-desktop` | Ubuntu 24.04, Xvfb, Openbox, D-Bus, x11vnc, noVNC, ffmpeg, fonts (DejaVu, Liberation, Noto, Noto CJK), the HTTP display control server, the MCP relay, and runtime libraries needed by any JVM (`libx11-6`, `libxext6`, `libxrender1`, `libxtst6`, `libxi6`, `libfreetype6`, `libfontconfig1`, `libgtk-3-0t64`, `libgl1`, `libasound2t64`, `libcups2t64`). No Java runtime. |
| `java-17`, `java-21`, `java-25` | `ui-sandbox-java-<version>` | `desktop` plus a digest-pinned Eclipse Temurin JDK at `/opt/java/<version>`, with `JAVA_HOME` and `PATH` set. |

No image contains Gradle or the Swing agent. `ui up` mounts the driver scripts (`/opt/ui-sandbox/swing/`)
and the agent JARs (`/opt/swing-agent/`) read-only from the tool's own directory.

## Declaring a project image

Declare project images under `images` in `ui-sandbox.json`:

```json
{
  "name": "example",
  "image": "extras",
  "images": {
    "extras": {
      "description": "Java 17 with Java 25 beside it and xclock.",
      "directory": "sandbox/image",
      "on": "java-17",
      "buildArgs": {
        "EXTRA_PACKAGE": "x11-apps"
      },
      "contexts": {
        "assets": {
          "fromEnv": "EXAMPLE_ASSETS",
          "default": "~/.local/share/example-ui/assets"
        }
      }
    }
  }
}
```

- `directory` is the Docker build context, relative to the project root.
- `dockerfile` defaults to `<directory>/Dockerfile`.
- `on` names a base image (`desktop`, `java-17`, `java-21`, `java-25`) or another project image.
  Cycles are refused.
- `buildArgs` passes additional `--build-arg` settings. `BASE` and `IMAGE` are reserved for `ui`.
- `contexts` passes additional BuildKit named contexts (`--build-context <name>=<path>`). A context
  path may be relative to the project root, absolute, or begin with `~/` (for external installers
  kept outside the repository).

## The Dockerfile contract

A project image's Dockerfile must declare `ARG BASE` in global scope and begin its final stage with
`FROM ${BASE}` (or `FROM $BASE`). `ui` always passes `--build-arg BASE=<ref>` and
`--build-arg IMAGE=<repo:tag>`, and both `ui config check` and `ui build` refuse a Dockerfile whose
last stage does not begin with `FROM ${BASE}`.

```dockerfile
# Before base images are published, omit any default: ui always passes BASE.
ARG BASE
FROM ${BASE}
```

When published base images are available, you may add a default on `ARG BASE=...` for plain
`docker build`; `ui` still passes `BASE` for its own pinned version, and `ui config check` warns if
the default names a different version than the pinned release.

### What a project image must keep

- **`ENTRYPOINT` and `CMD`:** keep `ENTRYPOINT ["tini", "--", "/usr/local/lib/desktop/session"]`
  with no `CMD`. The session script refuses a command. Background hooks that must start with the
  session belong as executables in `/etc/desktop/start.d/`.
- **`HEALTHCHECK`:** keep the desktop health check (`desktop-ready`). Healthy means the virtual
  display and control server are ready.
- **User `desktop`:** uid 1000, gid 1000, home `/home/desktop`. Switch to `USER root` while
  installing packages or files, and switch back to `USER desktop` at the end of the final stage.
- **Session environment:** keep `DISPLAY`, `XDG_RUNTIME_DIR`, `DBUS_SESSION_BUS_ADDRESS`, `LANG`,
  and `NO_AT_BRIDGE`. Append to `JAVA_TOOL_OPTIONS` rather than replacing it (the desktop sets
  `-Dawt.useSystemAAFontSettings=on` for anti-aliased text in every JVM).
- **Base paths:** leave `/usr/local/lib/desktop/`, `/etc/desktop/`, `/sandbox/out`,
  `/run/user/1000`, `/tmp/.X11-unix`, and the desktop commands in `/usr/local/bin/` (`app-start`,
  `app-stop`, `app-status`, `desktop-control`, `desktop-ready`, `screen-capture`, `video-start`,
  `video-stop`, `window`) intact.
- **Mount points reserved for `ui`:** leave `/opt/ui-sandbox/`, `/opt/swing-agent/`, and the
  project root's own path free.
- **Container ports:** leave ports `5900` (VNC), `6080` (noVNC), `7900` (control server), `7840`
  (MCP relay / application MCP server), and `7800`–`7815` (Swing agents) free. Sharing also uses
  `5901` and `6081`.
- **Desktop packages:** do not remove packages installed by the desktop image (`python3`, `jq`,
  `curl`, `xdotool`, `openbox`, `xvfb`, `x11vnc`, `websockify`, `ffmpeg`, etc.).
- **Labels:** do not set `ui-sandbox.*` labels in the Dockerfile; `ui` applies them at build time.

### What a project image may do

- Install packages with `apt-get` using the desktop's pinned Ubuntu archive snapshot (or an added
  repository) and refresh `/etc/desktop/packages.lock`.
- Install third-party desktop applications or tools from extra build contexts (`RUN --mount=type=bind,from=...`).
- Place default configuration or profiles in `/home/desktop` (owned by `desktop:desktop`).
- Copy additional JDKs into `/opt/java/<version>` so recipes can run multiple Java versions side by
  side.
- Record its own image name in `/etc/desktop/image` from `ARG IMAGE`.
- Use arbitrary earlier build stages (`FROM ... AS ...`) before the final `FROM ${BASE}` stage.

### Base compatibility promise

Within a major version (within a minor version before `1.0`), `ui-sandbox` preserves the paths,
user and numeric IDs, reserved ports, environment variables, entrypoint, health check, `ARG BASE`
and `ARG IMAGE`, Ubuntu 24.04 base, and `/opt/java/<version>` layout of base Java images. A newer
Ubuntu archive snapshot may update package versions without changing package names; a new Ubuntu
release is a breaking change.

## Examples

### Adding packages and a second JDK

```dockerfile
ARG BASE
FROM eclipse-temurin:25.0.3_9-jdk-noble@sha256:e94f1dc880339ab3884b69176b79c8dc4124b722e059c7ff7f0bf53b603a46f8 AS java-25

FROM ${BASE}

USER root

COPY --from=java-25 /opt/java/openjdk /opt/java/25

RUN <<'EOF'
#!/bin/bash
set -euo pipefail
export DEBIAN_FRONTEND=noninteractive
apt-get update -o APT::Update::Error-Mode=any
apt-get install --yes --no-install-recommends x11-apps
rm -rf /var/lib/apt/lists/*
dpkg-query --show --showformat='${binary:Package}=${Version}\n' | LC_ALL=C sort \
  > /etc/desktop/packages.lock
EOF

ARG IMAGE=unknown
COPY --chmod=0644 <<EOF /etc/desktop/image
${IMAGE}
EOF

USER desktop
```

### Mounting an external context

```dockerfile
ARG BASE
FROM ${BASE}

USER root

RUN --mount=type=bind,from=assets,target=/tmp/assets <<'EOF'
#!/bin/bash
set -euo pipefail
install --directory /opt/example
cp -r /tmp/assets/. /opt/example/
EOF

ARG IMAGE=unknown
COPY --chmod=0644 <<EOF /etc/desktop/image
${IMAGE}
EOF

USER desktop
```

## Content tags, builds, and pruning

- Project images are tagged `ui-sandbox-<project>-image-<name>:<16-hex-tag>`, hashing the
  Dockerfile, target platform, `BASE` reference, resolved `buildArgs`, build context files
  (`.dockerignore` honoured), and every file in every extra `contexts` directory.
- `ui build [--image <name>] [--service <name>]...` builds missing images without starting a
  sandbox.
- `ui build --names [--image <name>] [--service <name>]...` prints the resolved image tags without
  building and without needing Docker.
- `ui status` checks only the underlying base image (never rehashing large external contexts) so
  status checks remain fast.
- `ui images` and `ui images prune` manage base, project, and service images together. Images are
  kept while referenced by a container, depended on by another kept image, described by the current
  project, or when an external context is missing on the local machine (`context missing here`).
- `ui images prune` treats a reference as disposable only when it has both the generated
  `ui-sandbox-*` repository name for its image kind and labels and the 16-hex content-tag form.
  Because `ui` keeps no separate build registry, a custom 16-hex tag assigned manually inside a
  generated `ui-sandbox-*` repository cannot be told apart from a generated tag; use a non-hex tag
  (such as `:stable`) or a repository name of your own for custom aliases, which `prune` always
  keeps.
- `ui config check` validates `ui-sandbox.json` and verifies every existing project Dockerfile's
  final `FROM ${BASE}`.

## Desktop runtime

The desktop image pins Ubuntu's packages to a single archive snapshot (`APT_SNAPSHOT`), verifies
every downloaded `.deb` by SHA-256, and retries transient fetches (`patiently`) so every build
installs identical versions. It uses Ubuntu's archive snapshot alone and carries no PPA: a PPA can
only be pinned by package version and breaks once the PPA drops that version. If the snapshot host
is down, `UI_SANDBOX_APT_SNAPSHOT= tools/ui up` builds from the live archive instead (the setting
is hashed into the image tag, so pass it to `status` and `images` as well).

The desktop sets `NO_AT_BRIDGE=1` (silencing GTK accessibility bus warnings), installs
`fonts-noto-cjk` alongside DejaVu, Liberation, and Noto core fonts (so CJK text never renders as
boxes), and sets `JAVA_TOOL_OPTIONS=-Dawt.useSystemAAFontSettings=on` (greyscale anti-aliasing,
since the container has no desktop settings daemon).

The container runs as user `desktop`, uid 1000. Its entrypoint (`tini -- /usr/local/lib/desktop/session`)
starts Xvfb, Openbox, D-Bus, VNC, and the control server, and exits the container if any required
service dies. Settings it reads:

| Variable | Default | Meaning |
| --- | --- | --- |
| `SCREEN_WIDTH`, `SCREEN_HEIGHT`, `SCREEN_DEPTH` | 1920, 1080, 24 | The display. `tools/ui up --size 1280x800` sets the first two. |
| `DESKTOP_CONTROL`, `DESKTOP_CONTROL_TOKEN` | `off`, none | The control server and its bearer token. `tools/ui` enables it with a random token. |
| `DESKTOP_VNC`, `VNC_PASSWORD` | `off`, none | `view` or `control`. `tools/ui` uses `view` with a random password. |
| `DESKTOP_OUT_DIR` | `/sandbox/out` | Where logs and video go. `tools/ui` sets it to `build/ui/<sandbox>/`. |
| `VIDEO_FPS`, `VIDEO_MAX_SECONDS` | 15, 900 | Video capture. |

Commands in the container, each with `--help` (`tools/ui exec <command...>` runs any of them):

| Command | Does |
| --- | --- |
| `desktop-ready` | Says whether the display, window manager, and control server are up. |
| `app-start`, `app-stop`, `app-status` | Start a command as a named application, stop it, check its status. |
| `sandbox-app` | Same as above, plus remembers how to restart the app and attaches the Swing agent. |
| `desktop-control` | Calls the control server with the container's token. |
| `agent-find`, `agent-call` | Find Swing agents in the container and invoke their MCP tools. |
| `video-start`, `video-stop` | Capture the display to an MP4. |
| `screen-capture`, `window` | Write a PNG of the display to stdout; list, raise, and place windows. |
