// The module name "knowledge-map" is the plugin ID; the package becomes com.zpyin.tools.plugin.knowledge_map.
plugins {
    alias(libs.plugins.tools.plugin)
}

android {
    testOptions { unitTests.isIncludeAndroidResources = true }
}

// Same test setup as axiom: Robolectric for org.json and screenshots, and the Kotlin stdlib that the
// convention plugin strips from every runtime classpath.
val testKotlin: Configuration = configurations.create("testKotlin")
dependencies {
    testImplementation(libs.junit)
    testImplementation(platform(libs.androidx.compose.bom))
    testImplementation(libs.androidx.compose.ui)
    testImplementation(libs.androidx.compose.foundation)
    testImplementation(libs.androidx.compose.material3)
    testImplementation(libs.androidx.activity.compose)
    testImplementation(project(":plugin-sdk"))
    testImplementation(libs.robolectric)
    debugRuntimeOnly(platform(libs.androidx.compose.bom))
    debugRuntimeOnly(libs.androidx.compose.material3)
    debugRuntimeOnly(libs.androidx.activity.compose)
    testKotlin("org.jetbrains.kotlin:kotlin-stdlib:${libs.versions.kotlin.get()}")
    testRuntimeOnly(files(testKotlin))
}

// -Pkm.zip=/path/to/KnowledgeMap.zip also checks a real atlas and renders the screens from it. The content is
// personal and must never be committed, so the tests in this repository only carry a made-up one.
tasks.withType<Test>().configureEach {
    systemProperty("km.zip", providers.gradleProperty("km.zip").getOrElse(""))
    maxHeapSize = "3g"
}
