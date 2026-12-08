plugins {
    id("com.android.library")
}

android {
    namespace = "com.geekplay.maintenance"
    compileSdk = 37

    defaultConfig {
        minSdk = 21
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
}

dependencies {
    api(project(":projection-model"))
    api(project(":transport-runtime"))
    testImplementation(libs.junit)
}
