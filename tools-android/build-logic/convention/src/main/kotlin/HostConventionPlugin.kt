import org.gradle.api.Plugin
import org.gradle.api.Project
import org.gradle.api.tasks.Copy
import org.gradle.kotlin.dsl.dependencies
import org.gradle.kotlin.dsl.project

/** Host app: bundles every shared library that plugins need at runtime. */
class HostConventionPlugin : Plugin<Project> {
    override fun apply(target: Project) = with(target) {
        configureApplication()
        addSharedLibraries()
        dependencies {
            add("implementation", project(":plugin-sdk"))
            add("debugImplementation", libs.findLibrary("androidx-compose-ui-tooling").get())
        }
        val apkDir = layout.buildDirectory.dir("outputs/apk/release")
        val exportHost = tasks.register("exportHost", Copy::class.java) {
            dependsOn("packageRelease")
            from(apkDir) { include("*.apk") }
            into(rootProject.layout.projectDirectory.dir("../Claude outputs/apk"))
            rename { "Tools-host.apk" }
        }
        tasks.matching { it.name == "assembleRelease" }.configureEach {
            dependsOn(exportHost)
        }
        Unit
    }
}
