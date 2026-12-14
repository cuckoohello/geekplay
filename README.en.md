<p align="center"><img src="asset/geekplay.png" width="96" height="96" alt="GeekPlay icon"></p>

# GeekPlay

[简体中文](README.md) · English

**GeekPlay is an open-source, multi-protocol projection framework for Android head units.** Drivers can install the APK to use CarPlay with an iPhone or CarLife with an Android phone. Developers can integrate a vehicle's audio system, steering-wheel buttons and head-up display (HUD) once and expose those capabilities to projection protocols through shared interfaces.

[Download on GitHub](https://github.com/cuckoohello/geekplay/releases) · [Download on Gitee](https://gitee.com/cuckoohello/geekplay-releases/releases) · [Install and connect](#install-and-connect) · [Product specifications (中文)](specs/README.md) · [Engineering and user guides](docs/README.md) · [Add a vehicle or protocol](#add-a-vehicle-or-protocol)

## How the framework works

The phone determines which projection protocol to use. The head unit determines which vehicle features are available. When starting a session, GeekPlay combines the selected protocol, the available vehicle capabilities and the user's settings into a plan for that connection.

| Component | Responsibility |
| --- | --- |
| Projection protocol | CarPlay and CarLife each implement device discovery, connection negotiation, session recovery and protocol-specific settings. Each registers its supported connection methods with the host. |
| Vehicle profile | JSON declares capabilities and defaults. A profile inherits from its manufacturer, platform and model down to a firmware variant. Android build properties identify the matching variant. |
| Platform adapter | Generic head units use public Android APIs. Platform modules implement vendor interfaces for features such as Bluetooth, navigation audio mixing and steering-wheel input. The host enables them according to the matched profile and the capabilities available at runtime. |
| Shared host | Both protocols use the same connection UI, settings, media output and diagnostics. The host coordinates startup, disconnection and protocol switching so one session owns the projection resources at a time. |

**Navigation audio on the Geely E01** illustrates how the pieces fit together. Its profile declares hardware mixing and defaults navigation to audio channel 10 with audio focus enabled. When the driver selects hardware ducking under **Sound → Navigation audio**, the GKUI adapter writes the vehicle's `NAVI_MIX_SWITCH` and reads it back to confirm the change. CarPlay and CarLife handle their own navigation audio and share the head unit's channel and focus settings. [E01 profile](vehicle-profiles/head-unit-profiles.json) · [Audio integration](docs/head-unit-integration.md#shared-audio-defaults-and-user-choices)

**The 2024 BYD Tang DiLink 5 centre screen** uses a smaller integration. Its catalog entry supplies a reference resolution, screen orientation, target frame rate and audio buffer defaults. It uses standard Android interfaces at runtime. The UI lays itself out using the actual window size, and the registered resolution provides a regression test case. Unmatched head units also start with standard Android capabilities. [Display integration](docs/head-unit-integration.md#display-registration-and-ui-regression)

## Install and connect

Download `geekplay-<version>.apk` from a release page and install it on a head unit running **Android 5.0 (API 21) or later**. Open GeekPlay, select the protocol on the home screen and grant the permissions requested for that connection method.

These screenshots show the Chinese interface of 0.9.15 on an Android 5.1 emulator. The home screen shows Bluetooth availability and USB connection instructions. [Portrait layout and display acceptance criteria (中文)](specs/ui-design.md#视觉基线与复测)

| Home screen with wireless and USB options | Landscape settings with categories, groups and options |
| --- | --- |
| <img src="specs/images/home-landscape-zh.png" width="420" alt="Home screen with Bluetooth unavailable and USB ready for attachment"> | <img src="specs/images/settings-landscape-zh.png" width="420" alt="Three-pane settings showing CarPlay options"> |

| Phone and protocol | USB cable | Wireless |
| --- | --- | --- |
| iPhone · CarPlay | Connect an unlocked iPhone with a data cable and follow the prompts on the phone. | Pair the iPhone with the head unit over Bluetooth, select it on the home screen and tap **Connect**. |
| Android phone · CarLife | Connect an unlocked phone with a data cable and follow the CarLife prompts. | For **Wi-Fi Direct**, select a discovered phone on the head unit and connect. For a **hotspot**, tap **Start hotspot and wait** on the head unit, join the network from the phone and start CarLife on the phone. |

For manual hotspot mode, enable the hotspot in the head unit's system settings first. Android 8.0 (API 26) and later can also offer a local-only hotspot. Available modes depend on the head unit.

**Everyday use.** A phone that has successfully connected over wireless CarPlay or CarLife Wi-Fi Direct can reconnect automatically. During projection, use the configured return arrow or three-finger downward swipe to open connection status. Tap **Disconnect** there to end the session. Use the system navigation bar to return to the vehicle home screen. [Wireless auto-connect](docs/wireless-auto-connect.md)

**Audio and driving controls.** Open **Settings → Sound** to preview audio channels or adjust navigation mixing. On supported vehicles, you can map steering-wheel buttons to media controls or the voice assistant, share the head unit's location with the phone, or send turn guidance to the vehicle HUD.

**Troubleshooting.** After a connection failure, tap **View diagnostics** for the stage that failed and the next action. You can also open the check from **Settings → System → Head-unit information** and export a redacted session log. When reporting a compatibility issue, include the vehicle model, head-unit software version, protocol and connection method. [Open an issue](https://github.com/cuckoohello/geekplay/issues) · [Problem reports](docs/diagnostic-reports.md) · [Usage statistics and opt-out](docs/usage-statistics.md)

## Add a vehicle or protocol

| Goal | Where to start | What to verify |
| --- | --- | --- |
| Add a model or firmware variant on an existing platform | If the platform already implements the required capabilities, add the build match, capabilities and defaults to the [vehicle catalog](vehicle-profiles/head-unit-profiles.json). | Run `./gradlew :vehicle-profiles:testDebugUnitTest`. Cover the target firmware and a neighbouring model that should match a different profile. |
| Add a head-unit platform | Implement the vehicle interfaces in a `platform-*` module, register the platform in the app and declare the models that use those capabilities in the vehicle catalog. | Verify the declared features on the vehicle, such as steering-wheel events, mixer readback, and hotspot startup and release. [Head-unit integration guide](docs/head-unit-integration.md) |
| Add a projection protocol | Implement its connection methods, launch plan and session. Register the protocol in the app and contribute its settings to the shared UI. | Exercise connection from the home screen, first-frame rendering, resource release on disconnect, and switching to another protocol. [Protocol integration](docs/architecture.md#protocol-integrations) |

The build validates the vehicle profile schema, inheritance and overlapping matches. The `verifyArchitectureBoundaries` task checks module dependencies so vendor implementations stay behind their platform interfaces. The architecture guide describes the modules and session lifecycle. [Projection architecture](docs/architecture.md)

## Build from source

Use the repository's Gradle Wrapper. The launcher requires JDK 17 or later, and the Gradle daemon uses Java 25. CI uses Android SDK Platform 37.0 and Build Tools 36.0.0.

```sh
./gradlew test lint verifyArchitectureBoundaries
```

**Packaging an APK also requires offline MFi credentials.** Place the DER PKCS#7 certificate in `app/src/main/assets/offline-mfi/certificate.p7b` and its matching unencrypted DER PKCS#8 private key in `app/src/main/assets/offline-mfi/identity.pk8`. Git ignores this directory. The packaging task validates the pair and includes both files verbatim in the APK. Anyone with the APK can extract the private key. Use credentials authorized for the intended build and distribution.

```sh
./gradlew :app:assembleDebug
```

On Windows PowerShell, run the same tasks with `.\gradlew.bat`. The debug APK is written to `app/build/outputs/apk/debug/app-debug.apk`. Release builds also require a signing keystore and its signing environment variables. [Signing and releases](docs/releasing.md) · [Software updates](docs/software-updates.md) · [Changelog](CHANGELOG.md)

## License and acknowledgements

GeekPlay is derived from xcertplay and is licensed under the [GNU GPL v3.0](LICENSE). See the third-party notices for project credits and dependency licenses. [Third-party notices](THIRD_PARTY_NOTICES.md)
