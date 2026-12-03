plugins {
    id("com.android.library")
}

android {
    namespace = "com.geekplay.media.runtime"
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
    implementation(project(":vehicle-domain"))
    implementation(project(":platform-android"))
    implementation(libs.androidx.core)
    implementation(libs.androidx.media3.container)
    implementation(libs.androidx.media3.session)
    implementation(libs.concentus)
    testImplementation(libs.junit)
    testImplementation("org.robolectric:robolectric:4.17")
}
