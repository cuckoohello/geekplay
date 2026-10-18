plugins {
    id("com.android.library")
}

android {
    namespace = "com.geekplay.projection.runtime"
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
    api(project(":vehicle-domain"))
    testImplementation(libs.junit)
}
