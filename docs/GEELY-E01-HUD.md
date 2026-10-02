# AMap-compatible HUD integration

## Scope and baseline

This integration was first validated on the Geely E01 / GE13 head unit and now emits the same
implicit AMap Auto broadcast on every Android platform when the HUD setting is enabled. It does not
modify the system partition, send raw CAN frames, or add an ECarX SDK dependency.

| Item | Value |
| --- | --- |
| GeekPlay branch | `feat/e01-wireless-on-7b3667c` |
| Baseline commit | `4eef78a4b3c12b08a9b890a25457d65f8449b2a5` |
| Maneuver mapping correction baseline | `39bfa900f2145983eb33d4d7bfb460874d969802` |
| Validated target | Geely E01, Android 5.1 / API 22 |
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

Road names in that historical probe log are sensitive runtime data. GeekPlay's new HUD logs never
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

The maneuver conversion is based on three independently verified vocabularies:

- Apple's `CPManeuverType` values `0..53` from the installed Xcode SDK
  `CarPlay.framework/Headers/CPManeuver.h:14-69`.
- AMap's legacy icon conversion in
  `/tmp/amap-auto-jadx/sources/com/autonavi/amapauto/jni/protocol/data/GuideInfoProtocolData.java:187-202`.
- E01's legacy `ICON` to instrument direction conversion in
  `/tmp/diplay-extraservice-full-jadx/sources/com/neusoft/extraservice/Rpc/AutoNaviRpc.java:790-852`.

The historical `com.ecarx.xui.adaptapi.diminteraction.NaviService` action no longer resolves on
this E01 firmware. Its installed `ecarx.naviservice.service.NaviService` uses a different action
and requires `ecarx.oem.permission.OPENAPI_NAVI_PERMISSION`, so GeekPlay must not use the old
Binder transport.

## Data flow

```text
iPhone iAP2 0x5201 / 0x5202
  -> RouteGuidanceState
  -> AmapNavigationInfo
  -> implicit AUTONAVI_STANDARD_BROADCAST_SEND
  -> every compatible Android broadcast receiver
  -> KEY_TYPE 10019 state 8 / KEY_TYPE 10001 / state 39 / state 9
  -> AutoNaviRpc.setHud_E01
  -> RPC 1886 / 1898
  -> instrument cluster / HUD
```

## Maneuver mapping

`RHT` means right-hand traffic and `LHT` means left-hand traffic.

| Apple maneuver type | AMap legacy `ICON` | Notes |
| --- | --- | --- |
| `0`, `11` | `1` | No turn or route start |
| `1`, `20` | `2` | Left turn, including left turn at the end of the current road |
| `2`, `21` | `3` | Right turn, including right turn at the end of the current road |
| `3` | `9` | Straight |
| `4`, `18`, `26` | RHT `8`, LHT `19` | Left or right U-turn |
| `5`, `8`, `9`, `15..17`, `51` | `20` | Lossy generic continue |
| `6`, `19` | RHT `11`, LHT `17` | Roundabout; type `19` loses its U-turn detail |
| `7` | RHT `12`, LHT `18` | Exit roundabout |
| `10`, `12`, `24`, `25`, `27` | `15` | Destination icon; E01 destination indication also requires state `39` |
| `13`, `22`, `49`, `52` | `4` | Left-front |
| `14`, `23`, `50`, `53` | `5` | Right-front |
| `28..46` | RHT `11`, LHT `17` | `ROUNG_ABOUT_NUM = appleType - 27` |
| `47` | `6` | Sharp left |
| `48` | `7` | Sharp right |

AMap legacy icon `10` means waypoint reached. Apple `CPManeuverType` has no waypoint-reached
value, so no Apple maneuver is mapped to icon `10`. E01 renders roundabout exits `1..10`
precisely; exits `11..19` retain the roundabout direction but degrade to the generic icon.

## Change matrix

| Node | Before | After | Reason | Impact |
| --- | --- | --- | --- | --- |
| Identification field `30` | Missing | Component `42`, name `RouteGuidance`, road limits `64`, capacity `8` | Makes the iPhone publish route guidance | Adds only the declared iAP2 navigation capability |
| `0x5200` body | Empty | Component `42`, current-road and destination-road flags | Selects the declared display component and text fields | Enables `0x5201` / `0x5202` content |
| Incoming control frames | Discarded | Route frames queued to `RouteGuidanceState` | Existing control loop never consumed navigation | Other message IDs remain untouched |
| HUD output | Unresolvable historical Binder action | Implicit `AUTONAVI_STANDARD_BROADCAST_SEND` | Matches AMap Auto 9.1 sender behavior | No vendor JAR, fixed package, or receiver class |
| Maneuver icon mapping | Apple values treated as approximate AMap icon IDs | Explicit Apple `0..53` to AMap legacy icon table | The vocabularies have different numbering and semantics | Fixes left/right, straight, U-turn, roundabout, sharp-turn, and highway guidance |
| Roundabout exit ordinal | Only Apple exits `1..10` forwarded | Apple exits `1..19` forwarded | Apple defines nineteen exit values | E01 renders `1..10` exactly and degrades `11..19` safely |
| AMap waypoint icon `10` | Incorrectly used for an LHT U-turn | Not emitted by maneuver mapping | Apple has no waypoint-reached maneuver type | LHT U-turn now uses AMap right-U-turn icon `19` |
| Route start/update | Binder start/update | `10019/8`, then `10001` with AMap fields | Receiver requires AMap-compatible lifecycle | HUD shows turn, distance, road, and ETA |
| Route arrival | iAP2 state `2` collapsed into generic clear | Dedicated `ARRIVED`, then `10019/39` with a five-second hold | E01 enables its destination indication only for state `39` | Arrival remains visible instead of being immediately cleared |
| Route end / disconnect | Binder stop | `10019/9` | Prevents stale guidance | Clear is best effort and cannot break CarPlay |
| Non-E01 device | HUD disabled by GKUI identity gate | Same implicit broadcast when the HUD switch is enabled | Compatibility depends on protocol support, not platform identity | Unsupported systems silently ignore it |

## Runtime behavior

- The bridge never blocks the iAP2 control loop; all parsing and broadcast work uses one worker.
- The first valid route sends `KEY_TYPE=10019, EXTRA_STATE=8`, then `KEY_TYPE=10001`.
- Updates carry AMap icon, next-road name, next-turn distance, remaining distance, and remaining time.
- iAP2 route state `2` sends `KEY_TYPE=10019, EXTRA_STATE=39` once and holds the destination
  indication for five seconds. Repeated state `2` updates do not extend the hold.
- Route state `0` cannot clear an active arrival hold. Disconnect and explicit teardown still clear
  immediately; a new route clears state `39` with state `9` before sending a fresh state `8`.
- Route end sends `KEY_TYPE=10019, EXTRA_STATE=9`.
- A route is hidden after a three-second empty maneuver list or 30 seconds without a route update.
- Broadcast failures are logged by type only and do not fail CarPlay; no matching receiver is a
  normal silent no-op.
- Unknown Apple maneuver types use neutral AMap icon `1` instead of inventing an arrow.
- Destination maneuver icon `15` does not trigger arrival by itself; route state `2` is the
  authoritative arrival signal.

## Build verification

```sh
ANDROID_HOME="$HOME/Library/Android/sdk" \
ANDROID_SDK_ROOT="$HOME/Library/Android/sdk" \
GEEKPLAY_AUTH_ASSETS_DIR="$PWD/.private/auth-assets" \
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

1. Clear logcat and start GeekPlay.
2. Connect the iPhone and wait for `STEP iap2/wired`.
3. Start a route in Apple Maps.
4. Drive or simulate straight, left, right, U-turn, and roundabout guidance where practical.
5. End navigation, disconnect the iPhone, and reconnect once.

- [ ] GeekPlay logs `HUD guidance broadcast started`.
- [ ] The HUD arrow matches each tested maneuver.
- [ ] The next-turn distance decreases without implausible jumps.
- [ ] The displayed next road changes at the same maneuver boundary as CarPlay.
- [ ] Remaining route distance and time are plausible.
- [ ] Arrival shows the destination indication for at least five seconds.
- [ ] Arrival does not flicker off when route state `0` immediately follows route state `2`.
- [ ] Starting a new route after arrival clears the destination indication before new guidance.
- [ ] Ending navigation clears the HUD within three seconds.
- [ ] Disconnecting CarPlay clears the HUD.
- [ ] Reconnecting starts fresh guidance without retaining the previous road.
- [ ] GeekPlay logs contain no road names.
- [ ] Music, navigation audio, touch, video, and media keys still work.

### Failure isolation

- [ ] On a device without a compatible receiver, no HUD appears and no exception is raised.
- [ ] CarPlay still authenticates, starts video/audio, and accepts input.
- [ ] A compatible receiver restart does not require restarting GeekPlay.

## Rollback

Preferred rollback after this change is committed:

```sh
git revert <hud-commit>
```

Vehicle rollback:

```sh
adb shell am force-stop com.shihab.geekplay
adb install -r <previous-mobile-debug.apk>
```

No system file, ECarX package, AMap setting, or vehicle configuration is modified.
