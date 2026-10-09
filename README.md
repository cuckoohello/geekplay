# GeekPlay

**Wired and wireless CarPlay for Android head units.** Android 5.1+ support, automatic GKUI/GOC or standard Android Bluetooth selection, a wide-screen in-car interface, and local software authentication. Independent app: `com.shihab.geekplay`.

[Download & website](https://shihabal3amri.github.io/DiPlay/) · [Release](https://github.com/shihabal3amri/DiPlay/releases/tag/v0.1.0) · [Report a problem](https://github.com/shihabal3amri/DiPlay/issues/new/choose)

![GeekPlay home](site/assets/home.png)

## 0.1.0 — public preview

Install on the **car**, not the iPhone. No jailbreak, dongle, Mac, account or authentication server is required for use. ADB is not needed during everyday use; your head unit must permit APK installation. This branch supports wired USB and wireless CarPlay on GKUI/GOC and standard Android Bluetooth head units.

- Wired USB CarPlay with local software authentication.
- Wireless CarPlay through either GKUI/GOC SPP or the Android iAP2 RFCOMM service, followed by the existing Wi-Fi/AirPlay handoff.
- Automatic Apple USB-device discovery and NCM network setup.
- Icon/text size, resolution and frame rate; applying a display change reconnects CarPlay.
- Local diagnostic export. Reports are sent only if you choose to share them.
- Separate installation alongside DiAuto. Run one projection app at a time.

GeekPlay uses a new application ID. It can coexist with the former DiPlay app, but settings,
permissions and pairing records are not migrated automatically.

This is **not an Apple-certified product**. The APK bundles an experimental accessory identity recovered from public Carlinkit firmware, not a newly provisioned MFi identity for GeekPlay. A bundled private key is extractable. Acceptance after future iOS updates, reliability across head units and suitability of that identity for general distribution are unresolved. This release invites community testing; it is not a guarantee of universal compatibility.

Prior private builds completed physical wired picture, touch and audio tests. Some testers still report stuttering or icon-size changes that do not take effect. The 0.1.0 changes passed automated and emulator checks; a new physical-car session was not available at publication. Start with H.264 / 30 fps and Default icon size. See the compatibility notes before testing.

## Documentation

- [Install and connect](docs/INSTALL.md)
- [Compatibility and troubleshooting](docs/COMPATIBILITY.md)
- [Privacy and diagnostic reports](docs/PRIVACY.md)
- [Build from source](docs/BUILD.md)
- [Validation](docs/VALIDATION.md)
- [Release notes](CHANGELOG.md)
- [Credits and licenses](docs/THIRD_PARTY_NOTICES.md)

The website is available in English, Arabic, Russian, Spanish and Simplified Chinese. The current app interface is English.

## Source and credits

Based on [xcertplay](https://github.com/shilapi/xcertplay), GPL-3.0. The home/settings UI and website adapt [DiAuto](https://github.com/shihabal3amri/DiAuto), AGPL-3.0; that license is included in `docs/licenses`. Preserve those notices when distributing modifications. CarPlay and its icon belong to Apple Inc.; no Apple or Geely affiliation or endorsement is implied.

This repository starts with a clean public source snapshot. Local research, tester reports and release-signing secrets are excluded. The complete source corresponding to the APK is provided with every release; experimental runtime identity assets are described separately in the build instructions and notices.

## Release packaging

Official APKs are built and published only by the protected GitHub Actions release workflow. It
injects the accessory identity and Android signing key from temporary runner inputs, verifies the
signed APK, and computes its SHA-256 and size after the build. The Git repository and source archive
exclude all accessory and Android signing keys; tests generate synthetic identities at runtime.
Local debug APKs may explicitly select an external accessory-asset directory for vehicle testing,
but they are not release artifacts. Publishing any APK with the bundled identity makes that
identity extractable.
