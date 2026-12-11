# The desktop base image: a Linux desktop in a container, for a layer on top to put a GUI
# application on. It has a display, a window manager, a session bus, VNC and noVNC, video
# capture and a control server. It holds no application and no Java runtime.
#
# The digest below is Ubuntu's list of platforms, so the one pin serves linux/amd64 and
# linux/arm64, and the snapshot serves both architectures under the one address.
FROM ubuntu:24.04@sha256:fe81560990fae86dc4743202b2cb4d3df98d0bcf949173cecef15ce1127ef852

# One snapshot of Ubuntu's archive fixes the version of every package: apt reads the archive
# as it was at this moment (UTC), today and a year from now. To move to newer packages, change
# this id, and usually the digest above with it, and rebuild.
#
# An empty id builds from the live archive instead: an unpinned image, for a day when the
# snapshot host is down. The build says so in the image's label and lock. A pinned build never
# falls back to it.
ARG APT_SNAPSHOT=20261110T000000Z

# The package layer. It comes first and depends on nothing but the package list and the pin
# above, because it is the slow one. Never put a COPY above it, and think twice before
# changing a character of it.
#
# All packages come from Ubuntu's archive snapshot alone, never from a PPA: Launchpad keeps
# a PPA's snapshots only briefly, so a PPA pin breaks as soon as the PPA drops a version.
# Tools that need a PPA (such as a newer tshark) belong in an optional image layer on top.
#
# The cache mount keeps downloaded packages on the build machine, outside the image, under a
# name of its own so that no other build on the machine shares it. The build checks every
# package in it by its hash before it installs one, so the mount changes nothing but the time.
RUN --mount=type=bind,source=packages.txt,target=/tmp/packages.txt \
    --mount=type=cache,id=ui-sandbox-desktop-apt,target=/var/cache/apt/archives,sharing=locked <<'EOF'
#!/bin/bash
set -euo pipefail

export DEBIAN_FRONTEND=noninteractive

# Tries a command up to five times, with a longer pause each time. The snapshot host answers
# some requests with an error on a bad day: on 2026-11-11 a build lost fifteen minutes of
# downloads to an HTTP 502 on package 379 of 397.
patiently() {
  local attempt

  for attempt in 1 2 3 4 5; do
    if "$@"; then
      return 0
    fi

    echo "attempt $attempt of 5 failed: $*" >&2

    ((attempt == 5)) || sleep $((attempt * 15))
  done

  return 1
}

# Fetches apt's lists afresh and proves it: every list has to come over the wire in this
# call. A list that apt only found unchanged would be one an earlier fetch left behind.
fetch_lists() {
  rm -rf /var/lib/apt/lists/*

  # Error-Mode=any: by default `apt-get update` exits 0 when a source can't be reached, and
  # the install would go on with whatever lists it had.
  apt-get update -o APT::Update::Error-Mode=any "$@" | tee /tmp/lists.log || return 1

  if grep -q '^Hit:' /tmp/lists.log || ! grep -q '^Get:' /tmp/lists.log; then
    echo "apt-get update did not fetch every list" >&2
    return 1
  fi
}

# Downloads packages and their dependencies, and checks every file by its SHA-256 against
# the lists before anything is installed. apt alone takes a file that is already in the mount
# on its size. A file that fails is deleted and fetched again, once.
fetch_packages() {
  local options=(--yes --no-install-recommends)
  local hashes=/tmp/packages.sha256
  local versions failed

  while [[ $1 == -o ]]; do
    options+=("$1" "$2")
    shift 2
  done

  patiently apt-get install "${options[@]}" --download-only "$@"

  # Every package that will be installed, as name=version. apt is asked with an empty
  # archive directory, so that it names every file and not only the ones it lacks; the
  # names it prints are package_version_architecture.deb, with %3a for a version's colon.
  mkdir -p /tmp/no-archives/partial
  versions="$(
    apt-get install "${options[@]}" --print-uris -o Dir::Cache::archives=/tmp/no-archives "$@" \
      | sed -n -e "s/^'[^']*' \([^ _]*\)_\([^ _]*\)_[^ _]*\.deb .*/\1=\2/p" | sed -e 's/%3a/:/g'
  )"

  [[ -n $versions ]] || { echo "apt named no package to check for: $*" >&2; return 1; }

  # The hash of each, from the lists, beside the name its file has in the mount.
  # shellcheck disable=SC2086
  apt-cache show $versions | awk '
    /^Package:/ { package = $2 }
    /^Version:/ { version = $2 }
    /^Architecture:/ { architecture = $2 }
    /^SHA256:/ { hash = $2 }
    /^$/ { entry() }
    END { entry() }

    function entry() {
      if (package != "") {
        gsub(/:/, "%3a", version)
        print hash "  " package "_" version "_" architecture ".deb"
      }

      package = ""
    }' > "$hashes"

  [[ $(wc -l < "$hashes") -eq $(wc -w <<< "$versions") ]] \
    || { echo "the lists gave a hash for $(wc -l < "$hashes") of $(wc -w <<< "$versions") packages" >&2; return 1; }

  cd /var/cache/apt/archives

  failed="$(sha256sum --check "$hashes" 2> /dev/null | sed -n 's/: FAILED.*//p' || true)"

  if [[ -n $failed ]]; then
    echo "deleting what does not match the lists, to fetch it again:" $failed >&2

    # shellcheck disable=SC2086
    rm -f $failed
    patiently apt-get install "${options[@]}" --download-only "$@"
  fi

  sha256sum --check --quiet "$hashes"
  echo "checked $(wc -l < "$hashes") packages by SHA-256"

  cd /
}

# The base image has apt delete every downloaded package after each step, which would empty
# the mount between the steps here. That is put aside and put back at the end.
mv /etc/apt/apt.conf.d/docker-clean /tmp/docker-clean

if [[ -n $APT_SNAPSHOT ]]; then
  # The snapshot becomes apt's only source, in this build and in any layer on top. Left as
  # the archive with a snapshot selected, apt fetches the live archive's lists as well, and
  # the build would need both hosts up.
  printf '%s\n' \
    "Types: deb" \
    "URIs: https://snapshot.ubuntu.com/ubuntu/$APT_SNAPSHOT/" \
    "Suites: noble noble-updates noble-backports noble-security" \
    "Components: main universe restricted multiverse" \
    "Signed-By: /usr/share/keyrings/ubuntu-archive-keyring.gpg" \
    "Snapshot: no" \
    > /etc/apt/sources.list.d/ubuntu.sources

  # The snapshot host speaks HTTPS only, and the base image trusts no certificate authority
  # yet. This one fetch goes without the TLS check and brings ca-certificates. apt still
  # checks the archive's signature, so what it installs here is Ubuntu's.
  unchecked=(-o Acquire::https::Verify-Peer=false -o Acquire::https::Verify-Host=false)

  patiently fetch_lists "${unchecked[@]}"
  fetch_packages "${unchecked[@]}" ca-certificates
  apt-get install --yes --no-install-recommends "${unchecked[@]}" ca-certificates
fi

# The lists that fix every version. When pinned, what the unchecked bootstrap above left is
# thrown away and fetched again with the TLS check enabled.
patiently fetch_lists

read -r -a packages <<< "$(sed -e 's/#.*//' /tmp/packages.txt | tr '\n' ' ')"

fetch_packages "${packages[@]}"
apt-get install --yes --no-install-recommends "${packages[@]}"

mv /tmp/docker-clean /etc/apt/apt.conf.d/docker-clean
rm -rf /var/lib/apt/lists/* /var/cache/apt/*.bin /tmp/no-archives /tmp/lists.log /tmp/packages.sha256

# Every installed package and its version, the base image's included, kept in the image so
# that two builds can be compared.
mkdir -p /etc/desktop
{
  if [[ -n $APT_SNAPSHOT ]]; then
    echo "# Written by the image build. Do not edit. Ubuntu archive snapshot: $APT_SNAPSHOT"
  else
    echo "# Written by the image build. NOT PINNED: Ubuntu packages came from the live archive"
  fi

  dpkg-query --show --showformat='${binary:Package}=${Version}\n' | LC_ALL=C sort
} > /etc/desktop/packages.lock
EOF

# How the packages were fixed: the snapshot's id, or `unpinned`.
LABEL ui-sandbox.packages="${APT_SNAPSHOT:-unpinned}"

# noVNC, the page that shows the desktop in a browser, from its own release, checked by its
# hash. The archive's is 1.3.0, from 2021. websockify, from the archive, serves it.
ARG NOVNC_VERSION=1.7.0
ARG NOVNC_SHA256=b1003a11b6e6e8d8f7f5e5586daae7f8ca651d8aee0aa155ff9ac841c48f52c6
RUN <<'EOF'
#!/bin/bash
set -euo pipefail

archive=/tmp/novnc.tar.gz
curl --fail --silent --show-error --location --retry 5 --output "$archive" \
  "https://github.com/novnc/noVNC/archive/refs/tags/v${NOVNC_VERSION}.tar.gz"
echo "${NOVNC_SHA256}  $archive" | sha256sum --check --quiet

install --directory /usr/share/novnc
tar --extract --gzip --file "$archive" --directory /usr/share/novnc --strip-components 1 \
  "noVNC-${NOVNC_VERSION}/vnc.html" "noVNC-${NOVNC_VERSION}/app" "noVNC-${NOVNC_VERSION}/core" \
  "noVNC-${NOVNC_VERSION}/vendor" "noVNC-${NOVNC_VERSION}/LICENSE.txt"
rm "$archive"
EOF

# Everything else that needs root, in a layer that takes seconds.
RUN <<'EOF'
#!/bin/bash
set -euo pipefail

# The session's user. It is never root: nothing here needs to be, and some GUI applications
# refuse to run as root. The base image's own user, `ubuntu`, holds uid 1000 and makes way.
userdel --remove ubuntu
groupadd --gid 1000 desktop
useradd --uid 1000 --gid 1000 --create-home --shell /bin/bash desktop

# The session's runtime directory: the bus socket, and what the commands know about running
# videos and applications.
install --directory --owner desktop --group desktop --mode 0700 /run/user/1000

# Where the display's socket goes. Only root may create this directory, and Xvfb isn't root.
install --directory --mode 1777 /tmp/.X11-unix

# The out directory: what the container produces for its caller to keep, logs and video. A
# caller mounts a directory here, or names another with DESKTOP_OUT_DIR.
install --directory --owner desktop --group desktop /sandbox /sandbox/out

# The startup commands of a layer on top.
install --directory /etc/desktop/start.d

# noVNC's page at the root of its port.
ln -s vnc.html /usr/share/novnc/index.html
EOF

COPY --chmod=0755 lib/ /usr/local/lib/desktop/
COPY --chmod=0755 bin/ /usr/local/bin/

# The window manager's settings: the image's own, and all of them.
COPY --chmod=0644 window-manager.xml /etc/desktop/window-manager.xml

# The colours of a window's frame, laid over the stock theme, which gives every size: a frame
# keeps the size it had.
COPY --chmod=0644 window-theme.rc /etc/desktop/window-theme.rc
RUN <<'EOF'
#!/bin/bash
set -euo pipefail

install --directory /usr/share/themes/Sandbox-Dark/openbox-3
cat /usr/share/themes/Clearlooks/openbox-3/themerc /etc/desktop/window-theme.rc \
  > /usr/share/themes/Sandbox-Dark/openbox-3/themerc
EOF

# The image's own name, which the control server gives in /health. The build passes it. A
# layer on this image writes its own name over this one.
ARG IMAGE=unknown
COPY --chmod=0644 <<EOF /etc/desktop/image
${IMAGE}
EOF

USER desktop
WORKDIR /home/desktop

# One display and one session bus for every process in the container, `docker exec` included.
#
# The session has no accessibility bus, and a toolkit that loads GTK, as Java does, would say
# so in every application's log. NO_AT_BRIDGE tells GTK not to look for one.
ENV DISPLAY=:99 \
    XDG_RUNTIME_DIR=/run/user/1000 \
    DBUS_SESSION_BUS_ADDRESS=unix:path=/run/user/1000/bus \
    LANG=C.UTF-8 \
    NO_AT_BRIDGE=1 \
    PATH=/opt/ui-sandbox/swing/bin:${PATH}

# Anti-aliased text for every Java application. A Java toolkit asks the desktop how to draw
# text, and this desktop has no settings daemon to answer, so without this Java draws text
# with no anti-aliasing at all. The variable reaches every JVM in the container, one started
# by another JVM included, which an option on a command line does not.
#
# `on` is greyscale. Measured on Java 17 and 25: `gasp` leaves some fonts jagged at small
# sizes, `lcd` puts coloured fringes on every letter, and `-Dswing.aatext=true` changes
# nothing.
#
# A layer that needs the variable for something else adds to it and keeps this.
ENV JAVA_TOOL_OPTIONS=-Dawt.useSystemAAFontSettings=on

# Healthy means the display is up. It says nothing about any application.
HEALTHCHECK --interval=10s --timeout=5s --start-period=60s --start-interval=1s --retries=3 \
  CMD ["desktop-ready"]

# No EXPOSE: the image publishes nothing by itself, and `docker run -P` would publish every
# exposed port on all of the host's interfaces.

# tini reaps what `docker exec` leaves behind; the session script is what supervises.
ENTRYPOINT ["tini", "--", "/usr/local/lib/desktop/session"]
