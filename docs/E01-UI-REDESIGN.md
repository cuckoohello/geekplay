# E01 1920x720 UI redesign

## Scope

- Target: Geely E01 / GE13, Android 5.1 (API 22), 1920x720 landscape display.
- Settings use one three-column implementation. Each content/detail column scrolls independently
  when the available display is narrower; there is no legacy single-column settings page.
- Connected CarPlay remains full-screen. No persistent return rail is added.

## Information architecture

| Left category | Main content | Detail pane |
|---|---|---|
| CarPlay | Wired/wireless enablement, startup, location, steering-wheel Siri | Selected transport status and wireless network configuration |
| Display & instruments | UI scale, resolution, frame rate, codec, driving side, full-screen mode, HUD | Display and return-method summary |
| Audio | Navigation stream, ducking and test | Active audio summary |
| Advanced | Accessory identity, physical display calibration, system bars and decoder override | Custom icon, safe area and application lifecycle |
| Diagnostics | Language, permissions, debug logs, report and about | Version and session state |

The right-hand wireless detail pane owns the choice between:

- Head-unit hotspot (`WirelessHotspotMode.MANUAL`)
- Persistent Wi-Fi Direct group (`WirelessHotspotMode.WIFI_P2P`)

Credentials are shown only in this detail pane and remain redacted from diagnostic reports.

## Connection policy

| Wired enabled | Wireless enabled | Result |
|---|---|---|
| No | No | Do not start a controller; direct the user to Settings |
| Yes | No | Start or wait for wired CarPlay |
| No | Yes | Start wireless CarPlay when its configuration is complete |
| Yes | Yes | Prefer an attached USB iPhone; otherwise start wireless |

An active session is never preempted. The policy is evaluated again after a complete reconnect.
Wi-Fi Direct requires a Bluetooth address but does not require a previously stored SSID; the live
group SSID is inserted into iAP2 Identification after group creation.

## Vehicle integration switches

- `hud_enabled`, default `true`: controls creation of `EcarxHudBridge` for both transports.
- `steering_wheel_siri_enabled`, default `true`: controls whether the ordered GE13 voice-key
  broadcast is intercepted. When disabled, the broadcast is left for the OEM voice assistant.
- Standard `KEYCODE_BACK` returns from `CarPlayHostActivity` through `OnBackPressedDispatcher`.
- Three-finger swipe down remains the touch fallback for opening GkPlay Settings.

## Connection states

- Connecting: four product stages — device, network, authentication, and CarPlay start.
- Waiting for a device is not presented as a failure.
- Recoverable failures show a retry action and retain the last reached stage.
- The connection panel remains visible until a screen stream is active.
- Connected: the connection panel is removed and CarPlay uses the full available display.

## Validation

- `CarPlayTransportPolicyTest`: all enablement combinations and wired priority.
- `CarPlayFeaturePersistenceTest`: defaults and independent persistence.
- `GeelyVrKeyRoutingTest`: disabled Siri routing falls through to the OEM receiver.
- `GkPlayWideSettingsLayoutTest`: renders at 1920x720, verifies three columns and all visible
  settings categories, including every setting migrated from the removed Host settings page.
- Build gate:
  `./gradlew :shared:testDebugUnitTest :common:testDebugUnitTest :mobile:assembleDebug`
- Full lint:
  `./gradlew lint`

Robolectric can validate hierarchy and geometry but does not rasterize this programmatic Android UI
reliably in the current environment. Pixel-level approval therefore requires a head-unit screenshot.

## Android 5.1 compatibility

- NMEA UTC timestamps use `java.util.Calendar`, not the API 26 `java.time` classes.
- Android system services use the string-keyed API available before API 23.
- Wi-Fi Direct reads `WifiP2pGroup.frequency` only on API 29 and newer.
- Android 13's `NEARBY_WIFI_DEVICES` permission is declared and checked without changing the
  Android 5.1 path, which continues to use the legacy Wi-Fi permissions.
- Media format diagnostics use the stable string keys `stride` and `slice-height`, avoiding
  references to API 23 constants on API 21/22.

## Rollback

Revert the UI implementation commit. Preference additions are backward-compatible; older versions
ignore the new keys. No vehicle firmware, gocsdk binary, MFi asset, hotspot credential, or pairing
record is modified by this change.
