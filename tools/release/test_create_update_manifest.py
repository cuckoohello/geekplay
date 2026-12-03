import hashlib
from pathlib import Path
import tempfile
import unittest

from tools.release.create_update_manifest import (
    ApkMetadata,
    build_manifest,
    load_release_notes,
    parse_badging,
)


class CreateUpdateManifestTest(unittest.TestCase):
    def test_parses_aapt_badging(self) -> None:
        metadata = parse_badging(
            "\n".join(
                [
                    "package: name='com.geekplay' versionCode='102' "
                    "versionName='0.2.92' compileSdkVersion='37'",
                    "sdkVersion:'21'",
                    "targetSdkVersion:'37'",
                ]
            )
        )

        self.assertEqual(
            ApkMetadata(
                package_name="com.geekplay",
                version_code=102,
                version_name="0.2.92",
                min_sdk=21,
            ),
            metadata,
        )

    def test_rejects_incomplete_badging(self) -> None:
        with self.assertRaisesRegex(ValueError, "minimum SDK"):
            parse_badging(
                "package: name='com.geekplay' "
                "versionCode='102' versionName='0.2.92'"
            )

    def test_builds_schema_one_manifest_from_apk(self) -> None:
        with tempfile.TemporaryDirectory() as directory:
            apk = Path(directory) / "geekplay-0.2.92.apk"
            apk.write_bytes(b"signed-apk")

            manifest = build_manifest(
                apk_path=apk,
                metadata=ApkMetadata(
                    package_name="com.geekplay",
                    version_code=102,
                    version_name="0.2.92",
                    min_sdk=21,
                ),
                published_at="2026-10-09T02:00:00Z",
                notes_en=" Secure update checks. ",
                notes_zh_cn=" 安全检查更新。 ",
                source_commit="a" * 40,
            )

        self.assertEqual(1, manifest["schemaVersion"])
        self.assertEqual("a" * 40, manifest["sourceCommit"])
        self.assertEqual("com.geekplay", manifest["packageName"])
        self.assertEqual(102, manifest["versionCode"])
        self.assertEqual("0.2.92", manifest["versionName"])
        self.assertEqual(21, manifest["minSdk"])
        self.assertEqual("geekplay-0.2.92.apk", manifest["apkFile"])
        self.assertEqual(hashlib.sha256(b"signed-apk").hexdigest(), manifest["sha256"])
        self.assertEqual(len(b"signed-apk"), manifest["sizeBytes"])
        self.assertEqual(
            {"en": "Secure update checks.", "zh-CN": "安全检查更新。"},
            manifest["releaseNotes"],
        )

    def test_rejects_non_utc_timestamp(self) -> None:
        with tempfile.TemporaryDirectory() as directory:
            apk = Path(directory) / "app.apk"
            apk.write_bytes(b"apk")

            with self.assertRaisesRegex(ValueError, "explicit UTC"):
                build_manifest(
                    apk_path=apk,
                    metadata=ApkMetadata("com.geekplay", 102, "0.2.92", 21),
                    published_at="2026-10-09T02:00:00+08:00",
                    notes_en="",
                    notes_zh_cn="",
                    source_commit="a" * 40,
                )

    def test_loads_exact_version_from_embedded_release_notes(self) -> None:
        with tempfile.TemporaryDirectory() as directory:
            notes = Path(directory) / "geekplay-release-notes.json"
            notes.write_text(
                """
                {
                  "schemaVersion": 1,
                  "releases": [
                    {
                      "versionName": "0.2.94",
                      "releaseNotes": {
                        "en": " Current changes. ",
                        "zh-CN": " 当前版本变更。 "
                      }
                    },
                    {
                      "versionName": "0.2.93",
                      "releaseNotes": {
                        "en": " Previous changes. ",
                        "zh-CN": " 上一版本变更。 "
                      }
                    }
                  ]
                }
                """,
                encoding="utf-8",
            )

            self.assertEqual(
                ("Current changes.", "当前版本变更。"),
                load_release_notes(notes, "0.2.94"),
            )

    def test_rejects_missing_or_duplicate_release_note_version(self) -> None:
        with tempfile.TemporaryDirectory() as directory:
            notes = Path(directory) / "geekplay-release-notes.json"
            notes.write_text(
                """
                {
                  "schemaVersion": 1,
                  "releases": [
                    {
                      "versionName": "0.2.94",
                      "releaseNotes": {"en": "One", "zh-CN": "一"}
                    },
                    {
                      "versionName": "0.2.94",
                      "releaseNotes": {"en": "Two", "zh-CN": "二"}
                    }
                  ]
                }
                """,
                encoding="utf-8",
            )

            with self.assertRaisesRegex(ValueError, "duplicate"):
                load_release_notes(notes, "0.2.94")
            notes.write_text(
                """
                {
                  "schemaVersion": 1,
                  "releases": [
                    {
                      "versionName": "0.2.94",
                      "releaseNotes": {"en": "One", "zh-CN": "一"}
                    }
                  ]
                }
                """,
                encoding="utf-8",
            )
            with self.assertRaisesRegex(ValueError, "exactly one"):
                load_release_notes(notes, "0.2.93")


if __name__ == "__main__":
    unittest.main()
