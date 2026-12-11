plugins { id("swing-agent.module") }

base { archivesName = "swing-agent-plugin-api" }

dependencies { compileOnly(libs.jspecify) }
