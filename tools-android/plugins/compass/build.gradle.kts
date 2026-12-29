// The module name "compass" is the plugin ID; the package becomes com.zpyin.tools.plugin.compass.
plugins {
    alias(libs.plugins.tools.plugin)
}

// The heading math is plain Kotlin and unit-tested on the JVM. The convention plugin strips the Kotlin stdlib
// from every runtime classpath (the host provides it on devices), so the tests get it back separately.
val testKotlin: Configuration = configurations.create("testKotlin")
dependencies {
    testImplementation(libs.junit)
    testCompileOnly(platform(libs.androidx.compose.bom))
    testCompileOnly(libs.androidx.compose.runtime)
    testKotlin("org.jetbrains.kotlin:kotlin-stdlib:${libs.versions.kotlin.get()}")
    testRuntimeOnly(files(testKotlin))
}
