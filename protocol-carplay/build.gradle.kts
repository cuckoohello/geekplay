plugins {
    id("com.android.library")
}

android {
    namespace = "com.geekplay.protocol.carplay"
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
    implementation(project(":product-settings"))
    implementation(project(":projection-presentation-android"))
    implementation(project(":media-runtime"))
    implementation(project(":platform-android"))
    implementation(project(":projection-application"))
    implementation(project(":projection-model"))
    implementation(project(":projection-recovery"))
    implementation(project(":projection-runtime"))
    implementation(project(":transport-runtime"))
    implementation(project(":vehicle-domain"))
    implementation(libs.androidx.activity)
    implementation(libs.androidx.core)
    implementation(libs.androidx.media3.session)
    implementation(libs.bouncycastle)
    implementation(libs.jmdns)
    testImplementation(libs.junit)
    testImplementation("org.robolectric:robolectric:4.17")
}
