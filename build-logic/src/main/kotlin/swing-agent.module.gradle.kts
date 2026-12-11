// How every module of the Swing agent is built: a Java library in the agent's own group, on Java
// 25's toolchain targeting Java 17 bytecode, that says its name and version in its JAR's manifest,
// and is tested with JUnit, headless. Pass -PtestJava=<version> to run tests on another JDK, or
// -PjavaToolchain=<version> when building in an environment with another JDK.

plugins { `java-library` }

group = "com.digitalpetri.swingagent"

val libs = the<VersionCatalogsExtension>().named("libs")

val toolchainJava = providers.gradleProperty("javaToolchain").map(String::toInt).orElse(25)

java { toolchain { languageVersion = toolchainJava.map(JavaLanguageVersion::of) } }

tasks.withType<JavaCompile>().configureEach { options.release = 17 }

val testJava = providers.gradleProperty("testJava").map(String::toInt)
if (testJava.isPresent) {
  val launcher =
      javaToolchains.launcherFor { languageVersion = testJava.map(JavaLanguageVersion::of) }
  tasks.withType<Test>().configureEach { javaLauncher = launcher }
}

tasks.withType<AbstractArchiveTask>().configureEach {
  isPreserveFileTimestamps = false
  isReproducibleFileOrder = true
}

tasks.withType<Jar>().configureEach {
  manifest.attributes(
      mapOf(
          "Implementation-Title" to archiveBaseName,
          "Implementation-Version" to archiveVersion,
      )
  )
}

dependencies {
  testImplementation(platform(libs.findLibrary("junit-bom").get()))
  testImplementation(libs.findLibrary("junit-jupiter").get())
  testRuntimeOnly(libs.findLibrary("junit-platform-launcher").get())
}

tasks.withType<Test>().configureEach {
  useJUnitPlatform()
  systemProperty("apple.awt.UIElement", "true")
}

tasks.named<Test>("test") { systemProperty("java.awt.headless", "true") }

tasks.withType<JavaExec>().configureEach { systemProperty("apple.awt.UIElement", "true") }
