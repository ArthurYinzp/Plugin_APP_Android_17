import com.android.build.api.dsl.ApplicationExtension
import com.android.build.api.dsl.LibraryExtension
import org.gradle.api.JavaVersion
import org.gradle.api.Project
import org.gradle.api.artifacts.VersionCatalog
import org.gradle.api.artifacts.VersionCatalogsExtension
import org.gradle.kotlin.dsl.configure
import org.gradle.kotlin.dsl.dependencies
import org.gradle.kotlin.dsl.getByType
import java.util.Properties

internal val Project.libs: VersionCatalog
    get() = extensions.getByType<VersionCatalogsExtension>().named("libs")

private fun Project.sdk(name: String): String = libs.findVersion(name).get().requiredVersion

/** "37.1" → (37, 1); "37" → (37, 0). */
private fun Project.compileSdkLevel(): Pair<Int, Int> {
    val parts = sdk("compileSdk").split('.')
    return parts[0].toInt() to (parts.getOrNull(1)?.toInt() ?: 0)
}

/**
 * Libraries shared by host and plugins (versions pinned by one catalog). The host packages them;
 * plugins only compile against them (compileOnly) and get the host's copies at runtime.
 */
private val sharedLibraries = listOf(
    "androidx-core-ktx",
    "androidx-activity-compose",
    "androidx-lifecycle-runtime-compose",
    "kotlinx-coroutines-android",
    "androidx-compose-ui",
    "androidx-compose-foundation",
    "androidx-compose-material3",
    "androidx-compose-ui-tooling-preview",
)

internal fun Project.addSharedLibraries(configuration: String = "implementation") {
    pluginManager.apply("org.jetbrains.kotlin.plugin.compose")
    dependencies {
        add(configuration, platform(libs.findLibrary("androidx-compose-bom").get()))
        sharedLibraries.forEach { add(configuration, libs.findLibrary(it).get()) }
    }
}

/** Common config for host and plugins: same SDKs, same signing key, same release optimisation. */
internal fun Project.configureApplication() {
    pluginManager.apply("com.android.application")
    val (major, minor) = compileSdkLevel()
    val keystore = rootProject.file("keystore.properties")

    extensions.configure<ApplicationExtension> {
        compileSdk { version = release(major) { minorApiLevel = minor } }
        defaultConfig {
            minSdk = sdk("minSdk").toInt()
            targetSdk = sdk("targetSdk").toInt()
        }
        compileOptions {
            sourceCompatibility = JavaVersion.VERSION_17
            targetCompatibility = JavaVersion.VERSION_17
        }
        buildFeatures { compose = true }

        signingConfigs {
            if (keystore.exists()) {
                val p = Properties().apply { keystore.inputStream().use(::load) }
                create("shared") {
                    storeFile = rootProject.file(p.getProperty("storeFile")) // relative paths are from tools-android/
                    storePassword = p.getProperty("storePassword")
                    keyAlias = p.getProperty("keyAlias")
                    keyPassword = p.getProperty("keyPassword")
                }
            }
        }

        buildTypes {
            getByName("release") {
                isMinifyEnabled = true // R8 full mode is the AGP default
                isShrinkResources = true
                isDebuggable = false
                proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"))
                // No keystore.properties: fall back to the debug key so host and plugins still share a signature.
                signingConfig = signingConfigs.findByName("shared") ?: signingConfigs.getByName("debug")
            }
        }

        packaging {
            resources.excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }
}

internal fun Project.configureLibrary() {
    pluginManager.apply("com.android.library")
    val (major, minor) = compileSdkLevel()
    extensions.configure<LibraryExtension> {
        compileSdk { version = release(major) { minorApiLevel = minor } }
        defaultConfig { minSdk = sdk("minSdk").toInt() }
        compileOptions {
            sourceCompatibility = JavaVersion.VERSION_17
            targetCompatibility = JavaVersion.VERSION_17
        }
        buildFeatures { compose = true }
    }
}
