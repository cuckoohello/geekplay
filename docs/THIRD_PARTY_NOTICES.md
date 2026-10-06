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

## Baidu CarLife protocol

The native USB CarLife receiver implementation was informed by the official
[ApolloAuto/CarLife](https://github.com/ApolloAuto/CarLife) vehicle sample at
commit `f9522db31a5244b89a2f3f555b2e0ad882b48674`. That project is licensed under
Apache License 2.0. The AOA identity values, channel framing, service identifiers,
heartbeat shape, and protobuf message schemas are reimplemented in Kotlin; no
binary SDK or media asset is bundled. The Apache License 2.0 text is included at
`docs/licenses/dependencies/Apache-2.0.txt`.

[674809/carlife](https://github.com/674809/carlife) at the same commit was used
as the accessible repository location during implementation. The unlicensed
[aa112901/CarProjection](https://github.com/aa112901/CarProjection) project at
commit `b1ae81117e4baaf809d594fd11af25a0534051fa` was consulted only to
cross-check observed phone-side message order and wire bytes. No source code or
asset from CarProjection was copied.

## Download website

The static site layout, CSS and generator adapt DiAuto (AGPL-3.0). The AGPL license text is included with the source.
