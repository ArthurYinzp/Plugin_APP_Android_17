import com.android.build.api.dsl.ApplicationExtension
import org.gradle.api.Plugin
import org.gradle.api.Project
import org.gradle.api.tasks.Copy
import org.gradle.kotlin.dsl.configure
import org.gradle.kotlin.dsl.dependencies
import org.gradle.kotlin.dsl.project
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.ZipFile

/**
 * Plugin package: built in APK format (to reuse the signing and resource toolchain) but **never
 * installed on the system**. The host imports it into private storage and loads it on demand.
 *
 * The module name is the plugin ID: plugins/rv-reducer → ID "rv-reducer", package com.zpyin.tools.plugin.rv_reducer.
 * Shared libraries and plugin-sdk come from the host at runtime (parent-first) and are not packaged.
 */
class PluginConventionPlugin : Plugin<Project> {
    override fun apply(target: Project) = with(target) {
        configureApplication()
        // Shared libraries and the SDK come from the host at runtime, so the plugin only compiles
        // against them. Packaging copies is not just waste: R8 then sees a closed world in which,
        // for example, nothing ever creates a Compose Composer, and turns plugin UI code into
        // "throw null". As compile-only libraries R8 treats them as external and leaves calls alone.
        addSharedLibraries("compileOnly")
        configurations.matching { it.name.endsWith("RuntimeClasspath") }.configureEach {
            exclude(mapOf("group" to "org.jetbrains.kotlin")) // the stdlib the Kotlin plugin adds by default
        }
        val pluginId = name
        val pkg = "com.zpyin.tools.plugin." + pluginId.replace('-', '_')
        extensions.configure<ApplicationExtension> {
            namespace = pkg
            defaultConfig {
                applicationId = pkg
                versionCode = 1
                versionName = "1.0.0"
                manifestPlaceholders["pluginId"] = pluginId
                manifestPlaceholders["sharedLibs"] = sharedLibsFingerprint()
            }
            // Adds the fingerprint without every plugin having to declare it.
            listOf("debug", "release").forEach {
                sourceSets.getByName(it).manifest.srcFile(rootProject.file("gradle/plugin-manifest.xml"))
            }
            buildTypes {
                getByName("release") {
                    proguardFiles(rootProject.file("gradle/plugin-rules.pro"))
                }
            }
        }
        dependencies {
            add("compileOnly", project(":plugin-sdk"))
        }
        // ./gradlew :plugins:<id>:exportPlugin → ../Claude outputs/apk/<id>.tplug (the release APK under
        // another extension, so tapping it on a device never offers a system install).
        val apkDir = layout.buildDirectory.dir("outputs/apk/release")
        val signed = hasReleaseKey()
        val ownPrefix = "L" + pkg.replace('.', '/') + "/"
        tasks.register("exportPlugin", Copy::class.java) {
            dependsOn("assembleRelease")
            // Parent-first loading resolves any class name the host also has to the host's class, so
            // every class in the package must live under the plugin's own package.
            doFirst {
                check(signed) { NO_RELEASE_KEY }
                apkDir.get().asFile.listFiles { f -> f.extension == "apk" }.orEmpty().forEach { apk ->
                    val stray = dexClassNames(apk).filterNot { it.startsWith(ownPrefix) }
                    check(stray.isEmpty()) { "${apk.name}: classes outside $ownPrefix would be shadowed by the host: $stray" }
                }
            }
            from(apkDir) { include("*.apk") }
            into(rootProject.layout.projectDirectory.dir("../Claude outputs/apk"))
            rename { "$pluginId.tplug" }
        }
        Unit
    }
}

/** Class descriptors (e.g. "Lcom/x/Y;") defined in every classes*.dex of [apk]. */
private fun dexClassNames(apk: File): List<String> = ZipFile(apk).use { zip ->
    zip.entries().toList().filter { it.name.matches(Regex("classes\\d*\\.dex")) }.flatMap { e ->
        val dex = ByteBuffer.wrap(zip.getInputStream(e).use { it.readBytes() }).order(ByteOrder.LITTLE_ENDIAN)
        fun string(index: Int): String {
            var at = dex.getInt(dex.getInt(0x3C) + 4 * index)
            while (dex.get(at) < 0) at++ // skip the ULEB128 length
            at++
            val start = at
            while (dex.get(at) != 0.toByte()) at++
            return String(dex.array(), start, at - start, Charsets.UTF_8)
        }
        val typeIds = dex.getInt(0x44)
        val classDefs = dex.getInt(0x64)
        (0 until dex.getInt(0x60)).map { i -> string(dex.getInt(typeIds + 4 * dex.getInt(classDefs + 32 * i))) }
    }
}
