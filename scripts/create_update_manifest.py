#!/usr/bin/env python3
"""Create the public update manifest from a built APK and aapt metadata."""

from __future__ import annotations

import argparse
import hashlib
import json
from dataclasses import dataclass
from datetime import datetime, timezone
from pathlib import Path
import re
import subprocess


PACKAGE_FIELD = re.compile(r"\bname='([^']+)'")
VERSION_CODE_FIELD = re.compile(r"\bversionCode='([0-9]+)'")
VERSION_NAME_FIELD = re.compile(r"\bversionName='([^']+)'")
MIN_SDK_FIELD = re.compile(r"^sdkVersion:'([0-9]+)'$", re.MULTILINE)


@dataclass(frozen=True)
class ApkMetadata:
    package_name: str
    version_code: int
    version_name: str
    min_sdk: int


def parse_badging(output: str) -> ApkMetadata:
    package_name = _required_match(PACKAGE_FIELD, output, "package name")
    version_code = int(_required_match(VERSION_CODE_FIELD, output, "version code"))
    version_name = _required_match(VERSION_NAME_FIELD, output, "version name")
    min_sdk = int(_required_match(MIN_SDK_FIELD, output, "minimum SDK"))
    if version_code <= 0:
        raise ValueError("version code must be positive")
    if min_sdk <= 0:
        raise ValueError("minimum SDK must be positive")
    return ApkMetadata(package_name, version_code, version_name, min_sdk)


def build_manifest(
    apk_path: Path,
    metadata: ApkMetadata,
    published_at: str,
    notes_en: str,
    notes_zh_cn: str,
) -> dict[str, object]:
    if not apk_path.is_file():
        raise ValueError(f"APK does not exist: {apk_path}")
    _parse_utc_timestamp(published_at)
    return {
        "schemaVersion": 1,
        "packageName": metadata.package_name,
        "versionCode": metadata.version_code,
        "versionName": metadata.version_name,
        "minSdk": metadata.min_sdk,
        "apkFile": apk_path.name,
        "sha256": _sha256(apk_path),
        "sizeBytes": apk_path.stat().st_size,
        "publishedAt": published_at,
        "releaseNotes": {
            "en": notes_en.strip(),
            "zh-CN": notes_zh_cn.strip(),
        },
    }


def main() -> None:
    parser = argparse.ArgumentParser()
    parser.add_argument("--apk", required=True, type=Path)
    parser.add_argument("--aapt", required=True, type=Path)
    parser.add_argument("--output", required=True, type=Path)
    parser.add_argument("--published-at", default=_utc_now())
    parser.add_argument("--notes-en", default="")
    parser.add_argument("--notes-zh-cn", default="")
    args = parser.parse_args()

    apk_path = args.apk.resolve()
    if not args.aapt.is_file():
        raise SystemExit(f"aapt does not exist: {args.aapt}")
    badging = subprocess.run(
        [str(args.aapt), "dump", "badging", str(apk_path)],
        check=True,
        capture_output=True,
        text=True,
    ).stdout
    metadata = parse_badging(badging)
    manifest = build_manifest(
        apk_path=apk_path,
        metadata=metadata,
        published_at=args.published_at,
        notes_en=args.notes_en,
        notes_zh_cn=args.notes_zh_cn,
    )
    args.output.write_text(
        json.dumps(manifest, ensure_ascii=False, indent=2) + "\n",
        encoding="utf-8",
    )
    print(
        f"Wrote schema 1 update manifest for "
        f"{metadata.package_name} {metadata.version_name} ({metadata.version_code})"
    )


def _required_match(pattern: re.Pattern[str], value: str, label: str) -> str:
    match = pattern.search(value)
    if match is None:
        raise ValueError(f"aapt badging is missing {label}")
    return match.group(1)


def _sha256(path: Path) -> str:
    digest = hashlib.sha256()
    with path.open("rb") as stream:
        for chunk in iter(lambda: stream.read(1024 * 1024), b""):
            digest.update(chunk)
    return digest.hexdigest()


def _parse_utc_timestamp(value: str) -> datetime:
    parsed = datetime.fromisoformat(value.replace("Z", "+00:00"))
    if parsed.tzinfo is None or parsed.utcoffset() != timezone.utc.utcoffset(parsed):
        raise ValueError("publishedAt must be an explicit UTC timestamp")
    return parsed


def _utc_now() -> str:
    return datetime.now(timezone.utc).replace(microsecond=0).isoformat().replace("+00:00", "Z")


if __name__ == "__main__":
    main()
