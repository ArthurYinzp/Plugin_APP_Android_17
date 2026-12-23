// The module name "axiom" is the plugin ID; the package becomes com.zpyin.tools.plugin.axiom.
plugins {
    alias(libs.plugins.tools.plugin)
}

// The calculation engine is plain Kotlin and unit-tested on the JVM. The convention
// plugin strips the Kotlin stdlib from every runtime classpath (the host provides it on devices), so the
// tests get it back from a separate configuration.
android {
    testOptions { unitTests.isIncludeAndroidResources = true }
}

val testKotlin: Configuration = configurations.create("testKotlin")
dependencies {
    testImplementation(libs.junit)
    // The Compose compiler plugin also runs on test sources and insists on seeing the runtime.
    testCompileOnly(platform(libs.androidx.compose.bom))
    testCompileOnly(libs.androidx.compose.runtime)
    // Screenshot test: renders the real UI under Robolectric (native graphics) into PNGs.
    testImplementation(platform(libs.androidx.compose.bom))
    testImplementation(libs.androidx.compose.ui)
    testImplementation(libs.androidx.compose.foundation)
    testImplementation(libs.androidx.compose.material3)
    testImplementation(libs.androidx.activity.compose)
    testImplementation(project(":plugin-sdk"))
    testImplementation(libs.robolectric)
    // Robolectric needs the libraries' resources (R classes) in the tested variant; debug only, the
    // exported release package still gets them from the host.
    debugRuntimeOnly(platform(libs.androidx.compose.bom))
    debugRuntimeOnly(libs.androidx.compose.material3)
    debugRuntimeOnly(libs.androidx.activity.compose)
    testKotlin("org.jetbrains.kotlin:kotlin-stdlib:${libs.versions.kotlin.get()}")
    testRuntimeOnly(files(testKotlin))
}

// ./gradlew :plugins:axiom:testDebugUnitTest -Paxiom.screens=true renders every screen to build/screens/.
tasks.withType<Test>().configureEach {
    systemProperty("axiom.screens", providers.gradleProperty("axiom.screens").getOrElse("false"))
    maxHeapSize = "3g"
}
