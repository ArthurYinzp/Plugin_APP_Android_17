import com.android.build.api.dsl.ApplicationExtension
import org.gradle.api.Plugin
import org.gradle.api.Project
import org.gradle.api.tasks.Copy
import org.gradle.kotlin.dsl.configure
import org.gradle.kotlin.dsl.dependencies
import org.gradle.kotlin.dsl.project

/** Host app: bundles every shared library that plugins need at runtime. */
class HostConventionPlugin : Plugin<Project> {
    override fun apply(target: Project) = with(target) {
        configureApplication()
        addSharedLibraries()
        extensions.configure<ApplicationExtension> {
            defaultConfig { manifestPlaceholders["sharedLibs"] = sharedLibsFingerprint() }
        }
        dependencies {
            add("implementation", project(":plugin-sdk"))
            add("debugImplementation", libs.findLibrary("androidx-compose-ui-tooling").get())
        }
        val apkDir = layout.buildDirectory.dir("outputs/apk/release")
        val signed = hasReleaseKey()
        val exportHost = tasks.register("exportHost", Copy::class.java) {
            dependsOn("packageRelease")
            doFirst { check(signed) { NO_RELEASE_KEY } }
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
