# Compatibility

This public preview is an independent receiver, not an Apple-certified CarPlay accessory. The experimental bundled accessory identity is extractable and its future acceptance is not guaranteed.

| Area | Current scope |
| --- | --- |
| Head unit | Android 5.1+ (API 21+); wired mode requires USB host, wireless mode requires GKUI/GOC or a standard Android Bluetooth adapter |
| Phone | Standard, non-jailbroken iPhone with CarPlay enabled; device/iOS compatibility varies |
| Physical evidence | Previous private builds: wired picture, touch and audio confirmed on the development car with iPhone XS / iOS 18.7.10 |
| Other cars | Mixed community reports across DiLink generations; not a certified model support list |
| Current release | Automated and emulator checks, not a fresh physical-car validation of every change |
| Transport | Wired USB; wireless through auto-selected GKUI/GOC SPP or Android RFCOMM plus manual hotspot/Wi-Fi Direct |
| Video | Default H.264 / 30 fps; 60 fps and HEVC increase device-specific demands |

## Known limitations

- Some units stutter, particularly under higher video load. Firmware and decoder stalls can both contribute. Try Default icons, 30 fps and a lower resolution, then attach a report.
- Some iOS/head-unit combinations do not visibly apply icon and text size. Reconnection is implemented; that does not guarantee the iPhone chooses the requested layout.
- Automatic startup depends on the car's firmware and startup permissions.
- USB requires a data port and correct host/device-role behavior.
- Standard Bluetooth wireless mode requires an iPhone already paired as a phone-class device. Android 12+ also requires the Nearby devices permission.
- A GKUI system always stays on the GOC backend for that session. GeekPlay does not fall back across Bluetooth stacks after a connection failure.
- Calls, Siri, background reconnection, long journeys and future iOS releases need broader testing.

Reports record USB, protocol, display and decoder state. Credentials and protocol payloads are excluded.
