plugins {
    id("com.android.library")
}

android {
    namespace = "com.geekplay.projection.model"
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
    testImplementation(libs.junit)
}
