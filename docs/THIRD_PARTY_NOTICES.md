# Credits and license notices

## Receiver

GeekPlay is a modified version of [xcertplay by shilapi](https://github.com/shilapi/xcertplay). The upstream receiver is licensed under GNU GPL version 3; the full text is in `LICENSE` and the original README is retained in `docs/UPSTREAM-README.md`.

Upstream credits [LIVI](https://github.com/f-io/LIVI) and [Showcase](https://github.com/amineross/showcase) for protocol research. Existing source comments and attribution are preserved.

## Home and settings UI

`common/src/main/java/com/shilapi/xcertplay/GeekPlayActivity.kt` adapts the palette, visual arrangement and interface copy of the [DiAuto project](https://github.com/shihabal3amri/DiAuto). DiAuto's source is licensed under AGPL version 3. The UI file is marked AGPL-3.0-only; its license text is included in `docs/licenses/DiAuto-AGPL-3.0.txt`.

## CarPlay icon

The unmodified icon was obtained from Apple's developer site at:

https://developer.apple.com/assets/elements/icons/carplay/carplay-96x96_2x.png

CarPlay and the CarPlay icon are Apple Inc. marks/assets. This asset is not covered by the project's open-source code license. Its use here does not imply Apple approval or certification.

## Runtime dependencies

- AndroidX and Jetpack Compose — Android Open Source Project; Apache License 2.0.
- Kotlin standard library — JetBrains; Apache License 2.0.
- Bouncy Castle 1.79 — The Legion of the Bouncy Castle Inc.; Bouncy Castle license (MIT-style).
- JmDNS 3.6.3 — JmDNS contributors; Apache License 2.0.
- SLF4J 2.0.7 — QOS.ch; MIT license.

Gradle dependency declarations and version catalog accompany the source. License files available in the resolved artifacts are included under `docs/licenses/dependencies/`.

## Experimental authentication data

The public preview APK includes an accessory certificate/key pair recovered from public Carlinkit C2Air Allwinner V821 firmware during the owner's local investigation. These data are not newly generated Apple-issued credentials for GeekPlay and are not relicensed as project source code. They are bundled in the preview APK to reproduce the offline experiment; continued acceptance and suitability for general distribution are unresolved. The source archive does not contain the private key, and the separate Android APK-signing key is never distributed.

## Baidu CarLife receiver SDK

The private test build contains the unmodified `classes.dex` and voice prompt extracted from the user-supplied `carlife+车机版4.0.apk` (`com.baidu.carlifevehiclef`, version 4.0.0). The embedded receiver identifies itself as CarLife SDK 2.1.8.

- Source APK SHA-256: `1701f8514c465b14ab057c0abb490bce007b014a269f15ebab3947465143891e`
- Embedded DEX SHA-256: `2460b2e89736953ed8d61982fb1adfb6090b26b1a025d646081b58a6d2a63abb`
- Voice prompt SHA-256: `580de30a3a06024c14b13258bb04831b1ca71ec1334b4460d466b81409fc17dc`

These binary assets are used as a pinned interoperability component and are not relicensed under GeekPlay's source-code license. Baidu's redistribution terms have not been established in this repository. Distribution beyond authorized private testing requires separate permission or replacement with a properly licensed CarLife receiver SDK.

## Download website

The static site layout, CSS and generator adapt DiAuto (AGPL-3.0). The AGPL license text is included with the source.
