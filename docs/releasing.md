# Publishing GeekPlay

The release workflow builds one canonical APK and publishes the same bytes to:

- GitHub Releases in `cuckoohello/geekplay`.
- Gitee Releases in `cuckoohello/geekplay-releases`.
- R2 bucket `release`, prefix `geekplay`, with the existing public R2 base URL.

It does not delete historical releases or overwrite different versioned files.
Only `geekplay/latest.json` is mutable, and it is updated after all three APK and
version-manifest copies have been verified. Application signing keys remain in
the runner's temporary directory, never in source or APK assets. The two offline
MFi assets are intentionally packaged for projection authentication.

## Prepare a version

1. Update `app/build.gradle.kts`: the display version must match the tag; increment
   the internal version code, independently of the display version. Version 1.0.0
   uses code 2001 to remain above development code 2000. Updating an existing
   installation also requires the same signing certificate.
2. Add the version's English and Chinese notes to
   `app/src/main/assets/geekplay-release-notes.json` and archive its changelog.
3. Run the helper tests and project tests, lint, build and architecture checks.
   Commit only reviewed release changes using the configured project identity.
4. Push the explicit source branch, create `vX.Y.Z` on that reviewed commit, then
   push only that tag. Never push all branches or tags, including local backups.

```sh
git push geekplay HEAD:refs/heads/codex/ideal-architecture
git tag -a v1.0.0 -m 'GeekPlay 1.0.0'
git push --no-follow-tags geekplay refs/tags/v1.0.0:refs/tags/v1.0.0
```

## GitHub configuration

Workflow: `.github/workflows/release-r2.yml`. Its `release` environment reuses:

- Signing secrets: `ANDROID_KEYSTORE_BASE64`, `ANDROID_KEYSTORE_PASSWORD`,
  `ANDROID_KEY_ALIAS`, `ANDROID_KEY_PASSWORD`.
- Authentication assets: `MFI_IDENTITY_PK8_BASE64`, `MFI_CERTIFICATE_P7B_BASE64`.
- Publication secrets: `R2_ACCESS_KEY_ID`, `R2_SECRET_ACCESS_KEY`,
  `GITEE_ACCESS_TOKEN`.
- Repository variables: `R2_ACCOUNT_ID`, `R2_BUCKET`, `R2_PREFIX`,
  `R2_PUBLIC_BASE_URL`, `GITEE_OWNER`, `GITEE_REPO`, `GITEE_TARGET_COMMITISH`,
  `ANDROID_SIGNING_CERT_SHA256`.

The Gitee API URL and R2 public URL must match the client's update sources in
`AppUpdateManager`. Do not rename or copy secrets into repository files. Source
checks run without release credentials; the release job verifies the existing
signing fingerprint and checks that its APK version matches the tag.

## Verify and recover

Check the Actions run and all three downloads. Confirm package `com.geekplay`,
the requested version, increasing version code, APK SHA-256 and signing identity.
Each manifest is `geekplay-X.Y.Z.json` and includes the source commit. The R2
`latest.json` is byte-identical to that version manifest.

If publication fails, inspect the failed step and remote state before retrying.
The workflow can reuse a complete immutable R2 APK/manifest bundle for the same
tag and source commit; it refuses different bytes or a missing bundle member.
Do not retag, rebuild over a published version, or delete objects to obtain a
green run. Repair the confirmed cause first, then dispatch the workflow on the
release tag itself, not the old `main` implementation:

```sh
gh workflow run release-r2.yml --repo cuckoohello/geekplay \
  --ref v1.0.0 -f release_tag=v1.0.0
```

If `latest.json` needs rollback, the run's publication artifact retains
`previous-latest.json` when a prior index existed. Verify that it references an
existing, matching APK before an explicitly authorized restore. The workflow
does not automatically roll back or clean up partial releases.
