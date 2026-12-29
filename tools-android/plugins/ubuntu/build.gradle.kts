import java.net.URI
import java.security.MessageDigest

// The module name "ubuntu" is the plugin ID; the package becomes com.zpyin.tools.plugin.ubuntu.
plugins {
    alias(libs.plugins.tools.plugin)
}

/**
 * Ubuntu 24.04's official 6.8.0-155 kernel, packed into the plugin as assets/kernel.bin. Its modules are pinned
 * in Images.kt; both must be changed together. Ubuntu 26.04's own 7.0 kernel is not used because its hardware
 * access flag support (CONFIG_ARM64_HAFT) froze a phone with a recent Dimensity chip.
 */
abstract class FetchKernel : DefaultTask() {
    @get:Input abstract val url: Property<String>
    @get:Input abstract val sha256: Property<String>
    @get:Internal abstract val cache: RegularFileProperty
    @get:OutputDirectory abstract val output: DirectoryProperty

    @TaskAction
    fun fetch() {
        val file = cache.get().asFile
        if (!file.isFile || hash(file) != sha256.get()) {
            file.parentFile.mkdirs()
            URI(url.get()).toURL().openStream().use { input -> file.outputStream().use { input.copyTo(it) } }
            if (hash(file) != sha256.get()) {
                file.delete()
                throw GradleException("The kernel at ${url.get()} is no longer 6.8.0-155; update the pins in build.gradle.kts and Images.kt")
            }
        }
        file.copyTo(output.get().file("kernel.bin").asFile, overwrite = true)
    }

    private fun hash(file: File) = MessageDigest.getInstance("SHA-256").digest(file.readBytes()).joinToString("") { "%02x".format(it) }
}

val fetchKernel = tasks.register<FetchKernel>("fetchKernel") {
    url = "https://cloud-images.ubuntu.com/releases/24.04/release/unpacked/ubuntu-24.04-server-cloudimg-arm64-vmlinuz-generic"
    sha256 = "73d8d133e8992c398b0295ee4f2398f589a746e4ec6afad5407ae5b8e556865c"
    cache = layout.projectDirectory.file("kernel/vmlinuz-6.8.0-155-generic")
}

androidComponents {
    onVariants { it.sources.assets?.addGeneratedSourceDirectory(fetchKernel, FetchKernel::output) }
}

// The terminal, the image handling and the VNC client are plain Kotlin and unit-tested on the JVM. The convention
// plugin strips the Kotlin stdlib from every runtime classpath, so the tests get it back separately.
val testKotlin: Configuration = configurations.create("testKotlin")
dependencies {
    testImplementation(libs.junit)
    testCompileOnly(platform(libs.androidx.compose.bom))
    testCompileOnly(libs.androidx.compose.runtime)
    testKotlin("org.jetbrains.kotlin:kotlin-stdlib:${libs.versions.kotlin.get()}")
    testRuntimeOnly(files(testKotlin))
}
