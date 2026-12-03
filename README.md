<div align="center">
  <img src="asset/geekplay.png" width="180" height="180" alt="GeekPlay icon" />
<h1><strong><font size="6">GeekPlay</font></strong></h1>
  <a href="README.md">English</a> | <a href="README.zh-CN.md">中文</a>
  <p>An Android head-unit projection receiver for CarPlay and CarLife.</p>
</div>

## Features

- CarPlay and generic CarLife hosts for Android head units, including USB,
  Wi-Fi Direct, and passive hotspot CarLife connections.
- GeekPlay appearance follows the system or can be set to light or dark;
  GeekPlay is the default.
- English and Simplified Chinese user interfaces.
- Local software MFi authentication using an offline credential pair bundled at build time.
- Wired and wireless CarPlay connections.
- Voice, navigation, and music multi-channel audio output mapped to the
  corresponding Android channels.
- Landscape/portrait changes and other Activity resizing perform a bounded
  CarPlay/AirPlay reconnect to negotiate the exact rectangular resolution; square canvases are
  not used. The
  UI reports reconnect progress and restores video, audio, and touch after the
  new session becomes active.
- Vehicle head-unit location reporting.
- Shared CarPlay/CarLife location reporting; CarLife collects GPS only while requested by the phone.
- CarLife day/night synchronization on session establishment and effective theme changes.
- Learnable Android steering-wheel key mappings for media and voice-assistant commands.
- E01/GKUI one-click GOC repair and original-firmware restore behind exact-profile, live-root and
  fixed-payload-hash gates.
- Foreground-service process priority and notification controls while projection is active.
- Android 5.0+ support (API 21; includes Android 5.1/API 22).

## Usage

1. Select CarPlay or CarLife on the home screen.
2. Choose the connection method on the home screen:
   - For wireless CarPlay, pair the iPhone over Bluetooth, select it, and then
     choose `Connect selected device`.
   - For CarLife Wi-Fi Direct, select a discovered paired or remembered
     Android phone, and then choose `Connect selected device`.
   - For CarLife hotspot, choose `Start hotspot and wait`, connect the Android
     phone to that network, and start CarLife from the phone. This is a passive
     connection and does not use a selected-device target.
   - For USB, attach an unlocked phone; USB routing starts from the attach event.
3. Before a projection video stream starts, use the Settings button. You can
   also swipe down with three fingers to open Settings.
4. Make sure all settings are configured as desired.
   For CarPlay only, `Additional settings gestures` enables another entry gesture:
   start with one finger in the upper quarter of the left eighth of the screen,
   slide down along that strip, and lift in the lower quarter.
5. Grant transport permissions when starting a connection. Optional microphone and
   notification controls can be enabled separately in Settings.

## Desktop Widget

Add **GeekPlay projection** from the launcher's widget picker. The first version follows the
E01's native 1x2 card style and shows the current connection summary, with Open/Return and
Cancel/Disconnect actions when available. Phone selection, permissions and connection setup
remain in the app; disconnecting projection does not toggle the vehicle hotspot or Bluetooth.

The widget uses standard Android AppWidget APIs and does not replace or modify the launcher.
Availability in an OEM launcher's widget picker must be checked on the actual head unit.

## Current progress

It works 👍. It has been tested on car head units and phones. If you encounter
an incompatible car head unit, please open an issue and attach the matching log:
`/sdcard/Android/data/com.geekplay/files/logs/carplay.log` or
`/sdcard/Android/data/com.geekplay/files/logs/carlife.log`.

## Bundled offline MFI assets

Deployment builds provide a DER PKCS#7 certificate and its matching,
unencrypted DER PKCS#8 private key at
`assets/offline-mfi/certificate.p7b` and
`assets/offline-mfi/identity.pk8`. The app has no runtime credential picker.

Place or link the files at
`app/src/main/assets/offline-mfi/certificate.p7b` and
`app/src/main/assets/offline-mfi/identity.pk8`. The directory is ignored by
Git, and credential files and deployment-local packaging tools must remain
outside version control.

Every APK build runs `:app:verifyBundledMfiAssets` and fails before packaging
when either asset is missing, unreadable, or empty.
Verify the local setup with:

```bash
./gradlew :app:verifyBundledMfiAssets
git status --short --ignored app/src/main/assets/offline-mfi
```

The second command must report the directory as ignored (`!!`).

## Project structure

See [Projection architecture](docs/architecture.md) for the implemented protocol, vehicle and UI
extension boundaries, connection semantics, and acceptance criteria. Use the
[head-unit integration guide](docs/head-unit-integration.md) when adding a model or platform. Current upstream xcertplay
and DiPlay changes are reviewed selectively: protocol fixes and evidence-gated platform facts are
ported, while web/cluster/HUD code and UI rewrites are not copied into the product.

| Path | Purpose |
| --- | --- |
| `app/` | Android composition root: host lifecycle, explicit catalogs, resources, manifests, and packaging. |
| `product-settings/` | Current-schema product settings, defaults, validation, and normalization. |
| `host-ui-model/` | Android-free host state, connection commands, and Save/Cancel transaction. |
| `projection-presentation-android/` | Protocol-neutral Surface, pointer-frame and mounted-presentation ownership. |
| `media-runtime/` | Protocol-neutral buffering, codec parsing, metrics and media scheduling primitives. |
| `platform-android/` | Public Android audio, input, Wi-Fi P2P and hotspot adapters. |
| `platform-byd/` | BYD platform registration; the 2024 Tang DiLink 5 centre screen uses public Android adapters. |
| `platform-gkui/` | Evidence-gated Geely/GKUI network, vehicle-input, status and diagnostics adapters. |
| `platform-host/` | Protocol-neutral head-unit registration, effective-plan and composed-adapter contracts. |
| `projection-application/` | Protocol-neutral single-session, input, stop and recovery transaction orchestration. |
| `projection-model/` | Protocol-independent connection offers, explicit method catalog and start validation. |
| `projection-recovery/` | Protocol-neutral recovery state, confirmation and presentation contracts. |
| `projection-runtime/` | Protocol-independent single-session owner, runtime catalog, lifecycle contracts and exclusive-operation lease. |
| `protocol-carlife/` | Generic CarLife transport, protocol, session, and presentation implementation. |
| `protocol-carplay/` | Complete CarPlay vertical: typed settings, iAP2, AirPlay, MFi, Apple transport, runtime and recovery seam. |
| `protocol-carplay-ui/` | CarPlay-owned settings contribution rendered by either host UI. |
| `transport-runtime/` | Protocol-neutral bounded blocking byte-stream contract shared by protocol and platform adapters. |
| `ui-host/` | Shared Android host/settings renderer and responsive components. |
| `ui-geekplay/` | GeekPlay screens, palette and layout. |
| `vehicle-domain/` | Proven protocol-independent display geometry and other shared vehicle semantics. |
| `vehicle-profiles/` | Shipped vehicle capability declarations, calibration, and exact Android build matches. |
| `buildSrc/` | Tested build-only verifier for bundled MFi certificate/key integrity; it is not packaged in the APK. |

## Requirements

- JDK 17 or newer to launch Gradle. The daemon resolves Java 25 through the
  Gradle toolchain.
- Android SDK Platform 37.
- Android 5.0 (API 21) or newer, including Android 5.1 (API 22).
  Wi-Fi P2P uses system-selected credentials and band on API 21-28, and retains custom
  certificate-derived 5 GHz credentials on API 29 or newer. LocalOnlyHotspot is available on
  API 26 or newer; manual hotspot mode is available on all supported Android versions after the
  hotspot is enabled in system settings.

## Build

On Windows PowerShell:

```powershell
$env:JAVA_HOME = "C:\Program Files\Android\Android Studio\jbr"
.\gradlew.bat test lint assembleDebug verifyArchitectureBoundaries
```

On macOS or Linux:

```bash
./gradlew test lint assembleDebug verifyArchitectureBoundaries
```

APK packaging is a deployment build. Before invoking `assembleDebug` or
`assembleRelease`, place the deployment credentials at:

- `app/src/main/assets/offline-mfi/certificate.p7b`
- `app/src/main/assets/offline-mfi/identity.pk8`

The packaging task parses both files and verifies that the private key matches
exactly one certificate. These paths are ignored by Git, but the unencrypted
private key is copied verbatim into the APK and can be extracted by every APK
recipient. Only use a credential explicitly authorized for distribution or
testing. If the key must remain secret, do not use this bundled local backend
for a distributable build; use hardware-backed or remote signing instead.

```bash
./gradlew :app:assembleDebug
```

A release build additionally requires a signing keystore and all four signing
environment variables:

- `ANDROID_KEYSTORE_PATH`: absolute path to the keystore.
- `ANDROID_KEYSTORE_PASSWORD`: keystore password.
- `ANDROID_KEY_ALIAS`: signing-key alias.
- `ANDROID_KEY_PASSWORD`: signing-key password.

On macOS or Linux:

```bash
ANDROID_KEYSTORE_PATH=/absolute/path/to/release.jks \
ANDROID_KEYSTORE_PASSWORD='keystore-password' \
ANDROID_KEY_ALIAS='release-key' \
ANDROID_KEY_PASSWORD='key-password' \
./gradlew :app:assembleRelease
```

On Windows PowerShell:

```powershell
$env:ANDROID_KEYSTORE_PATH = "C:\absolute\path\to\release.jks"
$env:ANDROID_KEYSTORE_PASSWORD = "keystore-password"
$env:ANDROID_KEY_ALIAS = "release-key"
$env:ANDROID_KEY_PASSWORD = "key-password"
.\gradlew.bat :app:assembleRelease
```

Keep the keystore and all passwords outside version control.

## License

Licensed under the [GNU General Public License v3.0](LICENSE).
Third-party projects, protocol references and runtime libraries are credited in
[THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md).
