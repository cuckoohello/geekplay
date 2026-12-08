plugins {
    id("com.android.library")
}

android {
    namespace = "com.geekplay.platform.gkui"
    compileSdk = 37

    defaultConfig {
        minSdk = 21
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }

    testOptions {
        unitTests.isIncludeAndroidResources = true
    }

}

dependencies {
    implementation(project(":transport-runtime"))
    implementation(project(":platform-android"))
    implementation(project(":platform-host"))
    implementation(project(":projection-maintenance"))
    implementation(project(":vehicle-domain"))
    implementation(libs.androidx.core)
    testImplementation(project(":vehicle-profiles"))
    testImplementation(libs.junit)
    testImplementation("org.robolectric:robolectric:4.17")
}
