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

## Local authenticated packaging

Local builds automatically use the ignored `.private/auth-assets` directory when it exists.
`GEEKPLAY_AUTH_ASSETS_DIR` can override that default. The selected directory must contain exactly
the intended runtime files under `offline-mfi/identity.pk8` and
`offline-mfi/certificate.p7b`. Neither file belongs in Git. The build permits those two files only
from the selected directory and rejects unexpected credential containers elsewhere in APK assets.

Because the identity is bundled in the APK, every recipient can extract it.

## Release signing

Set `ANDROID_KEYSTORE_PATH`, `ANDROID_KEYSTORE_PASSWORD`, `ANDROID_KEY_ALIAS`, and `ANDROID_KEY_PASSWORD` locally for your Android signing key. Never commit these values or the keystore. Different signing keys cannot update an existing project-signed installation.

The current GeekPlay update lineage is pinned to certificate SHA-256
`1e604dc09dfc25eb9161c23462b1040972e509e9169f64ba10eafb2e4cef1871`.
Do not substitute the older `c963d6...` keystore: recent 0.2.89-0.2.92 installations use
`1e604d...`, and Android 5.1 cannot rotate that signing key in place.

```sh
./gradlew :shared:testDebugUnitTest :common:testDebugUnitTest :mobile:lintRelease :mobile:assembleRelease
```

Output: `mobile/build/outputs/apk/release/geekplay-<version>.apk`.
The release APK deliberately contains the experimental identity described in the notices; it is
extractable by recipients. The separate Android signing key is not included. The retired
build-beta.py helper is not used; this Gradle workflow uses explicit environment inputs.

Every APK also contains `assets/geekplay-release-notes.json`. Add exactly one entry matching the
new `versionName`, with non-empty `en` and `zh-CN` text, before building a new version. `preBuild`
rejects a missing or duplicate current-version entry.

## GitHub Actions release packaging

`.github/workflows/release-r2.yml` runs only for a matching version tag or a manual dispatch on
the private `cuckoohello/geekplay` repository. The job uses the protected `release` environment,
reconstructs the same two MFi files and Android signing keystore under the runner's temporary
directory, runs tests and release lint, verifies the packaged assets and pinned signing
certificate, then publishes the APK and `latest.json` to Cloudflare R2.
The workflow extracts the current version's release notes from the signed APK and uses those exact
values in `latest.json`; manual workflow inputs cannot override them.

The required environment secrets and repository variables are listed exactly in
`docs/GITHUB-ACTIONS-R2-UPDATES-PLAN-20261009.zh-CN.md`. Binary inputs are stored as single-line
Base64 secrets. The workflow never uploads the keystore as an artifact and removes materialized
private inputs even after failure.

`R2_PREFIX` must be the repository variable `geekplay`. R2 publication is transactional from the
application's perspective: the signed APK is uploaded under `geekplay/` and downloaded through
the public endpoint for byte comparison, older APKs in that prefix are pruned to three, and only
then is `geekplay/latest.json` replaced. Versioned APKs are immutable; rerunning a release with
different bytes under the same file name fails.

After rotating R2 credentials, run `.github/workflows/verify-r2.yml` manually before revoking the
previous token. This read-only workflow compares the private and public manifests, checks the
referenced APK through both endpoints, asserts that no more than three GeekPlay APKs remain under
`geekplay/`, and rejects legacy GeekPlay release objects in the bucket root.

The public release source archive corresponds to the tagged source and excludes runtime identities, signing keys, local configuration and build output.
