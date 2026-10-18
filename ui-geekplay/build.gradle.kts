plugins {
    id("com.android.library")
}

android {
    namespace = "com.geekplay.ui.geekplay"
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
    implementation(project(":ui-host"))
}
