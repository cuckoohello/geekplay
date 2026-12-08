plugins {
    id("com.android.library")
}

android {
    namespace = "com.geekplay.platform.host"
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
    api(project(":platform-android"))
    api(project(":projection-maintenance"))
    api(project(":vehicle-domain"))
    testImplementation(libs.junit)
    testImplementation("org.robolectric:robolectric:4.17")
}
