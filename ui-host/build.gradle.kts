plugins {
    id("com.android.library")
}

android {
    namespace = "com.geekplay.ui.host"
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
    api(project(":host-ui-model"))
    api(project(":projection-model"))
    api(project(":media-runtime"))
    implementation(project(":product-settings"))
    implementation(project(":vehicle-domain"))
    implementation(libs.androidx.core)
    testImplementation(project(":ui-geekplay"))
    testImplementation(project(":vehicle-profiles"))
    testImplementation(libs.junit)
    testImplementation("org.robolectric:robolectric:4.17")
}
