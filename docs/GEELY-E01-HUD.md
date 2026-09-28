# Geely E01 HUD integration

## Scope and baseline

This change adds automatic CarPlay route-guidance output for the Geely E01 / GE13 head unit.
It does not add a setting, modify the system partition, send raw CAN frames, or add an ECarX SDK
dependency.

| Item | Value |
| --- | --- |
| DiPlay branch | `feat/android-5.1-wired-carplay` |
| Baseline commit | `4eef78a4b3c12b08a9b890a25457d65f8449b2a5` |
| Target | Geely E01, Android 5.1 / API 22 |
| AMap sample | `Auto_9.1.0.600087_release_signed.apk` |
| AMap SHA-256 | `2418635818cd3e3294cfaa66a1fcb2d94d3a903dee81956e399a960e67f07d9f` |

## Evidence

### Vehicle evidence

The prior E01 probe captured AMap's real navigation output:

- `/Users/bytedance/Projects/xcertplay/api17probe/xcertplay-api17-probe.log:75-84`
  proves AMap `9.1.0.600087`, three static receivers for
  `AUTONAVI_STANDARD_BROADCAST_SEND`, and no component permission on AMap's three exported
  protocol services.
- The same log at lines `149-155` records real `KEY_TYPE=10001` frames with
  `ICON=3`, `SEG_REMAIN_DIS=97`, `ROUTE_REMAIN_DIS=1966`, and
  `ROUTE_REMAIN_TIME=458`.
- `/Users/bytedance/Projects/xcertplay/docs/evidence/e01-runtime-2026-09-23.md:29-47`
  records the E01 / GE13QJ / Android 5.1 runtime identity.
- The 2026-09-28 E01 synthetic probe sent `KEY_TYPE=10019, EXTRA_STATE=8`, followed by
  `KEY_TYPE=10001`, then `KEY_TYPE=10019, EXTRA_STATE=9` to the explicit Extraservice receiver.
  The vehicle-side observation confirmed that the HUD displayed and cleared.

Road names in that historical probe log are sensitive runtime data. DiPlay's new HUD logs never
include road names.

### Firmware evidence

The installed E01 firmware contains the usable production path:

1. `/system/app/Extraservice/Extraservice.apk` exports
   `com.neusoft.extraservice.receiver.AutoNaviReceiver` for
   `AUTONAVI_STANDARD_BROADCAST_SEND`, with no component permission.
2. `AutoNaviReceiver` reads `KEY_TYPE=10001` and forwards `ICON`, turn distance, road name,
   remaining distance, and remaining time to `AutoNaviRpc.setHud_E01` in
   `/tmp/diplay-extraservice-full-jadx/sources/com/neusoft/extraservice/receiver/AutoNaviReceiver.java:12-75`.
3. `AutoNaviRpc.setHud_E01` converts the broadcast model into the E01 HUD RPC messages in
   `/tmp/diplay-extraservice-full-jadx/sources/com/neusoft/extraservice/Rpc/AutoNaviRpc.java:950-999`.
4. The matching AMap sender emits this exact field vocabulary in
   `/tmp/amap-auto-jadx/sources/defpackage/rx.java:31-113`.

The historical `com.ecarx.xui.adaptapi.diminteraction.NaviService` action no longer resolves on
this E01 firmware. Its installed `ecarx.naviservice.service.NaviService` uses a different action
and requires `ecarx.oem.permission.OPENAPI_NAVI_PERMISSION`, so DiPlay must not use the old
Binder transport.

## Data flow

```text
iPhone iAP2 0x5201 / 0x5202
  -> RouteGuidanceState
  -> AmapNavigationInfo
  -> explicit Extraservice AutoNaviReceiver
  -> KEY_TYPE 10019 state 8 / KEY_TYPE 10001 / KEY_TYPE 10019 state 9
  -> AutoNaviRpc.setHud_E01
  -> RPC 1886 / 1898
  -> instrument cluster / HUD
```

## Change matrix

| Node | Before | After | Reason | Impact |
| --- | --- | --- | --- | --- |
| Identification field `30` | Missing | Component `42`, name `RouteGuidance`, road limits `64`, capacity `8` | Makes the iPhone publish route guidance | Adds only the declared iAP2 navigation capability |
| `0x5200` body | Empty | Component `42`, current-road and destination-road flags | Selects the declared display component and text fields | Enables `0x5201` / `0x5202` content |
| Incoming control frames | Discarded | Route frames queued to `RouteGuidanceState` | Existing control loop never consumed navigation | Other message IDs remain untouched |
| E01 output | Unresolvable historical Binder action | Explicit `Extraservice.AutoNaviReceiver` broadcast | Actual E01 transport and fields are verified | No vendor JAR or signature-verification dependency |
| Route start/update | Binder start/update | `10019/8`, then `10001` with AMap fields | Receiver requires AMap-compatible lifecycle | HUD shows turn, distance, road, and ETA |
| Route end / disconnect | Binder stop | `10019/9` | Prevents stale guidance | Clear is best effort and cannot break CarPlay |
| Non-E01 device | No HUD | Receiver lookup fails closed | Preserve portability | CarPlay continues without HUD output |

## Runtime behavior

- The bridge never blocks the iAP2 control loop; all parsing and broadcast work uses one worker.
- The first valid route sends `KEY_TYPE=10019, EXTRA_STATE=8`, then `KEY_TYPE=10001`.
- Updates carry AMap icon, next-road name, next-turn distance, remaining distance, and remaining time.
- Route end sends `KEY_TYPE=10019, EXTRA_STATE=9`.
- A route is hidden after a three-second empty maneuver list or 30 seconds without a route update.
- Receiver resolution or broadcast failures are logged by type only and do not fail CarPlay.
- Unknown Apple maneuver types use neutral AMap icon `1` instead of inventing an arrow.

## Build verification

```sh
ANDROID_HOME="$HOME/Library/Android/sdk" \
ANDROID_SDK_ROOT="$HOME/Library/Android/sdk" \
DIPLAY_AUTH_ASSETS_DIR="$PWD/.private/auth-assets" \
./gradlew \
  :shared:testDebugUnitTest \
  :common:testDebugUnitTest \
  :mobile:lintDebug \
  :mobile:assembleDebug
```

Also verify:

```sh
apkanalyzer manifest min-sdk mobile/build/outputs/apk/debug/mobile-debug.apk
unzip -l mobile/build/outputs/apk/debug/mobile-debug.apk | rg 'offline-mfi'
shasum -a 256 mobile/build/outputs/apk/debug/mobile-debug.apk
```

## Vehicle checklist

### Preflight

- [ ] `adb devices` shows the E01 as `device`.
- [ ] `adb shell getprop ro.product.model` returns `E01`.
- [ ] `adb shell getprop ro.product.name` returns `full_ge13_qj_2wk`.
- [ ] `adb shell dumpsys package com.neusoft.extraservice` shows
      `com.neusoft.extraservice.receiver.AutoNaviReceiver`.
- [ ] The APK SHA-256 matches the build record.

### Main path

1. Clear logcat and start DiPlay.
2. Connect the iPhone and wait for `STEP iap2/wired`.
3. Start a route in Apple Maps.
4. Drive or simulate straight, left, right, U-turn, and roundabout guidance where practical.
5. End navigation, disconnect the iPhone, and reconnect once.

- [ ] DiPlay logs `HUD broadcast receiver available`.
- [ ] DiPlay logs `HUD guidance broadcast started`.
- [ ] The HUD arrow matches each tested maneuver.
- [ ] The next-turn distance decreases without implausible jumps.
- [ ] The displayed next road changes at the same maneuver boundary as CarPlay.
- [ ] Remaining route distance and time are plausible.
- [ ] Ending navigation clears the HUD within three seconds.
- [ ] Disconnecting CarPlay clears the HUD.
- [ ] Reconnecting starts fresh guidance without retaining the previous road.
- [ ] DiPlay logs contain no road names.
- [ ] Music, navigation audio, touch, video, and media keys still work.

### Failure isolation

- [ ] On a device without the Extraservice receiver, the app logs `HUD broadcast receiver unavailable`.
- [ ] CarPlay still authenticates, starts video/audio, and accepts input.
- [ ] An Extraservice restart causes a clean no-HUD fallback without app crash.

## Rollback

Preferred rollback after this change is committed:

```sh
git revert <hud-commit>
```

Vehicle rollback:

```sh
adb shell am force-stop com.shilapi.xcertplay
adb install -r <previous-mobile-debug.apk>
```

No system file, ECarX package, AMap setting, or vehicle configuration is modified.
