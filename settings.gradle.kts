pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
    }
}

rootProject.name = "signal-boost-ai"

include(":shared:measurement-contracts")
include(":shared:domain")
include(":shared:ai-contracts")
include(":shared:consent")
include(":shared:history")
include(":shared:diagnostics")
include(":shared:networking")
include(":backend")
include(":mobile:measurement")
include(":mobile:androidApp")
