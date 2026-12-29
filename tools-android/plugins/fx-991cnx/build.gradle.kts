// The module name "fx-991cnx" is the plugin ID; the package becomes com.zpyin.tools.plugin.fx_991cnx.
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

// ./gradlew :plugins:fx-991cnx:testDebugUnitTest -Pfx.screens=true renders the calculator to Claude outputs/screens/fx-991cnx/;
// -Pfx.figures=<folder> compares the display with pictures of the manual, which are not part of the project.
tasks.withType<Test>().configureEach {
    systemProperty("fx.screens", providers.gradleProperty("fx.screens").getOrElse("false"))
    systemProperty("fx.figures", providers.gradleProperty("fx.figures").getOrElse(""))
    maxHeapSize = "3g"
    // A second Compose activity in the same process can miss updates under Robolectric.
    if (providers.gradleProperty("fx.screens").orNull == "true") setForkEvery(1)
}
