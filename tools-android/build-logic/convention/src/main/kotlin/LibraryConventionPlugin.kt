import org.gradle.api.Plugin
import org.gradle.api.Project

/** Android library modules (plugin-sdk). */
class LibraryConventionPlugin : Plugin<Project> {
    override fun apply(target: Project) = with(target) {
        configureLibrary()
        addSharedLibraries()
    }
}
