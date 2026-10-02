# E01 1920x720 UI redesign

## Scope

- Target: Geely E01 / GE13, Android 5.1 (API 22), 1920x720 landscape display.
- Settings use a two-pane implementation: task navigation on the left and one scrollable workspace
  on the right. There is no permanently reserved detail pane.
- Non-CarPlay screens use the system status bar instead of an app-owned header.
- Connected CarPlay remains full-screen. No persistent return rail is added.

## Information architecture

| Category | Contents |
|---|---|
| Connection | Wired/wireless enablement, automatic startup, selected transport and wireless network configuration |
| Driving | HUD, location sharing, driving side, steering-wheel Siri and key mappings |
| Display | UI scale, resolution, frame rate, codec, CarPlay system bars, physical calibration, safe area and icon |
| Sound | Navigation stream, music ducking, channel test and optional advanced mapping |
| System | Accessory identity, language, permissions, debug logs, report, version, session state and application lifecycle |

## Change matrix

| Area | Before | After | Reason | Impact |
|---|---|---|---|---|
| Navigation model | CarPlay, Display & instruments, Audio, Advanced, Diagnostics | Connection, Driving, Display, Sound, System | Match tasks drivers recognize instead of implementation layers | Common controls are easier to predict and find |
| Workspace | Permanent navigation, content and detail columns | Navigation plus one scrollable workspace | The detail pane was empty or repetitive outside connection setup | More room for controls and less visual fragmentation |
| Transport detail | Fixed right-hand pane | Inline under the selected wired/wireless route | Keep configuration next to the route being changed | Connection setup reads in one direction |
| System bars | App header plus hidden status bar | System status bar and no app header | Avoid duplicate chrome outside projection | More usable height with standard system affordances |

The connection workspace owns the choice between:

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

- `hud_enabled`, default `true`: controls creation of `AmapHudBroadcastBridge` for both transports.
- `steering_wheel_siri_enabled`, default `true`: controls whether the ordered GE13 voice-key
  broadcast is intercepted. When disabled, the broadcast is left for the OEM voice assistant.
- Standard `KEYCODE_BACK` returns from `CarPlayHostActivity` through `OnBackPressedDispatcher`.
- Three-finger swipe down remains the touch fallback for opening GeekPlay Settings.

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
- `GeekPlayWideSettingsLayoutTest`: renders at 1920x720, verifies two panes and all visible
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
