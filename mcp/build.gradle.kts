// An MCP server on the JDK alone, which the servers of this repository share. It is headless and
// depends on nothing: a server that is a guest in an application's JVM carries its classes in.
plugins { id("jdk.module") }

tasks.test {
  // Linux holds back the second of two small writes on the loopback until the first is
  // acknowledged, which a client acknowledges late. A test's answers would each wait for that.
  systemProperty("sun.net.httpserver.nodelay", "true")
}
