// The agent takes these classes in whole, inside an application's JVM: they depend on nothing, not
// even an annotation.
plugins { id("swing-agent.module") }

base { archivesName = "swing-agent-protocol" }
