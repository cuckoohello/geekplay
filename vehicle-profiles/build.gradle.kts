import com.geekplay.buildlogic.GenerateHeadUnitProfilesTask

plugins {
    id("com.android.library")
}

val generateHeadUnitProfiles by tasks.registering(GenerateHeadUnitProfilesTask::class) {
    schemaFile.set(layout.projectDirectory.file("head-unit-profiles.json"))
    packageName.set("com.geekplay.vehicle.profiles")
    objectName.set("GeneratedHeadUnitProfileIndex")
    outputDirectory.set(layout.buildDirectory.dir("generated/source/headUnitProfiles"))
}

android {
    namespace = "com.geekplay.vehicle.profiles"
    compileSdk = 37

    defaultConfig {
        minSdk = 21
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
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
    implementation(project(":platform-host"))
    implementation(project(":vehicle-domain"))
    testImplementation(libs.junit)
}
