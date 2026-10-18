plugins {
    id("com.android.library")
}

android {
    namespace = "com.geekplay.platform.android"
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
    api(project(":transport-runtime"))
    implementation(project(":projection-model"))
    implementation(project(":vehicle-domain"))
    implementation(libs.androidx.annotation)
    testImplementation(libs.junit)
    testImplementation("org.robolectric:robolectric:4.17")
}
