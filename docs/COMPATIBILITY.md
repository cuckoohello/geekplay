# Compatibility

This public preview is an independent receiver, not an Apple-certified CarPlay accessory. The experimental bundled accessory identity is extractable and its future acceptance is not guaranteed.

| Area | Current scope |
| --- | --- |
| Head unit | Android 9+ APK in the current build; wired USB host support is required |
| Phone | Standard, non-jailbroken iPhone with CarPlay enabled; device/iOS compatibility varies |
| Physical evidence | Previous private builds: wired picture, touch and audio confirmed on the development car with iPhone XS / iOS 18.7.10 |
| Other cars | Mixed community reports across DiLink generations; not a certified model support list |
| Current release | Automated and emulator checks, not a fresh physical-car validation of every change |
| Transport | Wired USB only; wireless CarPlay is not included in this branch |
| Video | Default H.264 / 30 fps; 60 fps and HEVC increase device-specific demands |

## Known limitations

- Some units stutter, particularly under higher video load. Firmware and decoder stalls can both contribute. Try Default icons, 30 fps and a lower resolution, then attach a report.
- Some iOS/head-unit combinations do not visibly apply icon and text size. Reconnection is implemented; that does not guarantee the iPhone chooses the requested layout.
- Automatic startup depends on the car's firmware and startup permissions.
- USB requires a data port and correct host/device-role behavior.
- Calls, Siri, background reconnection, long journeys and future iOS releases need broader testing.

Reports record USB, protocol, display and decoder state. Credentials and protocol payloads are excluded.
