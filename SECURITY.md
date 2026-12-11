# Security and trust

Use ui-sandbox with projects you trust to build and run locally. It gives each project
a separate display and input devices. Applications run in Docker and share the desktop,
its network and the project files visible in that container.

## What crosses the boundary

- **Project code**. Review wrappers, Dockerfiles, build commands, plugins and MCP settings
  before enabling them. Project commands run directly on the host. A client allowed to
  drive the sandbox can run commands inside the desktop and interact with applications.
- **Files**. The desktop can read the project, including ignored files. It can also read
  selected host JDKs and write its output under `build/ui/<sandbox>/`. Keep secrets outside
  the project. Treat screenshots, video, logs and other guest output as untrusted data.
  Never source or execute them on the host.
- **Network**. Applications can reach companion services, the network and the Docker host
  through `host.docker.internal`. The local viewer and optional application MCP relay bind
  to host loopback. An application that serves sensitive information should authenticate
  its own clients.
- **Sharing**. The viewer URL contains a password. An active Tailscale share allows other
  authorized tailnet clients with the link to see the display. Check what is visible before
  sharing. Keep watch URLs, status output, MCP traces and screenshots out of public logs.
  `tools/ui down` closes the desktop and stops its share. Kept files and screenshots can
  survive teardown.

## Report a security issue

[Report a vulnerability privately](https://github.com/digitalpetri/ui-sandbox/security/advisories/new).
Include the release version, host platform, affected command and a minimal reproduction
without credentials or private project files. Please avoid posting sensitive reports in
public issues.
