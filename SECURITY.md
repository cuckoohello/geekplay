# Credentials and release packaging

Public release distribution has resumed at the maintainer's request. The APK intentionally bundles the experimental accessory certificate and matching key described in docs/THIRD_PARTY_NOTICES.md. Anyone with the APK can extract them. Local compilation, Git history removal and obfuscation do not make a bundled shared key confidential or revoke previous copies.

The public Git tree and corresponding source archive exclude accessory keys and Android release-signing secrets. CI checks reject credential containers and private-key blocks in tracked files. Synthetic test identities are generated at runtime. Source builds have no automatic private-asset import; release packaging requires an explicit local directory and permits only the two expected runtime files.

The Android APK-signing key is separate, stays local and is never bundled in the APK. Current acceptance of the experimental accessory identity does not establish Apple certification or guarantee future compatibility.

Private release automation uses GitHub's `release` environment. The MFi files and Android
keystore are stored as encrypted Actions secrets, materialized only under the ephemeral runner
temporary directory, and are unavailable to pull-request and ordinary push checks. The R2 token
is limited to object read/write access on the `release` bucket. Release jobs verify the APK
signing certificate against a separately pinned public fingerprint before publishing.
That fingerprint must remain on the existing installation lineage; switching to another locally
available keystore would make both Android and the in-app verifier reject the update.

The in-app updater treats `latest.json` as discovery metadata, not as proof of identity. Before
opening Android's user-confirmed installer it checks the exact download size and SHA-256, package
name, increasing version code, and equality between the downloaded and currently installed APK
signing certificates.

Review diagnostic reports before posting. Never include credentials or pairing records in public issues. Use GitHub private vulnerability reporting for sensitive findings.
