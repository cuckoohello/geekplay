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
RELEASE_NOTES_SCHEMA_VERSION = 1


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
    source_commit: str,
) -> dict[str, object]:
    if not apk_path.is_file():
        raise ValueError(f"APK does not exist: {apk_path}")
    _parse_utc_timestamp(published_at)
    if not re.fullmatch(r"[0-9a-f]{40}", source_commit):
        raise ValueError("source commit must be a full Git SHA")
    return {
        "schemaVersion": 1,
        "sourceCommit": source_commit,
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


def load_release_notes(path: Path, version_name: str) -> tuple[str, str]:
    if not path.is_file():
        raise ValueError(f"Release notes do not exist: {path}")
    root = json.loads(path.read_text(encoding="utf-8"))
    if root.get("schemaVersion") != RELEASE_NOTES_SCHEMA_VERSION:
        raise ValueError("unsupported release-notes schema")
    releases = root.get("releases")
    if not isinstance(releases, list) or not releases:
        raise ValueError("release notes must contain a non-empty releases array")
    version_names: set[str] = set()
    matching: list[dict[str, object]] = []
    for release in releases:
        if not isinstance(release, dict):
            raise ValueError("each release-notes entry must be an object")
        release_version = release.get("versionName")
        if not isinstance(release_version, str) or not release_version.strip():
            raise ValueError("each release-notes entry must have a versionName")
        if release_version in version_names:
            raise ValueError(f"duplicate release-notes version {release_version}")
        version_names.add(release_version)
        notes = release.get("releaseNotes")
        if not isinstance(notes, dict):
            raise ValueError(f"release {release_version} must contain releaseNotes")
        for language in ("en", "zh-CN"):
            value = notes.get(language)
            if not isinstance(value, str) or not value.strip():
                raise ValueError(f"release {release_version} is missing {language} notes")
        if release_version == version_name:
            matching.append(release)
    if len(matching) != 1:
        raise ValueError(
            f"expected exactly one release-notes entry for {version_name}"
        )
    notes = matching[0].get("releaseNotes")
    if not isinstance(notes, dict):
        raise ValueError(f"release {version_name} must contain releaseNotes")
    notes_en = notes.get("en")
    notes_zh_cn = notes.get("zh-CN")
    assert isinstance(notes_en, str)
    assert isinstance(notes_zh_cn, str)
    return notes_en.strip(), notes_zh_cn.strip()


def main() -> None:
    parser = argparse.ArgumentParser()
    parser.add_argument("--apk", required=True, type=Path)
    parser.add_argument("--aapt", required=True, type=Path)
    parser.add_argument("--output", required=True, type=Path)
    parser.add_argument("--published-at", default=_utc_now())
    parser.add_argument("--release-notes", required=True, type=Path)
    parser.add_argument("--source-commit", required=True)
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
    notes_en, notes_zh_cn = load_release_notes(
        args.release_notes.resolve(),
        metadata.version_name,
    )
    manifest = build_manifest(
        apk_path=apk_path,
        metadata=metadata,
        published_at=args.published_at,
        notes_en=notes_en,
        notes_zh_cn=notes_zh_cn,
        source_commit=args.source_commit,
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
