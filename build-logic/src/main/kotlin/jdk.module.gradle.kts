// How a standalone, headless JDK-only module is built: Java 25's toolchain targeting Java 17
// bytecode, JSpecify's annotations, and headless JUnit tests with a 30-second per-test and
// 10-minute per-task bound, with no Swing dependencies. Pass -PtestJava=<version> to run tests on
// another JDK, or -PjavaToolchain=<version> when building in an environment with another JDK.

import java.time.Duration

plugins { `java-library` }

val libs = the<VersionCatalogsExtension>().named("libs")

val toolchainJava = providers.gradleProperty("javaToolchain").map(String::toInt).orElse(25)

java { toolchain { languageVersion = toolchainJava.map(JavaLanguageVersion::of) } }

tasks.withType<JavaCompile>().configureEach { options.release = 17 }

tasks.withType<AbstractArchiveTask>().configureEach {
  isPreserveFileTimestamps = false
  isReproducibleFileOrder = true
}

val testJava = providers.gradleProperty("testJava").map(String::toInt)
if (testJava.isPresent) {
  val launcher =
      javaToolchains.launcherFor { languageVersion = testJava.map(JavaLanguageVersion::of) }
  tasks.withType<Test>().configureEach { javaLauncher = launcher }
}

dependencies {
  compileOnly(libs.findLibrary("jspecify").get())
  testCompileOnly(libs.findLibrary("jspecify").get())

  testImplementation(platform(libs.findLibrary("junit-bom").get()))
  testImplementation(libs.findLibrary("junit-jupiter").get())
  testRuntimeOnly(libs.findLibrary("junit-platform-launcher").get())
}

val testForks = Runtime.getRuntime().availableProcessors().coerceIn(1, 6)

tasks.test {
  useJUnitPlatform()
  systemProperty("java.awt.headless", "true")
  systemProperty("junit.jupiter.execution.timeout.default", "30s")
  timeout = Duration.ofMinutes(10)
  maxParallelForks = testForks
}
