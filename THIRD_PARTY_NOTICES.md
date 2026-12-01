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

## Baidu CarLife protocol

The CarLife implementation was informed by the official
[ApolloAuto/CarLife](https://github.com/ApolloAuto/CarLife) vehicle sample at commit
`f9522db31a5244b89a2f3f555b2e0ad882b48674`, licensed under Apache License 2.0.
[674809/carlife](https://github.com/674809/carlife) was used as an accessible mirror.
The unlicensed [aa112901/CarProjection](https://github.com/aa112901/CarProjection) at
commit `b1ae81117e4baaf809d594fd11af25a0534051fa` was consulted only to cross-check
observed message order and wire bytes; no source code or asset was copied from it.

## DiPlay

Selected October 2026 fixes and vehicle evidence were adapted from
[DiPlay by shihabal3amri](https://github.com/shihabal3amri/DiPlay), reviewed at commit
`0919997b8645b825e4370866d66d455678d2b9da`. Imported behavior is limited to generic
protocol fixes and a narrow BYD Tang centre-screen Profile; HUD, instrument-cluster and
ADB vehicle-control implementations were not copied. The initial automatic CarPlay
UI/map appearance fields derive from the DiPlay contribution credited to 寒叙
(@Hanxu4131).

## Runtime libraries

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
