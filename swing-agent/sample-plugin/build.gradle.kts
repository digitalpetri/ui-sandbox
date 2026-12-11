plugins { id("swing-agent.module") }

base { archivesName = "sample-plugin" }

dependencies {
  compileOnly(libs.jspecify)
  compileOnly(project(":swing-agent:plugin-api"))
  compileOnly(project(":swing-agent:sample-app"))

  testCompileOnly(libs.jspecify)
  testImplementation(project(":swing-agent:plugin-api"))
  testImplementation(project(":swing-agent:sample-app"))
}

tasks.jar {
  manifest {
    attributes("Swing-Agent-Needs-Class" to "com.digitalpetri.swingagent.sample.ValveMimic")
  }
}
