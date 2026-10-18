plugins {
    id("com.android.library")
}

android {
    namespace = "com.geekplay.application"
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
    implementation(project(":projection-model"))
    implementation(project(":projection-recovery"))
    implementation(project(":projection-runtime"))
    implementation(project(":vehicle-domain"))
    testImplementation(libs.junit)
}
