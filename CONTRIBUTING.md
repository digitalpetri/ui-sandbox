# Contributing

Start with the [sample](README.md#try-the-sample). Use a Linux host with Docker, Git,
Bash, Python 3.9+, coreutils and mise. Run Gradle through `mise exec --` from the root.
The build uses JDK 25 and targets Java 17.

## Find the right layer

| Area | Owner |
| --- | --- |
| Project selection, Docker lifecycle, images, services and app commands | `bin/ui` |
| Worktree selection for MCP, cancellation, progress and evidence | `bin/ui-mcp` |
| Configuration, project initialization, image contexts and safe capture files | `lib/ui-sandbox/` |
| Java-free desktop, display API and application MCP relay | `images/desktop/` |
| JDK layers and pinned image digests | `images/java/` |
| Mounted launch and discovery scripts | `lib/swing/` |
| Agent, plugin contract, protocol and sample app | [Swing agent](swing-agent/README.md) |
| JDK-only HTTP MCP endpoint | [MCP module](mcp/README.md) |

In this checkout the wrappers run the source directly. In a consumer project they run the
pinned release. The broker calls the selected worktree's wrapper, so keep CLI status output
compatible with other versions. Make recipe changes in the shared config reader and update
[the reference](docs/config.md). Run `tools/ui init` to refresh the managed instructions.

Read [AGENTS.md](AGENTS.md) for conventions and [the Swing notes](swing-agent/AGENTS.md)
for packaging and schema checks. Keep host Python on the standard library. Add a focused
regression test for a bug or an important invariant and explain what it guards.

## Verify a change

Install the pinned JDK and a JDK 17. Set the Gradle installation path if it cannot find 17.

```bash
mise install
mise install java@temurin-17.0.21+9
mise exec -- ./gradlew spotlessApply
mise exec -- ./gradlew build
mise exec -- ./gradlew test headlessTest -PtestJava=17 --rerun-tasks --no-build-cache \
  "-Dorg.gradle.java.installations.paths=$(mise where java@temurin-17.0.21+9)"
tools/config-test
tools/ui-test
tools/ui-mcp-test
tools/init-test
tools/ui-tour-review-test
tools/scrub-check-test
tools/mcp-relay-test
tools/ui init --check
tools/ui config check
tools/sample-test
tools/release-tarball 0.0.0-ci build/release
tools/release-test build/release/ui-sandbox-0.0.0-ci.tar.gz
```

The packer exports **committed HEAD**. Run the sample before committing, then verify the
archive from the commit you want to ship. Use `tools/ui agent-tests --java 17` and
`tools/ui agent-tests --java 25` for windowed changes. These run in separate Docker
desktops. See [windowed tests](docs/testing.md) for targeted runs and reports.

To try this checkout in a consumer, invoke its absolute `bin/ui` path from that project.
To test existing wrappers, use `mise link github:digitalpetri/ui-sandbox@dev /path/to/ui-sandbox`
and add `"github:digitalpetri/ui-sandbox" = "dev"` under `[tools]` in an untracked
`mise.local.toml`. Remove the local override when finished.

Describe observable changes, tests run and any limitations in your pull request. Include
a screenshot for visible changes after checking it for sensitive information. Use the
[private reporting channel](SECURITY.md) for security issues.

## Host release checklist

1. Update the version in the installation examples and the [agent skill](skills/ui-sandbox/SKILL.md),
   including its documentation links. Add the version to
   [CHANGELOG.md](CHANGELOG.md) with **What a project must change** and keep the Unreleased
   section for CI. Commit and verify the release tree.
2. Run the checks above and pack the actual version twice in separate directories. Compare
   the archives, check the checksum and run `tools/release-test` on the versioned archive.
3. After CI passes, tag the verified commit `vX.Y.Z` and push that tag. The release workflow
   builds and tests the archive, attests it for public releases and uploads the same archive
   and its checksum. A hyphenated version is marked as a prerelease.
4. Check the downloaded checksum, verify the build attestation and follow the
   [installation example](docs/install.md) with a fresh mise cache. Confirm both the CLI
   and broker report the release version. Never replace an already published version.
