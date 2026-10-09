# GKUI wireless eligibility and head-unit diagnostics

Baseline: `0f38491`, branch `feat/e01-wireless-on-7b3667c`.

## Procedure

1. Introduce one shared GKUI detector; apply it to wireless preferences, the settings
   switch/candidate flow, the Bluetooth receiver and the controller before transport startup.
2. Verify known GKUI and unrecognized devices, including previously enabled preferences;
   commit this feature separately.
3. Add **Settings → System → Head-unit information** with a refresh action and include the
   same read-only snapshot in diagnostic exports. Commit this feature separately.
4. Run shared/common tests, mobile lint and a local MFi build:
   `GEEKPLAY_AUTH_ASSETS_DIR="$PWD/.private/auth-assets" ./gradlew :shared:testDebugUnitTest :common:testDebugUnitTest :mobile:lintDebug :mobile:assembleDebug`
5. Inspect the development APK only at `mobile/build/outputs/apk/debug/`; official release
   packaging and integrity metadata are produced later by GitHub Actions.

## Recognition evidence and boundaries

- An explicit `GKUI` token in Android's product, display/build ID or fingerprint identifies
  the platform. Arbitrary app names and the editable CarPlay manufacturer/model do not.
- Legacy E01 fallback: `Build.MODEL=E01`, `Build.DEVICE=GE13QJ`, and an enabled **system**
  `ecarx.bluetooth.service` package. The firmware's brand is `NEUSOFT` and manufacturer
  is `alps`, so a Geely manufacturer string alone is neither necessary nor sufficient.
- Evidence: local GE13 `firmware/system_extracted/build.prop` (model/device at lines 20/23,
  fingerprint at 40); repository `GEELY-E01-WIRELESS-CARPLAY-BLUETOOTH.zh-CN.md` §2–3;
  `EcarxConnectedIphoneLookup` uses the ECARX package for HFP/A2DP.
- Unrecognized systems stay closed for wireless; wired availability is unaffected.
- GKUI eligibility does not prove GOC SPP availability or successful CarPlay operation.
- Diagnostics must distinguish unsupported, inaccessible/unknown, and observed state.
  A missing standard Bluetooth adapter does not prove the vendor Bluetooth radio is absent.
  Wi-Fi 5 GHz capability does not prove 5 GHz hotspot availability.
- No automatic Root execution, radio toggles, active scans, SPP connection or pairing.
  The diagnostic snapshot contains no MFi material, hotspot password or phone address.

## Change matrix

| Area | Before | After | Reason / impact |
| --- | --- | --- | --- |
| Wireless eligibility | Any Android device may enable it | GKUI recognition required | Reject unsupported platforms at all launch paths |
| Saved `wireless_enabled` | Read without platform check | Effective value also requires GKUI; unsupported writes save false | Old backups cannot bypass eligibility |
| Wireless settings | Candidate/SSID flow on all devices | Unsupported explanation and disabled switch on other systems | Clear eligibility feedback |
| System navigation | No capability page | Dedicated head-unit information page | Central place for support investigations |
| Capability export | Basic Android/model metadata | Timestamped platform, USB, Bluetooth, Wi-Fi and display observations | Evidence can be compared across head units |

## Acceptance checklist

- [x] Explicit GKUI build token and documented E01/vendor combination are recognized.
- [x] Generic Geely/alps phones, E01 model alone, user-installed vendor lookalikes and
      missing evidence do not open wireless.
- [x] Old `wireless_enabled=true`, manual UI, auto-connect and direct controller startup
      cannot start wireless on an unrecognized platform.
- [x] Wired selection remains available on non-GKUI systems.
- [x] Head-unit page opens from System, returns correctly, refreshes without blocking UI.
- [x] Android/API, device/build, USB, Bluetooth mode/evidence, Wi-Fi 5 GHz/P2P/hotspot,
      screen and connection-verification limits are shown.
- [x] Missing permission/service/API produces an explicit unavailable/unknown result.
- [x] Export includes the diagnostic snapshot without credentials or phone identifiers.
- [x] Both language resources and 1920×720 rendering are checked.
- [x] Tests, lint and the Gradle-output local MFi APK are verified.

## Rollback

Revert the two feature commits in reverse order. No preferences are migrated or removed,
no remote configuration changes are required, and no system radio settings are changed.
Reinstall the previously built APK if a vehicle rollout needs to be undone.

## First-feature validation

235 tests passed (shared 160, common 75); mobile lint and local MFi APK assembly passed.
The seven added tests cover platform token boundaries, documented E01 recognition,
system-package trust, old preferences, UI restrictions, the Bluetooth broadcast path,
and direct controller rejection before MFi/transport work.

A historical lint/assemble run exposed a repository-root APK mirror task with an invalid output
declaration. That legacy mirror has since been removed; current builds keep APKs only in Gradle's
output directory. Packaged MFi bytes matched the two explicitly selected local files, and
credentials remained ignored by Git.

## Information-page fields and sources

All rows below are new observations; they do not persist settings or mutate the head unit.
The collector is `common/src/main/java/com/shilapi/xcertplay/HeadUnitDiagnostics.kt`.
`GeekPlayActivity` renders its snapshot and collects a fresh snapshot on report export.

| Fields | Before | After / source | Reason and interpretation |
| --- | --- | --- | --- |
| Platform | No unified view | `GkuiPlatform` evidence and wireless eligibility | Eligibility is separate from proven connectivity |
| Android / firmware | Basic export header | `Build.VERSION`, manufacturer, brand, model, device, product, board, hardware, build ID, fingerprint, ABIs | Compare firmware and device families; no serial number |
| USB | No capability summary | `FEATURE_USB_HOST`, current `UsbManager.deviceList`, VID/PID, interface class/subclass/protocol and permission | Diagnose enumeration and NCM candidates without opening a device |
| Bluetooth mode | No working-path summary | `init.svc.gocsdk`, `init.svc.mtkbt`, standard adapter state and visibility, `ro.btstack` | Running vendor daemon and enabled standard adapter are reported independently |
| GOC SPP | No passive evidence | `stat(/dev/socket/goc_spp)` type/mode/UID/GID; exact listening stream entry in `/proc/net/unix` | Missing, unreadable and observed are distinct; never connects |
| Wi-Fi | No capability summary | Wi-Fi state, `is5GHzBandSupported`, `FEATURE_WIFI_DIRECT`, reflected `getWifiApState`, saved hotspot band/channel | Negative API response says “support not reported”; 5 GHz station capability is not hotspot validation |
| Display | Separate display diagnostics | Current application pixel dimensions and density | Identifies the UI environment; negotiated CarPlay resolution remains in the existing report |

System properties and hidden hotspot APIs can be inaccessible on newer Android releases.
Unreadable fields display unknown; exception **types**, never exception messages, are shown.
The existing hotspot lookup returns unknown when legacy configuration is unavailable.
The new snapshot does not include SSID, passphrase, USB serial/name, Bluetooth addresses or
phone names. It cannot verify HFP/A2DP, SPP, iAP2, NCM or CarPlay end to end.

## Final validation — 2026-09-30

- Feature 1: `823986b` (`feat: restrict wireless CarPlay to identified GKUI head units`).
- Feature 2: `feat: add read-only head-unit capability diagnostics`.
- Full command in Procedure step 4 passed: **246 tests** (shared 160, common 86),
  zero failures/errors/skips; mobile lint has zero errors and three warnings in unchanged
  trust-manager dependency/manifest code.
- New feature-2 tests: eight collector tests plus three screen/export tests. Cases include
  active vendor/standard/both/unknown Bluetooth paths; exact SPP listener parsing;
  permission-denied/missing services; positive/negative 5 GHz reports; credential/phone
  identifier exclusion; API 23/28 behavior; asynchronous refresh, Back/sidebar navigation,
  both languages and actual diagnostic export integration.
- 64 information-page resource keys match across English and Simplified Chinese.
- Native Robolectric rendering at **1920×720** was visually inspected for both languages:
  `common/build/reports/head-unit-info-{zh,en}-{top,bluetooth,wifi,build}.png`.
  These are simulated head-unit observations, not vehicle screenshots.
- Historical development APK: `geekplay-0.1.0-wireless-devices.apk`, **7,580,286 bytes**.
  SHA-256: `5ccbd347f1bed5c0de13dfc2b37da9448467dc6357509a78390e1911991ae635`.
- Both packaged local MFi files were compared byte for byte with the explicitly selected
  local assets; no credential content was printed or added to Git.
- Coverage measurement skipped: no configured CI threshold or requested coverage target.
- No ADB device was attached. Actual E01 readings and wired/wireless CarPlay operation
  still require a physical test window.

### Lessons from verification

Use the application-context Wi-Fi manager in Robolectric fixtures, matching production:
locale-wrapped contexts can own a different shadow service. Preserve false and unknown as
distinct results, and describe negative vendor API reports without asserting absent hardware.
Keep generated APKs in Gradle output directories; repository-root APK mirrors are not part of the
current build or publication flow.
