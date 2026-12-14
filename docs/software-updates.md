# Software updates

Open **Settings → System → Software update** to check for a new version, download it or install it. The idle home screen also shows **Update** or **Install ready** when available. You can turn off automatic checks and still check manually. [Update behavior and acceptance](../specs/operations.md)

## Update sources

By default the app checks the Cloudflare manifest, then Gitee's latest release, then the GitHub releases list. An unreachable or invalid source, or a manifest for another package, allows the check to continue. The first usable manifest determines the result. The app compares `versionCode` with the installed build and checks the device's Android version. [Source selection](../app/src/main/java/com/geekplay/update/AppUpdateManager.kt) · [Android compatibility](../specs/android-compatibility.md)

## Download and installation

1. Select **Download**. The APK comes from the selected manifest. A failed transfer or verification is reported and partial files are discarded. Mirror fallback applies to the manifest check.
2. Select **Install** after projection has stopped. GeekPlay rechecks the downloaded APK. On Android 8 or later, allow installation from this source if prompted, then confirm in the Android installer.
3. Within the running app you can leave Settings and return to the download. After process exit, check again to start a fresh download. Automatic-check dates survive process restarts. [Updater tests](../app/src/test/java/com/geekplay/update/AppUpdateControllerTest.kt)

For signing, publishing the same files to all three destinations and recovering an interrupted release, see the [release runbook](releasing.md).
