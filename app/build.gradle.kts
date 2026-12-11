import com.geekplay.buildlogic.VerifyBundledMfiAssetsTask
import java.net.URI

plugins {
    alias(libs.plugins.android.application)
}

val usageStatisticsUrl = providers.environmentVariable("GEEKPLAY_USAGE_STATISTICS_URL").getOrElse("").trim()
if (usageStatisticsUrl.isNotEmpty()) {
    val uri = URI.create(usageStatisticsUrl)
    require(uri.scheme == "https" && uri.host != null && uri.rawPath == "/v1/usage" &&
        uri.rawUserInfo == null && uri.rawQuery == null && uri.rawFragment == null) {
        "GEEKPLAY_USAGE_STATISTICS_URL must be an HTTPS URL ending in /v1/usage"
    }
}
val diagnosticReportUrl = providers.environmentVariable("GEEKPLAY_DIAGNOSTIC_REPORT_URL").getOrElse("").trim()
if (diagnosticReportUrl.isNotEmpty()) {
    val uri = URI.create(diagnosticReportUrl)
    require(uri.scheme == "https" && uri.host != null && uri.rawPath == "/v1/diagnostics" &&
        uri.rawUserInfo == null && uri.rawQuery == null && uri.rawFragment == null) {
        "GEEKPLAY_DIAGNOSTIC_REPORT_URL must be an HTTPS URL ending in /v1/diagnostics"
    }
}
val diagnosticTestPort = providers.environmentVariable("GEEKPLAY_DIAGNOSTIC_TEST_PORT").getOrNull()?.let { raw ->
    requireNotNull(raw.toIntOrNull()?.takeIf { it in 1024..65535 }) { "Invalid GEEKPLAY_DIAGNOSTIC_TEST_PORT" }
}

android {
    namespace = "com.geekplay"
    compileSdk {
        version = release(37)
    }

    defaultConfig {
        applicationId = "com.geekplay"
        minSdk = 21
        targetSdk = 37
        versionCode = 2011
        versionName = "0.9.10"
        buildConfigField("String", "USAGE_STATISTICS_URL", "\"$usageStatisticsUrl\"")
        buildConfigField("String", "DIAGNOSTIC_REPORT_URL", "\"$diagnosticReportUrl\"")
    }

    buildFeatures { buildConfig = true }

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
        debug {
            diagnosticTestPort?.let { port ->
                buildConfigField("String", "DIAGNOSTIC_REPORT_URL", "\"http://127.0.0.1:$port/v1/diagnostics\"")
            }
            if (providers.environmentVariable("ANDROID_KEYSTORE_PATH").isPresent) {
                signingConfig = signingConfigs.getByName("release")
            }
        }
        release {
            optimization {
                enable = true
            }
            isShrinkResources = false
            signingConfig = signingConfigs.getByName("release")
        }
    }
    packaging {
        resources {
            excludes += setOf(
                "org/bouncycastle/pqc/crypto/picnic/**",
                "org/bouncycastle/x509/CertPathReviewerMessages*.properties",
            )
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
        isCoreLibraryDesugaringEnabled = true
    }
    testOptions {
        unitTests.isIncludeAndroidResources = true
    }
}

dependencies {
    coreLibraryDesugaring(libs.desugar.jdk.libs)
    implementation(project(":product-settings"))
    implementation(project(":projection-presentation-android"))
    implementation(project(":media-runtime"))
    implementation(project(":platform-android"))
    implementation(project(":platform-byd"))
    implementation(project(":platform-gkui"))
    implementation(project(":platform-host"))
    implementation(project(":projection-application"))
    implementation(project(":projection-maintenance"))
    implementation(project(":projection-runtime"))
    implementation(project(":protocol-carlife"))
    implementation(project(":protocol-carlife-ui"))
    implementation(project(":protocol-carplay"))
    implementation(project(":protocol-carplay-ui"))
    implementation(project(":ui-geekplay"))
    implementation(project(":ui-host"))
    implementation(project(":vehicle-domain"))
    implementation(project(":vehicle-profiles"))
    implementation(libs.androidx.activity)
    implementation(libs.androidx.core)
    implementation(libs.zxing.core)
    testImplementation(libs.junit)
    testImplementation("org.robolectric:robolectric:4.17")
}

val bundledMfiCertificate =
    layout.projectDirectory.file("src/main/assets/offline-mfi/certificate.p7b")
val bundledMfiPrivateKey =
    layout.projectDirectory.file("src/main/assets/offline-mfi/identity.pk8")

val verifyBundledMfiAssets by tasks.registering(VerifyBundledMfiAssetsTask::class) {
    group = "verification"
    description = "Verifies the offline MFi credentials required by every APK."
    certificateFile.set(bundledMfiCertificate)
    privateKeyFile.set(bundledMfiPrivateKey)
}

tasks.configureEach {
    if (name == "packageDebug" || name == "packageRelease") {
        dependsOn(verifyBundledMfiAssets)
    }
}
