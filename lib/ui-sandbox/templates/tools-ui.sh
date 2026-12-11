#!/usr/bin/env bash
# Runs ui-sandbox's ui at the version mise.toml pins, in this worktree. Written by `ui init`.
set -euo pipefail
unset CDPATH
root="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd -P)"
command -v mise > /dev/null || { echo "tools/ui needs mise: https://mise.jdx.dev/installing-mise.html" >&2; exit 127; }
unset "${!__MISE_@}"
UI_SANDBOX_CALLER_DIR="$(pwd -P)" exec mise -C "$root" exec -- ui "$@"
