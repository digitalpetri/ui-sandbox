# Windowed Swing tests

`:swing-agent:agent:windowedTest` sends real input and passes only on a display nothing else uses.
`tools/ui agent-tests` runs it in a throwaway sandbox of its own (`<sandbox>-tests`), where Gradle
builds a copy of the worktree's sources and runs both suites (`integrationTest` and
`testOnDisplay`) on its own X11 display. It prints a summary, exits non-zero when a test fails,
and keeps `summary.txt`, JUnit XML (`test-results/`), Gradle HTML (`reports/`), and its Gradle
cache (`gradle/`, about 800 MB on the first run) in `build/ui/<sandbox>-tests/`. Because Docker's
client can exit 0 when interrupted, a run counts as finished only if it wrote `summary.txt`.

```bash
tools/ui agent-tests                                                         # both suites on Java 25
tools/ui agent-tests --java 17                                               # both suites on Java 17
tools/ui agent-tests :swing-agent:agent:integrationTest --tests '*SessionIT' # one class
```

Run these commands from the [source checkout](../CONTRIBUTING.md). Allow network access
for Gradle and its dependencies on the first run. Use separate caches for host and guest.
