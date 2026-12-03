# Software updates

Software updates are shared by all vehicles and projection protocols. Open
Settings > System > Software update to check, download or install an update.
The home screen shows **Update** or **Install ready** beside Settings without
adding a banner or moving the connection controls. Projection screens do not
show an update reminder.

Automatic checks are enabled by default. They run when the app is foregrounded
on an idle home screen with a connected network, at most once per local calendar
day. Failed automatic checks do not display a popup or retry on every redraw.
Manual checks remain available when automatic checking is disabled. Checking
never downloads or installs an APK automatically.

The preference is `product.automatic_update_check_enabled` in the shared settings
document (schema version 10). It changes only update checks, not projection
resources or session restart behavior. Check timestamps belong to updater
runtime storage, not the product configuration.

## Update sources

GeekPlay retains the previous WirelessDiPlay endpoints and source order:

1. Gitee latest release:
   `https://gitee.com/api/v5/repos/cuckoohello/geekplay-releases/releases/latest`
2. Cloudflare R2 fallback manifest:
   `https://pub-3a716fcb07b84097b5d38cf6137cded1.r2.dev/geekplay/latest.json`

Gitee releases provide a `geekplay-X.Y.Z.json` attachment next to the APK. A
Gitee request or manifest failure falls back to R2. An unavailable Gitee APK can
fall back to the same immutable APK filename on R2. Both downloads undergo the
same validation.

The manifest schema remains version 1 and includes `packageName`, `versionCode`,
`versionName`, `minSdk`, `apkFile`, `sha256`, `sizeBytes`, `publishedAt`, and
localized `releaseNotes`. Only a higher `versionCode` is considered an update;
the display version is not used for ordering.

The release must match `com.geekplay`, require a supported Android version, and
be signed with the installed application's certificate. A feed for the previous
`com.shihab.geekplay` package is not a compatible update and is clearly reported
as such; it is not downloaded or installed. Publish matching release manifests
and APKs to both sources before relying on this update path. This feature does
not change either source's release configuration or publish an APK.

## Download and installation

Downloads are opt-in. The app verifies file size, SHA-256, package identity,
version and signing certificate, and verifies the downloaded file again before
opening the installer. An update cannot install over an active or pending
projection session, and the app never disconnects a session on the user's
behalf. On Android 8 and later, installation-source permission is requested only
when the user taps the installation action. Android then asks for installation
confirmation; there is no silent install or automatic restart.

The updater keeps download progress and verified-file state across settings
navigation and protocol/Activity changes within the running application. After
the application process ends, check the update again to download a fresh copy.
Automatic-check timestamps persist across process restarts.
