plugins {
    `kotlin-dsl`
}

dependencies {
    compileOnly(libs.android.gradlePlugin)
    compileOnly(libs.compose.gradlePlugin)
}

gradlePlugin {
    plugins {
        register("toolsHost") {
            id = "tools.android.host"
            implementationClass = "HostConventionPlugin"
        }
        register("toolsLibrary") {
            id = "tools.android.library"
            implementationClass = "LibraryConventionPlugin"
        }
        register("toolsPlugin") {
            id = "tools.android.plugin"
            implementationClass = "PluginConventionPlugin"
        }
    }
}
