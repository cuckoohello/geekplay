plugins {
    id("com.android.library")
}

android {
    namespace = "com.geekplay.protocol.carplay.ui"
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
    implementation(project(":media-runtime"))
    implementation(project(":projection-model"))
    implementation(project(":protocol-carplay"))
    implementation(project(":ui-host"))
    testImplementation(libs.junit)
    testImplementation("org.robolectric:robolectric:4.17")
}
