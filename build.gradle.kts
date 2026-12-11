// The group and the version of every project are in gradle.properties, unless a convention plugin
// of build-logic gives a module another group. Each module says how it is built in its own plugins
// block.
plugins {
  base
  alias(libs.plugins.spotless)
}

// One format for every Java file in the repository, checked by `check`.
// Target each subproject's src/ and sandbox/ directly rather than walking the root directory,
// so storing the Gradle configuration cache under .gradle/ does not invalidate itself.
spotless {
  java {
    target(
        subprojects.map {
          fileTree(it.layout.projectDirectory.dir("src")) { include("**/*.java") }
        },
        fileTree("sandbox") {
          include("**/*.java")
          exclude("**/build/**", "**/target/**")
        },
    )

    googleJavaFormat(libs.versions.google.java.format.get()).reflowLongStrings()
    trimTrailingWhitespace()
    endWithNewline()
  }
}

// The sandbox keeps its logs, screenshots and video in build/ui/, even while it runs, so `clean`
// removes everything else in build/ and leaves that.
tasks.clean {
  setDelete(
      layout.buildDirectory.map { build ->
        build.asFile.listFiles { file -> file.name != "ui" }.orEmpty()
      }
  )
}
