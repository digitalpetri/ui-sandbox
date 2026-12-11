# Changelog

All notable changes to `ui-sandbox` are documented in this file.

The format follows [Keep a Changelog](https://keepachangelog.com/en/1.1.0/) and
[Semantic Versioning](https://semver.org/). Before `1.0.0`, minor releases (`0.x.0`) may include
changes that require project updates, listed under **What a project must change**.

## [Unreleased]

### What a project must change

None.

## [0.1.0] - 2026-12-11

### What a project must change

This is the first release. Ignore `build/ui/` in Git before running `ui init`.
See the [installation guide](https://github.com/digitalpetri/ui-sandbox/blob/v0.1.0/docs/install.md)
for the prerequisites and first launch.

### Added

- Docker-based virtual X11 desktop image (`desktop`, Java-free, Ubuntu 24.04 snapshot-pinned) and
  base Temurin JDK images (`java-17`, `java-21`, `java-25`).
- In-process Swing instrumentation agent (`swing-agent/`) and JDK-only Streamable HTTP MCP endpoint
  (`mcp/`), compiled to Java 17 bytecode and mounted read-only into sandboxes from the tool home.
- Project configuration (`ui-sandbox.json`) read and validated by `lib/ui-sandbox/config.py`:
  app recipes, Java runtime selection (image JDK, project/image runtime, or Linux host JDK),
  application MCP settings rendering (`app start --mcp`, `ui mcp --json`), sidecar services and
  groups with readiness checks and kept files, custom project images (`ARG BASE` / `FROM ${BASE}`)
  with extra build contexts, and host project commands.
- Host CLI (`bin/ui`) and stdio MCP server (`bin/ui-mcp`) with config-driven instructions and tool
  descriptions, `ui watch --share` and `sandbox_open`'s `share` over Tailscale, and `ui init`
  (including `--check` and `--force`).
- Deterministic release tarball packaging with a SHA-256 checksum (`tools/release-tarball`) and tag-triggered GitHub
  release workflow (`.github/workflows/release.yml`).
- Worked root sample project (`ui-sandbox.json`, `sample/`) exercising every extension point:
  - recipes `sample` (Java 17 with `build`, `plugins`, `freshDir`, `idleTool`, `mcp`, and `env`),
    `sample-25` (Java 25 beside Java 17), `smoke`, and `xclock` (non-Java display app requiring
    `extras`);
  - project image `extras` (`sample/image/Dockerfile`, built on `java-17` with Temurin 25 at
    `/opt/java/25`, snapshot-pinned `x11-apps`, and an extra `notes` build context);
  - companion HTTP service `echo` (`sample/services/echo/`) with `ready.port: 8080` and
    `keep: ["/data/id"]`, paired with project command `sample/commands/echo-id`;
  - `sample_idle` tool in the sample plugin, opt-in live `:mcp` server (`sample_state` tool reading
    the rendered `sample/mcp/settings.json`), opt-in `Fetch Echo` async UI action, and fixed
    `sample-app.jar` archive filename.
- End-to-end archive consumer test, sample sandbox test script (`tools/sample-test`) and PR `sandbox` CI job in
  `.github/workflows/ci.yml` that runs without depending on GitHub Actions artifact uploads.
- On-demand `workflow_dispatch` workflow (`.github/workflows/display-tests.yml`) running
  `tools/ui agent-tests` on Java 25, Java 17, or both.
