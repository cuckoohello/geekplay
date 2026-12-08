plugins {
    id("com.android.library")
}

android {
    namespace = "com.geekplay.protocol.carlife"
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
    implementation(project(":product-settings"))
    implementation(project(":transport-runtime"))
    implementation(project(":projection-presentation-android"))
    implementation(project(":media-runtime"))
    implementation(project(":platform-android"))
    implementation(project(":projection-application"))
    implementation(project(":projection-maintenance"))
    implementation(project(":projection-runtime"))
    implementation(project(":vehicle-domain"))
    implementation(libs.androidx.activity)
    implementation(libs.androidx.core)
    testImplementation(libs.junit)
    testImplementation("org.robolectric:robolectric:4.17")
}
