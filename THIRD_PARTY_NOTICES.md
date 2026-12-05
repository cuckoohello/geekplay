# Third-party acknowledgements and license notices

GeekPlay contains original work and independently reimplemented behavior informed by the
projects listed below. Copyright remains with the respective authors and contributors.

## xcertplay

GeekPlay is derived from [xcertplay by shilapi](https://github.com/shilapi/xcertplay).
xcertplay is licensed under GNU GPL version 3. The complete GPLv3 text is retained in
the repository root [`LICENSE`](LICENSE) and packaged in the APK at
`assets/third-party/geekplay-GPL-3.0.txt`.

The xcertplay project credits [LIVI](https://github.com/f-io/LIVI) for CarPlay protocol
research and [Showcase](https://github.com/amineross/showcase) for Basic Apple
Attestation research. GeekPlay preserves those acknowledgements and source-level
references.

Video storage reuse and negotiated-rate microphone capture were adapted from xcertplay commits
`0d6c78c35b32b2c46fda86bbce0d1e3b7f6037a3` and
`42ad6dadc4a172bf4ede4b3de4811ffc877640a1`. The wireless control probe fixes derive from
`2b76c3c3624d50c3a442487beff70d4f5c01e49c`. GeekPlay keeps its own shared media ownership
contract and Android 5.x recorder path; the source commits' UI and Opus-clock changes were not copied.

## Baidu CarLife protocol

The CarLife implementation was informed by the official
[ApolloAuto/CarLife](https://github.com/ApolloAuto/CarLife) vehicle sample at commit
`f9522db31a5244b89a2f3f555b2e0ad882b48674`, licensed under Apache License 2.0.
[674809/carlife](https://github.com/674809/carlife) was used as an accessible mirror.
The unlicensed [aa112901/CarProjection](https://github.com/aa112901/CarProjection) at
commit `b1ae81117e4baaf809d594fd11af25a0534051fa` was consulted only to cross-check
observed message order and wire bytes; no source code or asset was copied from it.

## ZXing

[ZXing Core](https://github.com/zxing/zxing) is used to generate the diagnostic download QR code.
It is licensed under Apache License 2.0; the license is packaged at
`assets/third-party/apache-2.0-LICENSE.txt`.

## CarNine

CarLife phone-proof and content-encryption behavior was adapted from
[CarNine-Ninebot](https://github.com/xiaolu5hao/CarNine-Ninebot) at
`f97b9300d62a2737c098a58108057b3e25960b72`, the Apache-2.0 origin cited by CarWithin Android.
Copyright 2026 xiaolu5hao. GeekPlay reimplements the HU flow within its own protocol session,
does not import CarNine's motorcycle/BLE code, and does not return failed ciphertext as plaintext.
The original attribution is retained at `assets/third-party/carnine-NOTICE.txt`; the Apache-2.0
license is already packaged at `assets/third-party/apache-2.0-LICENSE.txt`.

## DiPlay

Selected October 2026 fixes and vehicle evidence were adapted from
[DiPlay by shihabal3amri](https://github.com/shihabal3amri/DiPlay), reviewed at commit
`0919997b8645b825e4370866d66d455678d2b9da`. Imported behavior is limited to generic
protocol fixes and a narrow BYD Tang centre-screen Profile; HUD, instrument-cluster and
ADB vehicle-control implementations were not copied. The initial automatic CarPlay
UI/map appearance fields derive from the DiPlay contribution credited to 寒叙
(@Hanxu4131).

Additional generic transport fixes were adapted from DiPlay's GPLv3 main branch, reviewed at
`476e3115daad4727d9c1049a735e3f822841b535`: availability decoding
(`3142cba75572f8f98971274266fd37bd95245cbf`), repeated iAP2 synchronization acknowledgements
(`38c60b42d6ed6d788bb6d350166b7629ac4c76f1`), bounded control-message bursts
(`0589027d24ccb5703a5d2530c442b09fccfde581`), PCM microphone packet sizing
(`8d5fd4b213c44d305156d3ff3d3d293084323589`) and bounded USBMUX receive queues
(`de06ca36ec76aafdd386586447de105f862a683d`). Copyright remains with the original authors and
contributors. These adaptations do not import DiPlay's OEM UI, diagnostics, or recovery frameworks.

The opt-in CarPlay-over-car-Bluetooth audio mode and display-only now-playing behavior were
adapted from DiPlay main at `476e3115daad4727d9c1049a735e3f822841b535`, including
`610c888b` (display-only metadata). GeekPlay uses its own typed settings and vehicle-input
ownership contracts. Electric-vehicle GB/T DC/AC declarations follow DiPlay's iAP2 connector
values without importing its selectable connector settings or BYD vehicle-data implementation.

Wireless interface-address listening and matching Bonjour/iAP2 publication follow DiPlay at
`476e3115daad4727d9c1049a735e3f822841b535`. GeekPlay uses a single fixed product port and
cleans up the complete attachment if an address cannot bind; DiPlay's port fallback and
partial-address recovery mechanisms are not imported.

## CarWithin

AirPlay header-only video configuration compatibility follows
[CarWithin](https://github.com/xmz28/CarWithin) at
`856a1a5b525b26794921da51444add167dba3bb7`. Its
`Sources/TDSCarKitCore/ScreenStream.swift` is explicitly GPL-3.0-or-later.
Only this framing behavior is adapted; CarWithin's AGPL CarLife relay, iOS private APIs,
and motorcycle transports are not imported.

## Runtime libraries

The application-update manifest, Gitee release lookup, HTTPS download and Android
installer code is adapted from the GPL-3.0 WirelessDiPlay implementation in
`cuckoohello/geekplay` at `9b4ed2f6e53b1648b3b8501e8b8c2280c16c72e7`.
GeekPlay retains its Gitee and Cloudflare R2 update endpoints. Automatic checks,
shared update state and the GeekPlay update UI are implemented here.

- Material Icons USB and password visibility symbols: Google, Apache License 2.0, from
  [Material Design Icons](https://github.com/google/material-design-icons).
  The complete license is packaged at `assets/third-party/apache-2.0-LICENSE.txt`.
- AndroidX and Media3: Android Open Source Project, Apache License 2.0.
  The complete Apache 2.0 license is packaged at
  `assets/third-party/apache-2.0-LICENSE.txt`.
- desugar_jdk_libs 2.1.5: OpenJDK contributors and Google,
  GNU GPL version 2 with the Classpath Exception. Its complete license,
  additional licensing information and assembly exception are packaged under
  `assets/third-party/desugar_jdk_libs-*.txt`.
- desugar_jdk_libs_configuration 2.1.5: R8 project authors, BSD 3-Clause.
  Its complete license is packaged at
  `assets/third-party/desugar_jdk_libs_configuration-LICENSE.txt`.
- Kotlin standard library: JetBrains, Apache License 2.0.
- Bouncy Castle 1.79: The Legion of the Bouncy Castle Inc., Bouncy Castle license.
  Its complete license is packaged at `assets/third-party/bouncycastle-LICENSE.txt`.
- Concentus 1.0.0: Logan Stromberg and the Opus contributors, Opus BSD-style license.
  The complete redistribution notice is packaged in the APK at
  `assets/third-party/concentus-LICENSE.txt`.
- JmDNS 3.6.3: JmDNS contributors, Apache License 2.0.
  Its multicast socket construction is patched at build time for API 21/22: address reuse is
  enabled before binding, so per-address IPv4/IPv6 instances can share UDP 5353.
- SLF4J API 2.0.7 (transitive through JmDNS): QOS.ch, MIT-style license.
  Its complete license is packaged at `assets/third-party/slf4j-LICENSE.txt`.

Direct runtime dependency coordinates and versions are declared in
[`gradle/libs.versions.toml`](gradle/libs.versions.toml). The APK packages the
redistribution notices listed above in its `assets/third-party/` directory.

## Platform names and deployment assets

CarPlay is a trademark of Apple Inc. CarLife is a trademark of Baidu, Inc. Their use
describes protocol compatibility and does not imply approval, certification or
affiliation.

MFi identity files used for deployment are supplied separately and are intentionally
excluded from Git. They are not relicensed as GeekPlay source code. Deployment builds
copy the unencrypted private key into the APK; every APK recipient can extract it.
Only package an identity that is explicitly authorized for distribution or testing.
If the key must remain secret, do not build a distributable APK with this local backend;
use a hardware-backed or remote signing service instead.

The E01/GKUI recovery adapter packages the fixed-hash `gocsdk-spp-unified-v3` binary
previously distributed with the GPL-3.0 WirelessDiPlay/GeekPlay implementation. It is
used only on the exact E01 Profile after trusted root-service evidence and remains
subject to the repository GPL-3.0 distribution terms. The original `/system/bin/gocsdk`
is backed up before replacement and can be restored from the maintenance UI.
