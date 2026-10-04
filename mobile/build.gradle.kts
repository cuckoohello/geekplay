import java.security.MessageDigest

plugins {
    alias(libs.plugins.android.application)
}

abstract class MirrorApk : DefaultTask() {
    @get:InputFile
    @get:PathSensitive(PathSensitivity.NONE)
    abstract val sourceApk: RegularFileProperty

    @get:OutputFile
    abstract val destinationApk: RegularFileProperty

    @TaskAction
    fun mirror() {
        val destination = destinationApk.get().asFile
        check(!destination.exists()) {
            "Repository APK already exists: ${destination.name}. Increment versionName/versionCode."
        }
        sourceApk.get().asFile.copyTo(destination, overwrite = false)
    }
}

abstract class VerifyGocPayload : DefaultTask() {
    @get:InputFile
    @get:PathSensitive(PathSensitivity.NONE)
    abstract val payload: RegularFileProperty

    @get:Input
    abstract val expectedSha256: Property<String>

    @TaskAction
    fun verify() {
        val file = payload.get().asFile
        check(file.isFile) { "Missing E01 GOC payload: ${file.name}" }
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                digest.update(buffer, 0, count)
            }
        }
        val actualSha256 = digest.digest().joinToString("") {
            "%02x".format(it.toInt() and 0xff)
        }
        check(actualSha256 == expectedSha256.get()) {
            "Unexpected E01 GOC payload hash for ${file.name}: $actualSha256"
        }
    }
}

// Explicit input takes precedence; this workspace's ignored local directory is the default.
val defaultLocalAuthenticationAssets =
    rootProject.file(".private/auth-assets").canonicalFile
val localAuthenticationAssets = providers.environmentVariable("GEEKPLAY_AUTH_ASSETS_DIR")
    .orNull?.let { file(it).canonicalFile }
    ?: defaultLocalAuthenticationAssets.takeIf { it.isDirectory }
val defaultLocalIccoaRuntime =
    rootProject.file(".private/iccoa-runtime").canonicalFile
val localIccoaRuntime = providers.environmentVariable("GEEKPLAY_ICCOA_RUNTIME_DIR")
    .orNull?.let { file(it).canonicalFile }
    ?: defaultLocalIccoaRuntime.takeIf { it.isDirectory }

android {
    namespace = "com.shilapi.xcertplay"
    compileSdk {
        version = release(37)
    }

    defaultConfig {
        applicationId = "com.shihab.geekplay"
        minSdk = 21
        targetSdk = 37
        versionCode = 53
        versionName = "0.2.43"

    }


    localAuthenticationAssets?.let { sourceSets.getByName("main").assets.srcDir(it) }
    localIccoaRuntime?.let { sourceSets.getByName("main").jniLibs.srcDir(it.resolve("jniLibs")) }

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

// Update this tag for every published build so APK names identify the delivered change.
val releaseTag = "wired-iccoa-carlink"
androidComponents {
    onVariants { variant ->
        variant.outputs.forEach { output ->
            output.outputFileName.set(
                "geekplay-${output.versionName.orNull ?: "0.0.0"}-$releaseTag.apk"
            )
        }
        if (variant.name == "debug") {
            val apkName = variant.outputs.single().versionName.map {
                "geekplay-$it-$releaseTag.apk"
            }
            val mirrorApk = tasks.register<MirrorApk>("mirrorApkToRepositoryRoot") {
                group = "build"
                description = "Copy the assembled debug APK to the repository root."
                dependsOn("packageDebug")
                sourceApk.set(
                    variant.artifacts.get(com.android.build.api.artifact.SingleArtifact.APK)
                        .flatMap { directory -> apkName.map { directory.file(it) } },
                )
                destinationApk.set(rootProject.layout.projectDirectory.file(apkName))
            }
            tasks.matching { it.name == "assembleDebug" }.configureEach {
                dependsOn(mirrorApk)
            }
        }
    }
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

val verifyGocPayload by tasks.registering(VerifyGocPayload::class) {
    group = "verification"
    description = "Verify the exact E01 UUID128 v2 gocsdk payload."
    payload.set(layout.projectDirectory.file("src/main/assets/e01-goc/gocsdk-spp-uuid128-v2"))
    expectedSha256.set("e2b71f11ae17f701469f3b60982dbc7a273bcab947f18fd1979e43df6428c54c")
}
val verifyIccoaCertificate = localAuthenticationAssets
    ?.resolve("ccd.data")
    ?.takeIf { it.isFile }
    ?.let { certificate ->
        tasks.register<VerifyGocPayload>("verifyIccoaCertificate") {
            group = "verification"
            description = "Verify the local ICCOA sample vehicle certificate."
            payload.set(certificate)
            expectedSha256.set("90b0a1b0d4c7e471a86bf7c7098832071750673967efc650dbe6d5a381584665")
        }
    }
val verifyIccoaRuntime = localIccoaRuntime
    ?.resolve("jniLibs/arm64-v8a/libovmsink.so")
    ?.takeIf { it.isFile }
    ?.let { runtime ->
        tasks.register<VerifyGocPayload>("verifyIccoaRuntime") {
            group = "verification"
            description = "Verify the local ICCOA WFD sink runtime."
            payload.set(runtime)
            expectedSha256.set("0f2ca8ca7201f08a1f36f89e30b54331343f8e7e7ac76dd7463944f82b28996a")
        }
    }
tasks.named("preBuild") {
    dependsOn(rejectBundledCredentials)
    dependsOn(verifyGocPayload)
    verifyIccoaCertificate?.let { dependsOn(it) }
    verifyIccoaRuntime?.let { dependsOn(it) }
}
