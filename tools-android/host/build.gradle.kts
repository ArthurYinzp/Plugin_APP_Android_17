plugins {
    alias(libs.plugins.tools.host)
}

android {
    namespace = "com.zpyin.tools"
    defaultConfig {
        applicationId = "com.zpyin.tools"
        versionCode = 2
        versionName = "1.1.0"
    }
    buildTypes {
        release { proguardFiles("proguard-rules.pro") }
    }
    testOptions {
        unitTests.isIncludeAndroidResources = true
    }
}

dependencies {
    testImplementation(libs.junit)
    testImplementation(libs.robolectric)
}
