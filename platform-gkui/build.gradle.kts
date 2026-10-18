import com.geekplay.buildlogic.GenerateHeadUnitProfilesTask

plugins {
    id("com.android.library")
}

val generatedProfiles = layout.buildDirectory.dir("generated/source/headUnitProfiles")
val generateHeadUnitProfiles by tasks.registering(GenerateHeadUnitProfilesTask::class) {
    schemaFile.set(layout.projectDirectory.file("src/main/head-unit-profiles.json"))
    packageName.set("com.geekplay.platform.gkui")
    objectName.set("GeneratedGkuiHeadUnitProfileIndex")
    outputDirectory.set(generatedProfiles)
}

android {
    namespace = "com.geekplay.platform.gkui"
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

androidComponents {
    onVariants(selector().all()) { variant ->
        variant.sources.java?.addGeneratedSourceDirectory(
            generateHeadUnitProfiles,
            GenerateHeadUnitProfilesTask::outputDirectory,
        )
    }
}

dependencies {
    implementation(project(":transport-runtime"))
    implementation(project(":platform-android"))
    implementation(project(":platform-host"))
    implementation(project(":projection-recovery"))
    implementation(project(":vehicle-domain"))
    implementation(libs.androidx.core)
    testImplementation(libs.junit)
    testImplementation("org.robolectric:robolectric:4.17")
}
