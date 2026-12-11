plugins { id("swing-agent.module") }

base { archivesName = "sample-app" }

val carried =
    configurations.create("carried") {
      isCanBeConsumed = false
      isTransitive = false
    }

dependencies {
  compileOnly(libs.jspecify)
  implementation(project(":mcp"))
  add(carried.name, project(":mcp"))

  testCompileOnly(libs.jspecify)
}

interface ArchiveServices {
  @get:javax.inject.Inject val archives: ArchiveOperations
}

tasks.jar {
  val archives = objects.newInstance<ArchiveServices>().archives
  archiveFileName = "sample-app.jar"
  includeEmptyDirs = false
  from(carried.elements.map { jars -> jars.map { archives.zipTree(it) } }) { exclude("META-INF/**") }
  manifest { attributes("Main-Class" to "com.digitalpetri.swingagent.sample.SampleApp") }
}
