plugins {
    alias(libs.plugins.android.application)
}

// Optional local-only input. CI and ordinary source builds contain no accessory identity.
val localAuthenticationAssets = providers.environmentVariable("GEEKPLAY_AUTH_ASSETS_DIR")
    .orNull?.let { file(it).canonicalFile }

android {
    namespace = "com.shilapi.xcertplay"
    compileSdk {
        version = release(37)
    }

    defaultConfig {
        applicationId = "com.shihab.geekplay"
        minSdk = 21
        targetSdk = 37
        versionCode = 10
        versionName = "0.1.0"

    }


    localAuthenticationAssets?.let { sourceSets.getByName("main").assets.srcDir(it) }

    signingConfigs {
        create("release") {
            storeFile = file(
                providers.environmentVariable("ANDROID_KEYSTORE_PATH")
                    .getOrElse("missing-release-keystore.jks"),
            )
            storePassword = providers.environmentVariable("ANDROID_KEYSTORE_PASSWORD").getOrElse("")
            keyAlias = providers.environmentVariable("ANDROID_KEY_ALIAS").getOrElse("")
            keyPassword = providers.environmentVariable("ANDROID_KEY_PASSWORD").getOrElse("")
        }
    }

    buildTypes {
        release {
            optimization {
                enable = false
            }
            signingConfig = signingConfigs.getByName("release")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
}

// Rename APK outputs to geekplay-<versionName>-<featureTag>.apk so debug builds carrying
// local MFi assets can be identified without opening them.
val featureTag = "wireless-devices"
androidComponents {
    onVariants { variant ->
        variant.outputs.forEach { output ->
            output.outputFileName.set(
                "geekplay-${output.versionName.orNull ?: "0.0.0"}-$featureTag.apk"
            )
        }
    }
}

// Convenience mirror: copy the freshly assembled APK to the repository root so operators
// picking up the file do not need to remember the intermediate Gradle output path.
val repositoryRootApkMirrorDir = rootDir
val mirrorApkToRepositoryRoot by tasks.registering(Copy::class) {
    group = "build"
    description = "Copy the assembled APK to the repository root."
    val apkDir = layout.buildDirectory.dir("outputs/apk/debug")
    from(apkDir) {
        include("geekplay-*.apk")
    }
    into(repositoryRootApkMirrorDir)
    duplicatesStrategy = DuplicatesStrategy.INCLUDE
    dependsOn("packageDebug")
    mustRunAfter("createDebugApkListingFileRedirect")
}
tasks.matching { it.name == "assembleDebug" }.configureEach {
    finalizedBy(mirrorApkToRepositoryRoot)
}

dependencies {
    implementation(project(":common"))
    implementation(project(":shared"))
}

// No implicit import. Only the two explicitly selected local runtime assets are allowed.
val credentialAssets = files(android.sourceSets.flatMap { source ->
    source.assets.directories.map { directory ->
        fileTree(directory) {
            include("**/offline-mfi/**", "**/*.pk8", "**/*.p7b", "**/*.key",
                "**/*.pem", "**/*.p12", "**/*.pfx", "**/*.jks", "**/*.keystore")
        }
    }
})
val rejectBundledCredentials by tasks.registering {
    group = "verification"
    description = "Reject unexpected credential files in APK assets."
    val filesToCheck = credentialAssets
    val allowed = localAuthenticationAssets?.let { dir ->
        listOf("identity.pk8", "certificate.p7b").map { dir.resolve("offline-mfi/$it").canonicalFile }.toSet()
    } ?: emptySet()
    inputs.files(filesToCheck)
    doLast {
        check(allowed.all { it.isFile }) { "Explicit local authentication assets are incomplete" }
        val unexpected = filesToCheck.files.filter { it.canonicalFile !in allowed }
        check(unexpected.isEmpty()) { "Unexpected credential files in APK assets" }
    }
}
tasks.named("preBuild") { dependsOn(rejectBundledCredentials) }
