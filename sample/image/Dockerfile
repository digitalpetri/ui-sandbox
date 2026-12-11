# Sample project image: built on java-17, adds Eclipse Temurin 25 beside it at /opt/java/25,
# installs x11-apps (for xclock, a non-Java window), and copies the extra build context `notes`.
ARG BASE
FROM eclipse-temurin:25.0.3_9-jdk-noble@sha256:e94f1dc880339ab3884b69176b79c8dc4124b722e059c7ff7f0bf53b603a46f8 AS java-25

FROM ${BASE}

USER root

COPY --from=java-25 /opt/java/openjdk /opt/java/25

# Install x11-apps from the desktop image's pinned Ubuntu archive snapshot and refresh packages.lock.
RUN <<'EOF'
#!/bin/bash
set -euo pipefail
export DEBIAN_FRONTEND=noninteractive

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

patiently apt-get update -o APT::Update::Error-Mode=any
patiently apt-get install --yes --no-install-recommends x11-apps
rm -rf /var/lib/apt/lists/*

header="$(head -n 1 /etc/desktop/packages.lock 2> /dev/null || true)"
{
  [[ $header != \#* ]] || printf '%s\n' "$header"
  dpkg-query --show --showformat='${binary:Package}=${Version}\n' | LC_ALL=C sort
} > /etc/desktop/packages.lock
EOF

# Copy the named extra build context `notes` (sample/image-notes) into the image.
RUN --mount=type=bind,from=notes,target=/tmp/notes <<'EOF'
#!/bin/bash
set -euo pipefail
install --directory --mode 0755 /etc/sample
install --mode 0644 /tmp/notes/README.txt /etc/sample/notes.txt
EOF

ARG IMAGE=unknown
COPY --chmod=0644 <<EOF /etc/desktop/image
${IMAGE}
EOF

USER desktop
