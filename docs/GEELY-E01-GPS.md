# Geely E01 GPS and CarPlay location

## Scope and baseline

This change fixes the E01 GPS status and iAP2 LocationInformation path. It does not change a
system property, TCC value, vendor package, location-provider setting, or firmware file.

| Item | Value |
| --- | --- |
| Repository | `/Users/bytedance/Projects/WirelessDiPlay` |
| Branch | `feat/android-5.1-wired-carplay` |
| Baseline commit | `94b2dfd215630a4d66b25b1f86cd0468b74ac674` |
| Target | Geely E01 / GE13, Android 5.1 / API 22 |
| Runtime permission | `android.permission.ACCESS_FINE_LOCATION` |
| Android sources | `GPS_PROVIDER`, raw NMEA, then network fallback |
| iAP2 messages | phone `0xFFFA`/`0xFFFC`; accessory `0xFFFB` |

## Evidence and data flow

GE13 sends raw receiver NMEA through Android's location framework independently of AMap. AMap
also applies a configurable `gpsTimeOffset` before using GPS callback timestamps, which proves
that `Location.time` is not a reliable freshness clock on this platform. AMap's displayed address
may instead come from APS/network location or its persisted location cache, so an address alone
does not prove a live GPS fix.

```text
GE13 GPS HAL
  -> Android LocationManager
     -> GPS Location callback --------> validated GPS fix -> UI "fixed"
     -> legacy raw NMEA callback ------> validated GGA + RMC pair
     -> network Location callback -----> validated fallback fix

iPhone 0xFFFA
  -> AndroidCarPlayLocationProvider
  -> raw GPS NMEA > GPS > fused > network
  -> iAP2 0xFFFB once per second
```

No runtime log contains coordinates or NMEA payloads. `CarPlayLocation` logs only source changes:
`gps-nmea`, `gps`, `fused`, `network`, or `none`.

## Change matrix

| Node / field | Before | After | Reason | Impact |
| --- | --- | --- | --- | --- |
| GPS freshness | `System.currentTimeMillis() - Location.time` | Callback receipt `SystemClock.elapsedRealtime()` | GE13 GPS wall time can differ from Android wall time | A valid callback is no longer permanently classified stale |
| Last-known freshness | Android wall-clock timestamp | `Location.elapsedRealtimeNanos` | A cached sample needs a monotonic age | Stale cached fixes remain rejected |
| Coordinate validity | Constructor range checks only | Finite, in range, and not `(0,0)` | `(0,0)` is syntactically valid but not a usable vehicle fix | Invalid GPS/network data cannot reach the UI or iPhone |
| Accuracy validity | Any value | Missing allowed; present value must be finite and `> 0` | Zero/NaN/negative accuracy indicates unusable data | Invalid network data cannot replace a fix |
| Source selection | Newest `Location.time` wins | Fresh GPS wins; then fused; then network; receipt time breaks ties | A newer network callback must not override live receiver GPS | CarPlay follows the vehicle receiver while it is healthy |
| Raw NMEA | Rebuilt from `Location`, always `GGA quality=1` and `RMC=A` | Original checksum-valid active GGA/RMC pair | Rebuilding could claim a fix that the receiver did not have | iPhone receives the receiver's real fix quality and WGS84 data |
| Raw pair validation | None | Same UTC second, callback skew `<= 2 s`, coordinate delta `<= 0.01 deg` | Prevent cross-cycle sentence pairing | A coherent pair is sent or raw NMEA falls back safely |
| Raw NMEA freshness | None | Both sentences received within `3 s` | Old valid sentences must not be replayed | Stale raw NMEA cannot mask loss of fix |
| Explicit invalid raw fix | Old `Location` could still generate `quality=1/A` | Recent invalid GGA/RMC suppresses generated fallback for `3 s` | Receiver-declared no-fix must remain authoritative | No false active fix is sent while raw NMEA is reporting failure |
| Generated NMEA fallback | Always emits active fix | Requires the same valid coordinate/accuracy checks | Prevent false `quality=1` / `status=A` | Generated output exists only for a usable fallback fix |
| GPS loss | Old GPS candidate can remain cached | GPS candidate removed when the GPS snapshot loses its fix | Provider state should match CarPlay selection | Network can take over immediately after confirmed GPS loss |

## Validation rules

An Android fix is usable only when:

- latitude and longitude are finite and within WGS84 ranges;
- latitude and longitude are not both zero;
- accuracy is either absent or finite and greater than zero;
- its monotonic receipt age is at most 30 seconds.

A raw NMEA pair is usable only when:

- both checksums are valid;
- GGA fix quality is greater than zero;
- RMC status is `A`;
- both coordinates are valid and non-zero;
- GGA and RMC report the same UTC second;
- callbacks are no more than two seconds apart and both are no older than three seconds.

If a recent GGA/RMC input is invalid, GeekPlay sends no generated NMEA until that raw input has been
absent for three seconds. This prevents an older Android `Location` from overriding an explicit
receiver no-fix state.

## Build verification

```sh
./gradlew \
  :shared:testDebugUnitTest --rerun-tasks \
  :mobile:assembleDebug

shasum -a 256 mobile/build/outputs/apk/debug/mobile-debug.apk
```

The unit-test matrix must cover:

- [x] GPS wall clock at both `UTC-8 h` and `UTC+8 h` remains fresh by receipt time.
- [x] A fix expires after the monotonic 30-second limit.
- [x] `(0,0)` and non-positive accuracy are rejected.
- [x] Fresh GPS wins over a newer network callback.
- [x] Network becomes eligible after GPS expires.
- [x] Original valid GGA/RMC bytes are retained with CRLF framing.
- [x] Bad checksum, GGA quality `0`, RMC `V`, `(0,0)`, mixed UTC seconds, and stale pairs fail.

## E01 vehicle checklist

### Preflight

```sh
adb devices
adb shell getprop ro.product.model
adb shell getprop ro.product.name
adb shell dumpsys package com.shihab.geekplay | rg ACCESS_FINE_LOCATION
adb shell settings get secure location_providers_allowed
```

- [ ] The device state is `device`.
- [ ] Model is `E01`; product is `full_ge13_qj_2wk`.
- [ ] Precise-location permission is granted.
- [ ] GPS provider is enabled.
- [ ] The installed APK SHA-256 matches the build record.

### Runtime capture

```sh
adb logcat -c
adb logcat -v threadtime \
  CarPlayLocation:I GpsStatusMonitor:I '*:S' \
  > geekplay-gps-validation.log
```

1. Park outdoors with a clear sky view and start GeekPlay.
2. Wait for the GPS status to change from searching to fixed.
3. Connect the iPhone and start Apple Maps navigation.
4. Keep the session active for at least 60 seconds.
5. Move the vehicle far enough to distinguish live GPS from a cached address.
6. Temporarily obstruct or disable GPS, then restore it, without changing GeekPlay settings.

- [ ] A live GPS callback changes the UI to fixed despite any GPS/Android wall-clock offset.
- [ ] Displayed coordinates are plausible and never `0.000000, 0.000000`.
- [ ] Source changes to `gps-nmea` when valid raw GGA/RMC is available.
- [ ] `iap2 tx=0xfffb location-information` appears after phone `0xFFFA`.
- [ ] Apple Maps follows vehicle movement without jumping to a newer network fix.
- [ ] Loss of valid raw NMEA falls back to `gps`, then network only when GPS is unavailable/stale.
- [ ] Loss of all usable sources reports `none` and sends no fabricated active NMEA fix.
- [ ] Restoring GPS returns the UI to fixed and source to `gps-nmea` or `gps`.
- [ ] No log line contains coordinates, road names, or raw NMEA sentences.

## Rollback

Preferred rollback after the change is committed:

```sh
git revert <gps-fix-commit>
```

Vehicle rollback:

```sh
adb shell am force-stop com.shihab.geekplay
adb install -r <previous-mobile-debug.apk>
```

No GE13 system file or configuration needs restoration.
