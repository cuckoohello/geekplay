# 0.2.17 dual Bluetooth backends — 2026-10-02

- Added session-stable wireless Bluetooth routing: GKUI system Bluetooth selects GOC, otherwise a standard Android adapter selects RFCOMM.
- Added bonded phone discovery, connected-device ordering, the iAP2 RFCOMM UUID, a 15-second connection timeout and a bounded close-aware byte stream.
- Required iAP2 link readiness before GOC compatibility validation can pass.
- Added Android 12+ Nearby devices permission handling and standard Bluetooth auto-connect broadcasts.
- Restricted ECARX HUD, E01 vehicle status and GOC firmware repair to the GKUI/GOC path.
- Preserved Android 5.1, the existing Wi-Fi/AirPlay/Type-130 handoff and local MFi packaging.

# Geely Android 5.1 wired branch

- Targeted the mobile APK at Geely Android 5.1+ head units (`minSdk 21`).
- Removed Android Auto, Android Automotive and unused Compose packaging.
- Added API 21-compatible USB, media, VPN, notification, location and pairing-code paths.
- Retained wired USB CarPlay and local software MFi authentication only.

# 0.1.0 release restored — 2026-09-25

- Rebuilt and signed the APK locally with explicitly supplied runtime authentication assets.
- Restored release downloads; no app behavior or version-code change from 0.1.0.
- Accessory identity remains in the APK only. No credential files enter Git or the source archive.
- Retained generated test identities and public-source credential checks.
- Source/CI builds omit runtime identity assets by default; local packaging requires an explicit external directory.

# Source reset — 2026-09-25

- Withdrew the 0.1.0 APK and removed its release tag.
- Reset the public branch after preserving restricted local incident records.
- Removed static synthetic test private keys; generate test identities at runtime.
- Removed automatic private-asset packaging and disabled the old release build script.
- Added a build guard rejecting credential asset files.
- Replaced the download site with a five-language suspension notice.

The APK was subsequently rebuilt and restored as described above. Existing copies cannot be recalled by a Git history reset.
