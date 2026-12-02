plugins {
    id("com.android.library")
}

android {
    namespace = "com.geekplay.platform.byd"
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
    implementation(project(":platform-host"))
    implementation(project(":vehicle-domain"))
    testImplementation(project(":vehicle-profiles"))
    testImplementation(libs.junit)
}
