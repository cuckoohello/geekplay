# Building GeekPlay

Requirements: JDK 25, Android SDK 37 and the included Gradle wrapper.

The generated mobile APK has `minSdk 21` for Android 5.1 head units. This branch builds the mobile
wired/wireless CarPlay application; Android Auto and Android Automotive targets are excluded.

## Source and CI builds

```sh
./gradlew :shared:testDebugUnitTest :common:testDebugUnitTest :mobile:lintDebug :mobile:assembleDebug
```

When `.private/auth-assets` is absent, the resulting source-only APK contains no accessory
identity. Standalone CarPlay then requires runtime authentication provisioning. Tests generate
synthetic identities at runtime; no test private-key files are tracked.

## Local authenticated packaging

Local builds automatically use the ignored `.private/auth-assets` directory when it exists.
`GEEKPLAY_AUTH_ASSETS_DIR` can override that default. The selected directory must contain exactly
the intended runtime files under `offline-mfi/identity.pk8` and
`offline-mfi/certificate.p7b`. Neither file belongs in Git. The build permits those two files only
from the selected directory and rejects unexpected credential containers elsewhere in APK assets.

Because the identity is bundled in the APK, every recipient can extract it.

## Release signing

Set `ANDROID_KEYSTORE_PATH`, `ANDROID_KEYSTORE_PASSWORD`, `ANDROID_KEY_ALIAS`, and `ANDROID_KEY_PASSWORD` locally for your Android signing key. Never commit these values or the keystore. Different signing keys cannot update an existing project-signed installation.

```sh
./gradlew :shared:testDebugUnitTest :common:testDebugUnitTest :mobile:lintRelease :mobile:assembleRelease
```

Output: `mobile/build/outputs/apk/release/mobile-release.apk`. The release APK deliberately contains the experimental identity described in the notices; it is extractable by recipients. The separate Android signing key is not included. The retired build-beta.py helper is not used; this Gradle workflow uses explicit environment inputs.

The public release source archive corresponds to the tagged source and excludes runtime identities, signing keys, local configuration and build output.
