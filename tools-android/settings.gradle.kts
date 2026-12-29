pluginManagement {
    includeBuild("build-logic")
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

rootProject.name = "tools-android"

include(":host")
include(":plugin-sdk")

// One application module per plugin. Add a line here for each new plugin.
include(":plugins:sample")
include(":plugins:compass")
include(":plugins:particles")
include(":plugins:axiom")
include(":plugins:colab")
include(":plugins:knowledge-map")
include(":plugins:fx-991cw")
include(":plugins:fx-991cnx")
include(":plugins:ubuntu")
