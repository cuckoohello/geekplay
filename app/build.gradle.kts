import com.geekplay.buildlogic.VerifyBundledMfiAssetsTask

plugins {
    alias(libs.plugins.android.application)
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
        versionCode = 2003
        versionName = "0.9.2"

    }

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
            if (providers.environmentVariable("ANDROID_KEYSTORE_PATH").isPresent) {
                signingConfig = signingConfigs.getByName("release")
            }
        }
        release {
            optimization {
                enable = false
            }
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
    implementation(project(":projection-recovery"))
    implementation(project(":projection-runtime"))
    implementation(project(":protocol-carlife"))
    implementation(project(":protocol-carplay"))
    implementation(project(":protocol-carplay-ui"))
    implementation(project(":ui-geekplay"))
    implementation(project(":ui-host"))
    implementation(project(":vehicle-domain"))
    implementation(project(":vehicle-profiles"))
    implementation(libs.androidx.activity)
    implementation(libs.androidx.core)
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
