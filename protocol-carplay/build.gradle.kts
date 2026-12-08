plugins {
    id("com.android.library")
}

val jmdnsSource by configurations.creating {
    isTransitive = false
}
val prepareJmdns = tasks.register<com.geekplay.buildlogic.PrepareJmdnsTask>("prepareJmdns") {
    sourceJar.set(layout.file(providers.provider { jmdnsSource.singleFile }))
    outputJar.set(layout.buildDirectory.file("dependencies/jmdns-android.jar"))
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
    implementation(project(":projection-maintenance"))
    implementation(project(":projection-runtime"))
    implementation(project(":transport-runtime"))
    implementation(project(":vehicle-domain"))
    implementation(libs.androidx.activity)
    implementation(libs.androidx.core)
    implementation(libs.androidx.media3.session)
    implementation(libs.bouncycastle)
    jmdnsSource(libs.jmdns)
    implementation(files(prepareJmdns.flatMap { it.outputJar }))
    implementation("org.slf4j:slf4j-api:2.0.7")
    testImplementation(libs.junit)
    testImplementation("org.robolectric:robolectric:4.17")
}
