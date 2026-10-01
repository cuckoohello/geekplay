# Install and connect

1. Park the car. Download `GeekPlay-0.1.0.apk` from the official GitHub release linked on the website.
2. Install on the Android head unit using its supported APK installation method. Do not install on the iPhone. GeekPlay uses a new application ID and installs alongside the former DiPlay app; settings, permissions and pairing records are not migrated automatically.
3. Open GeekPlay. Grant microphone access for Siri/calls and optional Location access for navigation data. Android 12+ standard-Bluetooth head units also require Nearby devices. Allow notifications for connection controls when requested.
4. Close other phone-projection apps before connecting.

## USB

Connect the iPhone to a USB **data** port with a data-capable cable and choose **Connect with USB**. Approve USB access, Trust/CarPlay and the local VPN permission if requested. The local VPN carries the USB network link; it is not an internet VPN service. Charge-only ports/cables cannot work.

## Wireless

Pair the iPhone with the head unit first, then enable **Wireless CarPlay** in GeekPlay. GKUI
systems use the ECARX/GOC phone connection; other Android systems use bonded phone-class devices
and the iAP2 RFCOMM UUID. GeekPlay selects one backend when the session starts and does not switch
Bluetooth stacks after a failure.

Select the iPhone and configure either the existing head-unit hotspot or Wi-Fi Direct. On Android
12+, allow Nearby devices when prompted. A GOC firmware repair action is shown only for typed
GKUI/GOC SPP or iAP2-link failures; Android RFCOMM failures never modify GOC firmware.

## Settings

Swipe down with three fingers in CarPlay to open GeekPlay settings, or return to the home screen. Icon/text size, resolution and frame rate use **Apply and reconnect** during an active session. A selection alone does not apply; Cancel preserves the old setting. When disconnected, **Save** applies to the next connection. Other settings also apply on the next connection.

Start with 30 fps, Efficient video (HEVC) off and Default icon/text size. Try 80% or 60% resolution for a slower head unit. Some iPhone/head-unit combinations still ignore icon/text scaling.

## Connection recovery and reports

Use **Settings → Save diagnostic report** after reproducing a problem. Android 10+ saves to **Downloads/GeekPlay**; Android 5.1-9 uses a document picker. Review the file, then attach it to a GitHub issue with car model, system/Android versions, iPhone/iOS and reproduction steps. Nothing is uploaded automatically.

APK installation restrictions are controlled by your car's firmware. ADB is optional if your car supports it, not an app runtime requirement:

```sh
adb install -r GeekPlay-0.1.0.apk
```

Only use a trusted computer. A different signing certificate cannot update this build; do not uninstall until you have saved any reports you need.
