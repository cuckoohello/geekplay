import groovy.json.JsonSlurper
import java.security.MessageDigest

plugins {
    alias(libs.plugins.android.application)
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

abstract class VerifyReleaseNotes : DefaultTask() {
    @get:InputFile
    @get:PathSensitive(PathSensitivity.NONE)
    abstract val releaseNotes: RegularFileProperty

    @get:Input
    abstract val versionName: Property<String>

    @TaskAction
    fun verify() {
        val root = JsonSlurper().parse(releaseNotes.get().asFile) as? Map<*, *>
            ?: error("Release notes root must be a JSON object")
        check(root["schemaVersion"] == 1) { "Release notes schemaVersion must be 1" }
        val releases = root["releases"] as? List<*>
            ?: error("Release notes must contain a releases array")
        check(releases.isNotEmpty()) { "Release notes must contain at least one release" }
        val parsedReleases = releases.map { release ->
            release as? Map<*, *> ?: error("Each release-notes entry must be an object")
        }
        val versionNames = parsedReleases.map { release ->
            (release["versionName"] as? String)?.takeIf(String::isNotBlank)
                ?: error("Each release-notes entry must have a versionName")
        }
        check(versionNames.distinct().size == versionNames.size) {
            "Release notes must not contain duplicate versions"
        }
        parsedReleases.forEach { release ->
            val releaseVersion = release["versionName"]
            val notes = release["releaseNotes"] as? Map<*, *>
                ?: error("Release $releaseVersion must contain releaseNotes")
            listOf("en", "zh-CN").forEach { language ->
                check((notes[language] as? String)?.isNotBlank() == true) {
                    "Release notes for $releaseVersion are missing $language"
                }
            }
        }
        val current = parsedReleases.filter { it["versionName"] == versionName.get() }
        check(current.size == 1) {
            "Expected exactly one release-notes entry for ${versionName.get()}"
        }
    }
}

// Explicit input takes precedence; this workspace's ignored local directory is the default.
val defaultLocalAuthenticationAssets =
    rootProject.file(".private/auth-assets").canonicalFile
val localAuthenticationAssets = providers.environmentVariable("GEEKPLAY_AUTH_ASSETS_DIR")
    .orNull?.let { file(it).canonicalFile }
    ?: defaultLocalAuthenticationAssets.takeIf { it.isDirectory }
val giteeReleaseApiUrl =
    providers.environmentVariable("GEEKPLAY_GITEE_RELEASE_API_URL").getOrElse("")
val r2UpdateManifestUrl =
    providers.environmentVariable("GEEKPLAY_R2_UPDATE_MANIFEST_URL").getOrElse("")

android {
    namespace = "com.shilapi.xcertplay"
    compileSdk {
        version = release(37)
    }

    defaultConfig {
        applicationId = "com.shihab.geekplay"
        minSdk = 21
        targetSdk = 37
        versionCode = 107
        versionName = "0.2.97"
        manifestPlaceholders["geekplayGiteeReleaseApiUrl"] = giteeReleaseApiUrl
        manifestPlaceholders["geekplayR2UpdateManifestUrl"] = r2UpdateManifestUrl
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

androidComponents {
    onVariants { variant ->
        variant.outputs.forEach { output ->
            output.outputFileName.set(
                "geekplay-${output.versionName.orNull ?: "0.0.0"}.apk",
            )
        }
    }
}

dependencies {
    implementation(project(":common"))
    implementation(project(":shared"))
}

// No implicit import. Only the two explicitly selected local MFi identity files are allowed.
val credentialAssets = files(android.sourceSets.flatMap { source ->
    source.assets.directories.map { directory ->
        fileTree(directory) {
            include("**/offline-mfi/**", "**/*.pk8", "**/*.p7b", "**/*.key",
                "**/*.pem", "**/*.p12", "**/*.pfx", "**/*.jks", "**/*.keystore",
                "**/ccd.data")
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
    description = "Verify the exact E01 unified SPP service gocsdk payload."
    payload.set(layout.projectDirectory.file("src/main/assets/e01-goc/gocsdk-spp-unified-v3"))
    expectedSha256.set("ae95232d38356f335d86250b77a4f7728f4d73164ec3565226cf1b3a3e2a1bd9")
}
val releaseNotesAsset =
    rootProject.layout.projectDirectory.file("common/src/main/assets/geekplay-release-notes.json")
val verifyReleaseNotes by tasks.registering(VerifyReleaseNotes::class) {
    group = "verification"
    description = "Verify that the APK version has one complete embedded release-notes entry."
    releaseNotes.set(releaseNotesAsset)
    versionName.set(android.defaultConfig.versionName.orEmpty())
}
tasks.named("preBuild") {
    dependsOn(rejectBundledCredentials)
    dependsOn(verifyGocPayload)
    dependsOn(verifyReleaseNotes)
}
