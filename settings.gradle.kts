pluginManagement {
  includeBuild("build-logic")

  repositories {
    gradlePluginPortal()
    mavenCentral()
  }
}

dependencyResolutionManagement {
  repositoriesMode = RepositoriesMode.FAIL_ON_PROJECT_REPOS
  repositories { mavenCentral() }
}

rootProject.name = "ui-sandbox"

include(":mcp")

include(":swing-agent:protocol")

include(":swing-agent:plugin-api")

include(":swing-agent:agent")

include(":swing-agent:sample-app")

include(":swing-agent:sample-plugin")
