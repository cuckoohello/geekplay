#!/usr/bin/env python3
"""Verify one canonical APK before any release destination is updated."""

import argparse
import hashlib
import json
from pathlib import Path
import re
import subprocess
import zipfile

from create_update_manifest import parse_badging


def verify_manifest(apk: Path, manifest: dict, tag: str, source_commit: str) -> None:
    if not re.fullmatch(r"v[0-9]+(?:\.[0-9]+){2}", tag):
        raise ValueError("release tag must be vX.Y.Z")
    if manifest.get("schemaVersion") != 1 or manifest.get("packageName") != "com.geekplay":
        raise ValueError("release manifest must describe com.geekplay")
    if not re.fullmatch(r"[0-9a-f]{40}", source_commit) or manifest.get("sourceCommit") != source_commit:
        raise ValueError("release manifest source commit does not match the tag")
    if manifest.get("versionName") != tag[1:] or apk.name != f"geekplay-{tag[1:]}.apk":
        raise ValueError("release tag, APK name and version must agree")
    if manifest.get("apkFile") != apk.name or manifest.get("sizeBytes") != apk.stat().st_size:
        raise ValueError("APK filename or size does not match the manifest")
    if manifest.get("sha256") != hashlib.sha256(apk.read_bytes()).hexdigest():
        raise ValueError("APK SHA-256 does not match the manifest")


def verify_package(apk: Path, manifest: dict, aapt: Path, apksigner: Path,
                   certificate_sha256: str, auth_assets: Path) -> None:
    badging = subprocess.check_output([str(aapt), "dump", "badging", str(apk)], text=True)
    metadata = parse_badging(badging)
    if (metadata.package_name, metadata.version_name, metadata.version_code, metadata.min_sdk) != (
        manifest["packageName"], manifest["versionName"], manifest["versionCode"], manifest["minSdk"],
    ):
        raise ValueError("APK package metadata does not match the manifest")
    expected = certificate_sha256.replace(":", "").strip().lower()
    if not re.fullmatch(r"[0-9a-f]{64}", expected):
        raise ValueError("configured signing certificate must be a SHA-256 fingerprint")
    # Keep certificate subject names out of CI logs; only the pinned digest is needed.
    signed = subprocess.check_output([str(apksigner), "verify", "--verbose", "--print-certs", str(apk)], text=True)
    fingerprints = re.findall(r"^Signer #\d+ certificate SHA-256 digest: ([0-9a-fA-F]+)$", signed, re.MULTILINE)
    if [value.lower() for value in fingerprints] != [expected]:
        raise ValueError("APK signing certificate does not match the configured fingerprint")
    allowed = {"assets/offline-mfi/certificate.p7b", "assets/offline-mfi/identity.pk8"}
    blocked = {".pk8", ".p7b", ".jks", ".keystore", ".p12", ".pfx", ".pem", ".key"}
    with zipfile.ZipFile(apk) as archive:
        entries = [name for name in archive.namelist() if Path(name).suffix.lower() in blocked]
        if sorted(entries) != sorted(allowed):
            raise ValueError("APK must contain only the two expected offline MFi assets, not signing keys")
        for name in allowed:
            if archive.read(name) != (auth_assets / Path(name).name).read_bytes():
                raise ValueError("packaged MFi asset differs from the configured release input")


def main() -> None:
    parser = argparse.ArgumentParser()
    parser.add_argument("--apk", required=True, type=Path)
    parser.add_argument("--manifest", required=True, type=Path)
    parser.add_argument("--tag", required=True)
    parser.add_argument("--source-commit", required=True)
    parser.add_argument("--aapt", required=True, type=Path)
    parser.add_argument("--apksigner", required=True, type=Path)
    parser.add_argument("--certificate-sha256", required=True)
    parser.add_argument("--auth-assets", required=True, type=Path)
    args = parser.parse_args()
    manifest = json.loads(args.manifest.read_text())
    verify_manifest(args.apk, manifest, args.tag, args.source_commit)
    verify_package(args.apk, manifest, args.aapt, args.apksigner, args.certificate_sha256, args.auth_assets)
    print(f"Verified {manifest['packageName']} {manifest['versionName']} ({manifest['versionCode']}), SHA-256 {manifest['sha256']}")


if __name__ == "__main__":
    main()
