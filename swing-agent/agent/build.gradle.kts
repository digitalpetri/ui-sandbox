plugins { id("swing-agent.module") }

base { archivesName = "swing-agent" }

val sampleApp =
    configurations.create("sampleApp") {
      isCanBeConsumed = false
      isTransitive = false
    }
val pluginApi =
    configurations.create("pluginApi") {
      isCanBeConsumed = false
      isTransitive = false
    }
val samplePlugin =
    configurations.create("samplePlugin") {
      isCanBeConsumed = false
      isTransitive = false
    }

// What the implementation's jar takes in whole, beside the agent's own classes: the names the agent
// shares with its clients, and the MCP endpoint it serves from.
val carried =
    configurations.create("carried") {
      isCanBeConsumed = false
      isTransitive = false
    }

val testSupport = sourceSets.create("testSupport")
// The integration tests exercise the packaged agent, without its classes on the test classpath.
val integrationTest = sourceSets.create("integrationTest")
// The agent discovers this plugin from its own JAR.
val fixturePlugin = sourceSets.create("fixturePlugin")

configurations {
  val support = named(testSupport.implementationConfigurationName).get()
  testImplementation { extendsFrom(support) }
  named(integrationTest.implementationConfigurationName) { extendsFrom(support) }
}

dependencies {
  compileOnly(libs.jspecify)
  implementation(project(":swing-agent:protocol"))
  implementation(project(":mcp"))
  add(carried.name, project(":swing-agent:protocol"))
  add(carried.name, project(":mcp"))
  // The Boot-Class-Path manifest entry supplies a single shared copy at runtime.
  compileOnly(project(":swing-agent:plugin-api"))

  add(sampleApp.name, project(":swing-agent:sample-app"))
  add(pluginApi.name, project(":swing-agent:plugin-api"))
  add(samplePlugin.name, project(":swing-agent:sample-plugin"))

  "fixturePluginCompileOnly"(project(":swing-agent:plugin-api"))
  "fixturePluginCompileOnly"(libs.jspecify)

  "testSupportImplementation"(platform(libs.junit.bom))
  "testSupportImplementation"(libs.junit.jupiter.api)
  "testSupportImplementation"(libs.jackson.databind)
  "testSupportCompileOnly"(libs.jspecify)

  testImplementation(testSupport.output)
  testImplementation(project(":swing-agent:plugin-api"))

  "integrationTestImplementation"(testSupport.output)
  "integrationTestImplementation"(libs.junit.jupiter)
  "integrationTestCompileOnly"(libs.jspecify)
  "integrationTestCompileOnly"(project(":swing-agent:plugin-api"))
  "integrationTestRuntimeOnly"(libs.junit.platform.launcher)
}

val agentPackage = "com/digitalpetri/swingagent"
val entryPoint = listOf("$agentPackage/Agent.class", "$agentPackage/Agent\$*.class")
val pluginApiJar = "swing-agent-plugin-api.jar"

interface ArchiveServices {
  @get:javax.inject.Inject val archives: ArchiveOperations
}

// Keep the implementation off the application's classpath. Agent loads the nested JAR.
val implementationJar =
    tasks.register<Jar>("implementationJar") {
      val archives = objects.newInstance<ArchiveServices>().archives
      group = "build"
      description = "Packages the Swing agent implementation for the JAR under lib/."
      archiveAppendix = "impl"
      includeEmptyDirs = false
      from(sourceSets.main.get().output)
      from(carried.elements.map { jars -> jars.map { archives.zipTree(it) } }) {
        exclude("META-INF/**")
      }
      exclude(entryPoint + "$agentPackage/package-info.class")
    }

tasks.jar {
  includeEmptyDirs = false
  include(entryPoint + "*.jar")
  into("lib") { from(implementationJar) }
  manifest {
    attributes(
        "Premain-Class" to "com.digitalpetri.swingagent.Agent",
        "Agent-Class" to "com.digitalpetri.swingagent.Agent",
        "Implementation-Version" to project.version.toString(),
        "Boot-Class-Path" to pluginApiJar,
    )
  }
}

val agentInstall =
    tasks.register<Sync>("agentInstall") {
      group = "build"
      description = "Installs the agent and plugin API JARs side by side."
      into(layout.buildDirectory.dir("agent"))
      from(tasks.jar)
      val installedName = pluginApiJar
      from(pluginApi) { rename { installedName } }
    }

val samplePluginDirectory =
    tasks.register<Sync>("samplePluginDirectory") {
      group = "build"
      description = "Creates a plugin directory containing the sample application plugin."
      into(layout.buildDirectory.dir("plugins"))
      from(samplePlugin)
    }

val fixturePluginJar =
    tasks.register<Jar>("fixturePluginJar") {
      archiveFileName = "fixture-plugin.jar"
      destinationDirectory = layout.buildDirectory.dir("fixture-plugin")
      from(fixturePlugin.output)
      manifest {
        attributes("Swing-Agent-Needs-Class" to "com.digitalpetri.swingagent.sample.SampleApp")
      }
    }

val toolSchemas = "../docs/tool-schemas.json"
val toolDescriptions = "../docs/tool-descriptions.json"

fun Test.useToolSchemas() {
  inputs.file(toolSchemas).withPathSensitivity(PathSensitivity.RELATIVE)
  inputs.file(toolDescriptions).withPathSensitivity(PathSensitivity.RELATIVE)
  systemProperty("swingagent.toolSchemas", toolSchemas)
  systemProperty("swingagent.toolDescriptions", toolDescriptions)
}

fun Test.useMetalLookAndFeel() {
  systemProperty("swing.defaultlaf", "javax.swing.plaf.metal.MetalLookAndFeel")
}

abstract class TempDirectoryArgument : CommandLineArgumentProvider {

  @get:Internal abstract val directory: DirectoryProperty

  override fun asArguments(): Iterable<String> =
      listOf("-Djava.io.tmpdir=${directory.get().asFile.absolutePath}")
}

fun Test.useTaskTempDirectory() {
  val tempDir = temporaryDir
  jvmArgumentProviders.add(
      objects.newInstance<TempDirectoryArgument>().apply { directory.set(tempDir) }
  )
}

val testForks = Runtime.getRuntime().availableProcessors().coerceIn(1, 6)

tasks.test {
  systemProperty("java.awt.headless", "true")
  // Avoid Linux loopback Nagle + delayed-ACK stalls on two-write HTTP responses in unit tests.
  systemProperty("sun.net.httpserver.nodelay", "true")
  useTaskTempDirectory()
  useMetalLookAndFeel()
  useToolSchemas()
  maxParallelForks = testForks
  useJUnitPlatform { excludeTags("display") }
}

tasks.register<JavaExec>("generateToolSchemas") {
  group = "documentation"
  description =
      "Writes the running agent's tool schemas and descriptions to $toolSchemas and" +
          " $toolDescriptions."
  classpath = sourceSets.test.get().runtimeClasspath
  mainClass = "com.digitalpetri.swingagent.server.ToolSchemaFile"
  args(toolSchemas, toolDescriptions)
  systemProperty("java.awt.headless", "true")
}

abstract class SampleAppLaunch : CommandLineArgumentProvider {

  @get:InputDirectory
  @get:PathSensitive(PathSensitivity.RELATIVE)
  abstract val agentDirectory: DirectoryProperty

  @get:Input abstract val agentJarName: Property<String>

  @get:Input abstract val agentVersion: Property<String>

  @get:InputFiles
  @get:PathSensitive(PathSensitivity.NONE)
  abstract val sampleAppJar: ConfigurableFileCollection

  @get:Nested abstract val launcher: Property<JavaLauncher>

  @get:InputDirectory
  @get:PathSensitive(PathSensitivity.NONE)
  abstract val pluginDirectory: DirectoryProperty

  @get:InputFile
  @get:PathSensitive(PathSensitivity.NONE)
  abstract val fixturePlugin: RegularFileProperty

  @get:Internal abstract val workDirectory: DirectoryProperty

  override fun asArguments(): Iterable<String> =
      listOf(
          "-Dswingagent.agentJar=${agentDirectory.file(agentJarName).get().asFile.absolutePath}",
          "-Dswingagent.pluginDirectory=${pluginDirectory.get().asFile.absolutePath}",
          "-Dswingagent.fixturePluginJar=${fixturePlugin.get().asFile.absolutePath}",
          "-Dswingagent.agentVersion=${agentVersion.get()}",
          "-Dswingagent.sampleAppJar=${sampleAppJar.singleFile.absolutePath}",
          "-Dswingagent.sampleAppJava=${launcher.get().executablePath.asFile.absolutePath}",
          "-Dswingagent.sampleAppJavaVersion=${launcher.get().metadata.languageVersion.asInt()}",
          "-Dswingagent.workDirectory=${workDirectory.get().asFile.absolutePath}",
      )
}

val swingAgentVersion = version.toString()
val swingAgentJarName = tasks.jar.flatMap { it.archiveFileName }
val ownDisplay = providers.gradleProperty("swingagent.ownDisplay")
val display = providers.environmentVariable("DISPLAY")

fun Test.useOwnDisplay() {
  systemProperty("java.awt.headless", "false")
  systemProperty("swingagent.ownDisplay", "true")
  useJUnitPlatform { includeTags("display") }
  doNotTrackState("The result depends on the display.")

  val linux = System.getProperty("os.name").equals("Linux", ignoreCase = true)
  val hasX11Display = display.map { it.isNotBlank() }.getOrElse(false)
  val hasOwnDisplay = ownDisplay.map { it.toBoolean() }.getOrElse(false)
  doFirst {
    check(linux && hasX11Display && hasOwnDisplay) {
      "Run $path on an isolated Linux X11 display with -Pswingagent.ownDisplay=true."
    }
  }
}

fun Test.usePackagedAgent() {
  testClassesDirs = integrationTest.output.classesDirs
  classpath = integrationTest.runtimeClasspath
  exclude("**/ProbePlugin*")
  useTaskTempDirectory()
  useToolSchemas()

  val work = layout.buildDirectory.dir(name)
  jvmArgumentProviders.add(
      objects.newInstance<SampleAppLaunch>().apply {
        agentDirectory = layout.dir(agentInstall.map { it.destinationDir })
        agentJarName = swingAgentJarName
        agentVersion = swingAgentVersion
        pluginDirectory = layout.dir(samplePluginDirectory.map { it.destinationDir })
        fixturePlugin = fixturePluginJar.flatMap { it.archiveFile }
        sampleAppJar.from(sampleApp)
        // The sample application runs on the JVM the tests run on.
        launcher = javaLauncher
        workDirectory = work
      }
  )
}

val headlessTest =
    tasks.register<Test>("headlessTest") {
      group = "verification"
      description = "Exercises the packaged swing agent in headless applications."
      usePackagedAgent()
      systemProperty("java.awt.headless", "true")
      systemProperty("swingagent.windows", "none")
      maxParallelForks = testForks
      useJUnitPlatform { excludeTags("display") }
    }

tasks.check { dependsOn(headlessTest) }

val integrationTestOnDisplay =
    tasks.register<Test>("integrationTest") {
      group = "verification"
      description = "Exercises the packaged swing agent in windowed applications."
      usePackagedAgent()
      useOwnDisplay()
    }

val testOnDisplay =
    tasks.register<Test>("testOnDisplay") {
      group = "verification"
      description = "Exercises the swing agent's windowed unit tests."
      testClassesDirs = sourceSets.test.get().output.classesDirs
      classpath = sourceSets.test.get().runtimeClasspath
      useTaskTempDirectory()
      useToolSchemas()
      useMetalLookAndFeel()
      useOwnDisplay()
      // These tests hold the X11 toolkit lock to simulate a stalled event thread.
      jvmArgs(
          "--add-exports=java.desktop/sun.awt=ALL-UNNAMED",
          "--add-opens=java.desktop/sun.awt.X11=ALL-UNNAMED",
      )
      mustRunAfter(integrationTestOnDisplay)
    }

tasks.register("windowedTest") {
  group = "verification"
  description = "Runs the swing agent's windowed tests on an isolated Linux X11 display."
  dependsOn(integrationTestOnDisplay, testOnDisplay)
}
