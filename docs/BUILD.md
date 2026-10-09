# Building GeekPlay

Requirements: JDK 25, Android SDK 37 and the included Gradle wrapper.

The generated mobile APK has `minSdk 21` for Android 5.1 head units. This branch builds the mobile
wired/wireless CarPlay application; Android Auto and Android Automotive targets are excluded.

## Source and CI builds

```sh
python3 -m unittest scripts/test_create_update_manifest.py
./gradlew :shared:testDebugUnitTest :common:testDebugUnitTest :mobile:lintDebug :mobile:assembleDebug
```

When `.private/auth-assets` is absent, the resulting source-only APK contains no accessory
identity. Standalone CarPlay then requires runtime authentication provisioning. Tests generate
synthetic identities at runtime; no test private-key files are tracked.

## Local development and hardware-test APKs

Local builds automatically use the ignored `.private/auth-assets` directory when it exists.
`GEEKPLAY_AUTH_ASSETS_DIR` can override that default. The selected directory must contain exactly
the intended runtime files under `offline-mfi/identity.pk8` and
`offline-mfi/certificate.p7b`. Neither file belongs in Git. The build permits those two files only
from the selected directory and rejects unexpected credential containers elsewhere in APK assets.

Because the identity is bundled in the APK, every recipient can extract it.

Use `:mobile:assembleDebug` for local development and vehicle testing. Its output remains under
`mobile/build/outputs/apk/debug/`; do not copy it to the repository root or treat it as the
official R2 release artifact.

## Official signing and publication

Official APKs are built only by `.github/workflows/release-r2.yml` in the protected GitHub
`release` environment. The workflow supplies `GEEKPLAY_AUTH_ASSETS_DIR`,
`ANDROID_KEYSTORE_PATH`, `ANDROID_KEYSTORE_PASSWORD`, `ANDROID_KEY_ALIAS`,
`ANDROID_KEY_PASSWORD`, `GEEKPLAY_GITEE_RELEASE_API_URL`, and
`GEEKPLAY_R2_UPDATE_MANIFEST_URL` from runner-temporary files and protected configuration.
Never commit these values or the keystore. Different signing keys cannot update an existing
project-signed installation.

The current GeekPlay update lineage is pinned to certificate SHA-256
`1e604dc09dfc25eb9161c23462b1040972e509e9169f64ba10eafb2e4cef1871`.
Do not substitute the older `c963d6...` keystore: recent 0.2.89-0.2.92 installations use
`1e604d...`, and Android 5.1 cannot rotate that signing key in place.

The workflow output is `mobile/build/outputs/apk/release/geekplay-<version>.apk` on its runner.
That APK deliberately contains the experimental identity described in the notices; it is
extractable by recipients. The separate Android signing key is not included.

Every APK also contains `assets/geekplay-release-notes.json`. Add exactly one entry matching the
new `versionName`, with non-empty `en` and `zh-CN` text, before requesting a release. `preBuild`
rejects a missing or duplicate current-version entry.

## GitHub Actions release packaging

`.github/workflows/release-r2.yml` runs for a matching version tag or a manual dispatch with the
required `release_tag` input on the private `cuckoohello/geekplay` repository. The job uses the
protected `release` environment and first checks for the immutable R2 object
`geekplay/geekplay-<version>.apk`. If absent, it reconstructs the two MFi files and Android
signing keystore under the runner's temporary directory, runs tests, release lint and one signed
build, then verifies the packaged assets and pinned signing certificate. If the immutable APK
already exists, a recovery run downloads and re-verifies that exact APK instead of rebuilding it.

Each version also has an immutable checkpoint manifest at
`geekplay/manifests/geekplay-<version>.json`. The workflow creates it from the canonical APK only
once, then publishes that same APK and version-named manifest
`geekplay-<version>.json` to the matching Gitee Release. Gitee is the application's primary
update source; R2 is the automatic fallback. The mutable
`geekplay/latest.json` pointer is replaced only after Gitee publicly serves both attachments.
The workflow extracts the current version's release notes from the canonical signed APK; manual
inputs cannot override them.

The required environment secrets and repository variables are listed exactly in
`docs/GITHUB-ACTIONS-R2-UPDATES-PLAN-20261009.zh-CN.md`. Binary inputs are stored as single-line
Base64 secrets. The workflow never uploads the keystore as an artifact and removes materialized
private inputs even after failure.

`R2_PREFIX` must be the repository variable `geekplay`. `GITEE_OWNER`, `GITEE_REPO`, and
`GITEE_TARGET_COMMITISH` identify the public release-only mirror. Publication stages and verifies
the immutable R2 APK plus version manifest first, uploads the Gitee APK then its
version-named manifest, and only then replaces `geekplay/latest.json`. Gitee multipart uploads
allow 15 minutes per request;
an ambiguous upload is reconciled by reading the Release before a retry. A failed Gitee
publication is resumed by dispatching the workflow with the same `release_tag`, which reads the
immutable R2 checkpoint rather than producing new bytes. Both services retain at most three
versions.

After rotating R2 or Gitee credentials, run `.github/workflows/verify-r2.yml` manually before
revoking the previous token. This read-only workflow compares Gitee and R2 manifests/APKs,
asserts that no more than three GeekPlay APKs remain under `geekplay/`, and rejects legacy
GeekPlay release objects in the bucket root.

The public release source archive corresponds to the tagged source and excludes runtime identities, signing keys, local configuration and build output.
