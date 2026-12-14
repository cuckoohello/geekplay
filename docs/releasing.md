# Publishing GeekPlay

The release workflow builds one canonical APK and publishes the same bytes to:

- Cloudflare R2 behind `https://dl.geekplay.889121.xyz`, including `latest.json`.
- GitHub Releases in `cuckoohello/geekplay`.
- Gitee Releases in `cuckoohello/geekplay-releases`.

It does not delete historical releases or overwrite different versioned files.
Every destination receives the same verified APK and schema-1 manifest. GitHub
marks pre-1.0 versions as prereleases. The client discovers these through the
releases list. Application signing keys stay in the runner's temporary directory.
The two offline MFi assets are intentionally packaged for projection authentication.
See the [client update guide](software-updates.md) for source selection.

## Prepare a version

1. Update `app/build.gradle.kts`: the display version must match the tag; increment
   the internal version code, independently of the display version. Updating an existing
   installation also requires the same signing certificate.
2. Add the version's English and Chinese notes to
   `app/src/main/assets/geekplay-release-notes.json` and archive its changelog.
3. Run the helper tests and project tests, lint, build and architecture checks.
   Commit only reviewed release changes using the configured project identity.
4. Push the explicit source branch, create `vX.Y.Z` on that reviewed commit, then
   push only that tag. Never push all branches or tags, including local backups.

For a release authorized from `main`, set `RELEASE_COMMIT` to the full SHA of the reviewed
source commit and `RELEASE_TAG` to the matching `vX.Y.Z` tag.

```sh
: "${RELEASE_COMMIT:?Set the reviewed commit SHA}" "${RELEASE_TAG:?Set the reviewed tag}" &&
  git push --no-follow-tags geekplay "${RELEASE_COMMIT}:refs/heads/main" &&
  git tag -a "$RELEASE_TAG" -m "GeekPlay ${RELEASE_TAG#v}" "$RELEASE_COMMIT" &&
  git push --no-follow-tags geekplay "refs/tags/${RELEASE_TAG}:refs/tags/${RELEASE_TAG}"
```

## Release optimization

Release builds use R8 shrinking with obfuscation and optimization off: app
names, BouncyCastle, JmDNS and enums are preserved, and resource shrinking
stays off. Optimization remains disabled because it breaks E01's reflective
access to the ECARX Bluetooth services. Shrinking still cuts dex size and
install-time dexopt on older head units.

## GitHub configuration

Only a pushed `vX.Y.Z` tag starts publication. Branch pushes, pull requests and
manual source checks do not publish a version. Failed publication can be rerun
from its original tag-triggered Actions run; there is no separate manual publish
entry point or alternate source-ref input.

Workflow: `.github/workflows/release.yml`. Its `release` environment reuses:

- Signing secrets: `ANDROID_KEYSTORE_BASE64`, `ANDROID_KEYSTORE_PASSWORD`,
  `ANDROID_KEY_ALIAS`, `ANDROID_KEY_PASSWORD`.
- Authentication assets: `MFI_IDENTITY_PK8_BASE64`, `MFI_CERTIFICATE_P7B_BASE64`.
- Publication secrets: `GITEE_ACCESS_TOKEN`, `R2_ACCESS_KEY_ID`,
  `R2_SECRET_ACCESS_KEY`.
- Repository variables: `GITEE_OWNER`, `GITEE_REPO`, `GITEE_TARGET_COMMITISH`,
  `ANDROID_SIGNING_CERT_SHA256`, `R2_ACCOUNT_ID`, `R2_BUCKET`, `R2_PREFIX`,
  `R2_PUBLIC_BASE_URL` (`https://dl.geekplay.889121.xyz`). The R2 bucket needs the
  matching custom domain before the verification step can read the uploaded bytes.
- Optional `release` environment variables: `GEEKPLAY_USAGE_STATISTICS_URL`
  (`https://<host>/v1/usage`) and `GEEKPLAY_DIAGNOSTIC_REPORT_URL`
  (`https://<host>/v1/diagnostics`). Leave either unset to disable that feature.
  Address changes apply only to newly built APKs.

The Cloudflare manifest URL, the Gitee API URL and the GitHub releases API URL
must match the client's update sources in `AppUpdateManager`. Do not rename or copy secrets into repository files. Source
checks run without release credentials; the release job verifies the existing
signing fingerprint and checks that its APK version matches the tag.

## Verify and recover

Check the Actions run and downloads from all three destinations. Confirm package
`com.geekplay`, the requested version, increasing version code, APK SHA-256 and
signing identity. Each manifest is `geekplay-X.Y.Z.json` and includes the source
commit.

If publication fails, inspect the failed step and remote state before retrying.
A complete GitHub APK/manifest pair can be reused for the same tag, source commit
and signer, so an interrupted Gitee upload does not cause a different rebuild.
Different bytes or an incomplete GitHub pair are explicit errors. The run's
publication artifact retains its canonical files for manual inspection.

After repairing the confirmed cause, rerun the failed jobs on the original tag run.

```sh
gh run rerun RUN_ID --repo cuckoohello/geekplay --failed
```

Partial releases remain available for inspection and recovery.
