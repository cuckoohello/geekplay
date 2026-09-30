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
5. Compare the output APK with the copy in the repository root.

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
- [ ] Head-unit page opens from System, returns correctly, refreshes without blocking UI.
- [ ] Android/API, device/build, USB, Bluetooth mode/evidence, Wi-Fi 5 GHz/P2P/hotspot,
      screen and connection-verification limits are shown.
- [ ] Missing permission/service/API produces an explicit unavailable/unknown result.
- [ ] Export includes the diagnostic snapshot without credentials or phone identifiers.
- [ ] Both language resources and 1920×720 rendering are checked.
- [ ] Tests, lint, local MFi APK and root-directory copy are verified.

## Rollback

Revert the two feature commits in reverse order. No preferences are migrated or removed,
no remote configuration changes are required, and no system radio settings are changed.
Reinstall the previously built APK if a vehicle rollout needs to be undone.

## First-feature validation

235 tests passed (shared 160, common 75); mobile lint and local MFi APK assembly passed.
The seven added tests cover platform token boundaries, documented E01 recognition,
system-package trust, old preferences, UI restrictions, the Bluetooth broadcast path,
and direct controller rejection before MFi/transport work.

The combined lint/assemble command exposed the previous mirror task declaring the entire
repository as its output. Separate fix `8f455fc` declares one APK output and a dependency on
its package task. Root and Gradle output APKs match; packaged MFi bytes match the two
explicitly selected local files. Credentials remain ignored by Git.
