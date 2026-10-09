from __future__ import annotations

import hashlib
import json
from pathlib import Path
import tempfile
import unittest
from unittest.mock import patch

from scripts.publish_gitee_release import (
    GiteeClient,
    GiteeRequestError,
    GiteeReleaseError,
    UPLOAD_TIMEOUT_SECONDS,
    _multipart_body,
    prune_releases,
    publish_release,
    remove_release_asset,
)


class PublishGiteeReleaseTest(unittest.TestCase):
    def test_publishes_apk_before_manifest_and_verifies_latest_release(self) -> None:
        with tempfile.TemporaryDirectory() as directory:
            apk, manifest = write_release_files(Path(directory))
            client = FakeGiteeClient()

            result = publish_release(
                client=client,
                tag="v0.2.95",
                target_commitish="master",
                source_commit="a" * 40,
                apk_path=apk,
                manifest_path=manifest,
            )

        self.assertEqual(["geekplay-0.2.95.apk", "latest.json"], client.uploads)
        self.assertEqual("v0.2.95", result["tag"])
        self.assertEqual(hashlib.sha256(APK_BYTES).hexdigest(), result["sha256"])
        self.assertEqual(APK_BYTES, client.files["geekplay-0.2.95.apk"])
        self.assertEqual(1, client.latest_reads)

    def test_reuses_identical_assets_without_uploading(self) -> None:
        with tempfile.TemporaryDirectory() as directory:
            apk, manifest = write_release_files(Path(directory))
            client = FakeGiteeClient()
            client.create_release(
                tag="v0.2.95",
                name="GeekPlay 0.2.95",
                body="existing",
                target_commitish="master",
            )
            client.add_asset(apk.name, apk.read_bytes())
            client.add_asset("latest.json", manifest.read_bytes())

            publish_release(
                client=client,
                tag="v0.2.95",
                target_commitish="master",
                source_commit="a" * 40,
                apk_path=apk,
                manifest_path=manifest,
            )

        self.assertEqual([], client.uploads)

    def test_rejects_existing_asset_with_different_bytes(self) -> None:
        with tempfile.TemporaryDirectory() as directory:
            apk, manifest = write_release_files(Path(directory))
            client = FakeGiteeClient()
            client.create_release(
                tag="v0.2.95",
                name="GeekPlay 0.2.95",
                body="existing",
                target_commitish="master",
            )
            client.add_asset(apk.name, b"different")

            with self.assertRaisesRegex(
                GiteeReleaseError,
                "Gitee asset size differs",
            ):
                publish_release(
                    client=client,
                    tag="v0.2.95",
                    target_commitish="master",
                    source_commit="a" * 40,
                    apk_path=apk,
                    manifest_path=manifest,
                )

    def test_recovers_when_timed_out_upload_was_completed_by_gitee(self) -> None:
        with tempfile.TemporaryDirectory() as directory:
            apk, manifest = write_release_files(Path(directory))
            client = TimeoutAfterPersistingAssetClient()

            with patch("scripts.publish_gitee_release.time.sleep"):
                publish_release(
                    client=client,
                    tag="v0.2.95",
                    target_commitish="master",
                    source_commit="a" * 40,
                    apk_path=apk,
                    manifest_path=manifest,
                )

        self.assertEqual(1, client.uploads.count(apk.name))
        self.assertEqual(
            ["geekplay-0.2.95.apk", "latest.json"],
            client.uploads,
        )

    def test_retries_retryable_upload_only_after_release_has_no_asset(self) -> None:
        with tempfile.TemporaryDirectory() as directory:
            apk, manifest = write_release_files(Path(directory))
            client = RetryOnceUploadClient()

            with patch("scripts.publish_gitee_release.time.sleep"):
                publish_release(
                    client=client,
                    tag="v0.2.95",
                    target_commitish="master",
                    source_commit="a" * 40,
                    apk_path=apk,
                    manifest_path=manifest,
                )

        self.assertEqual(2, client.uploads.count(apk.name))
        self.assertEqual(
            ["geekplay-0.2.95.apk", "geekplay-0.2.95.apk", "latest.json"],
            client.uploads,
        )

    def test_does_not_retry_nonretryable_upload_error(self) -> None:
        with tempfile.TemporaryDirectory() as directory:
            apk, manifest = write_release_files(Path(directory))
            client = NonRetryableUploadClient()

            with patch("scripts.publish_gitee_release.time.sleep"):
                with self.assertRaisesRegex(GiteeRequestError, "HTTP 401"):
                    publish_release(
                        client=client,
                        tag="v0.2.95",
                        target_commitish="master",
                        source_commit="a" * 40,
                        apk_path=apk,
                        manifest_path=manifest,
                    )

        self.assertEqual([apk.name], client.uploads)

    def test_upload_uses_one_long_timeout_request(self) -> None:
        with tempfile.TemporaryDirectory() as directory:
            asset = Path(directory) / "geekplay-0.2.95.apk"
            asset.write_bytes(APK_BYTES)
            client = RecordingUploadClient()

            client.upload_asset(95, asset)

        self.assertEqual(UPLOAD_TIMEOUT_SECONDS, client.request_timeout_seconds)
        self.assertEqual(15 * 60, UPLOAD_TIMEOUT_SECONDS)
        self.assertEqual(1, client.max_attempts)

    def test_removes_only_requested_release_asset(self) -> None:
        client = FakeGiteeClient()
        client.create_release(
            tag="v0.2.95",
            name="GeekPlay 0.2.95",
            body="existing",
            target_commitish="master",
        )
        client.add_asset("geekplay-0.2.95.apk", APK_BYTES)
        client.add_asset("geekplay-0.2.95.json", b"stale")
        client.add_asset("latest.json", b"canonical")

        removed = remove_release_asset(
            client=client,
            tag="v0.2.95",
            asset_name="geekplay-0.2.95.json",
        )

        self.assertTrue(removed)
        self.assertEqual(
            {"geekplay-0.2.95.apk", "latest.json"},
            set(client.files),
        )

    def test_does_not_delete_missing_release_asset(self) -> None:
        client = FakeGiteeClient()

        removed = remove_release_asset(
            client=client,
            tag="v0.2.95",
            asset_name="geekplay-0.2.95.json",
        )

        self.assertFalse(removed)

    def test_prunes_only_stable_release_versions_after_newest_three(self) -> None:
        client = FakeGiteeClient()
        client.releases = [
            release(95, "v0.2.95", "2026-10-09T05:00:00+08:00"),
            release(94, "v0.2.94", "2026-10-09T04:00:00+08:00"),
            release(93, "v0.2.93", "2026-10-09T03:00:00+08:00"),
            release(92, "v0.2.92", "2026-10-09T02:00:00+08:00"),
            release(1, "manual", "2026-10-09T06:00:00+08:00"),
        ]

        deleted = prune_releases(client, keep=3)

        self.assertEqual([92], deleted)
        self.assertEqual([92], client.deleted_release_ids)
        self.assertEqual(
            {"v0.2.95", "v0.2.94", "v0.2.93", "manual"},
            {item["tag_name"] for item in client.releases},
        )

    def test_rejects_manifest_that_does_not_match_apk(self) -> None:
        with tempfile.TemporaryDirectory() as directory:
            apk, manifest = write_release_files(Path(directory))
            data = json.loads(manifest.read_text(encoding="utf-8"))
            data["sha256"] = "0" * 64
            manifest.write_text(json.dumps(data), encoding="utf-8")

            with self.assertRaisesRegex(
                GiteeReleaseError,
                "SHA-256 does not match",
            ):
                publish_release(
                    client=FakeGiteeClient(),
                    tag="v0.2.95",
                    target_commitish="master",
                    source_commit="a" * 40,
                    apk_path=apk,
                    manifest_path=manifest,
                )

    def test_multipart_body_contains_token_and_file(self) -> None:
        body = _multipart_body(
            boundary="boundary",
            access_token="secret-token",
            file_name="latest.json",
            content_type="application/json",
            content=b"{}",
        )

        self.assertIn(b'name="access_token"', body)
        self.assertIn(b"secret-token", body)
        self.assertIn(b'filename="latest.json"', body)
        self.assertTrue(body.endswith(b"--boundary--\r\n"))


class FakeGiteeClient:
    owner = "cuckoohello"
    repo = "geekplay-releases"

    def __init__(self) -> None:
        self.releases: list[dict] = []
        self.files: dict[str, bytes] = {}
        self.uploads: list[str] = []
        self.deleted_release_ids: list[int] = []
        self.latest_reads = 0
        self.next_asset_id = 1

    def release_by_tag(self, tag: str) -> dict | None:
        return next(
            (item for item in self.releases if item["tag_name"] == tag),
            None,
        )

    def latest_release(self, authenticated: bool) -> dict:
        self.latest_reads += 1
        if not self.releases:
            raise GiteeReleaseError("no releases")
        return sorted(
            self.releases,
            key=lambda item: (item["created_at"], item["id"]),
            reverse=True,
        )[0]

    def create_release(
        self,
        tag: str,
        name: str,
        body: str,
        target_commitish: str,
    ) -> dict:
        created = release(95, tag, "2026-10-09T05:00:00+08:00")
        self.releases.append(created)
        return created

    def upload_asset(self, release_id: int, path: Path) -> dict:
        self.uploads.append(path.name)
        return self.add_asset(path.name, path.read_bytes())

    def add_asset(self, name: str, content: bytes) -> dict:
        asset = {
            "id": self.next_asset_id,
            "name": name,
            "browser_download_url": (
                "https://gitee.com/cuckoohello/geekplay-releases/"
                f"releases/download/v0.2.95/{name}"
            ),
        }
        self.next_asset_id += 1
        target = next(item for item in self.releases if item["id"] == 95)
        target["assets"].append(asset)
        self.files[name] = content
        return asset

    def download_public(self, url: str) -> bytes:
        name = url.rsplit("/", 1)[-1]
        return self.files[name]

    def list_releases(self) -> list[dict]:
        return list(self.releases)

    def delete_release(self, release_id: int) -> None:
        self.deleted_release_ids.append(release_id)
        self.releases = [
            item for item in self.releases if item["id"] != release_id
        ]

    def delete_asset(self, release_id: int, asset_id: int) -> None:
        target = next(item for item in self.releases if item["id"] == release_id)
        asset = next(item for item in target["assets"] if item["id"] == asset_id)
        target["assets"] = [
            item for item in target["assets"] if item["id"] != asset_id
        ]
        self.files.pop(asset["name"])


class TimeoutAfterPersistingAssetClient(FakeGiteeClient):
    def __init__(self) -> None:
        super().__init__()
        self.failed = False

    def upload_asset(self, release_id: int, path: Path) -> dict:
        self.uploads.append(path.name)
        if not self.failed and path.name.endswith(".apk"):
            self.failed = True
            self.add_asset(path.name, path.read_bytes())
            raise GiteeRequestError("write timed out", retryable=True)
        return self.add_asset(path.name, path.read_bytes())


class RetryOnceUploadClient(FakeGiteeClient):
    def __init__(self) -> None:
        super().__init__()
        self.failed = False

    def upload_asset(self, release_id: int, path: Path) -> dict:
        self.uploads.append(path.name)
        if not self.failed and path.name.endswith(".apk"):
            self.failed = True
            raise GiteeRequestError("write timed out", retryable=True)
        return self.add_asset(path.name, path.read_bytes())


class NonRetryableUploadClient(FakeGiteeClient):
    def upload_asset(self, release_id: int, path: Path) -> dict:
        self.uploads.append(path.name)
        raise GiteeRequestError("HTTP 401", retryable=False)


class RecordingUploadClient(GiteeClient):
    def __init__(self) -> None:
        super().__init__(
            owner="cuckoohello",
            repo="geekplay-releases",
            access_token="test-token",
        )
        self.request_timeout_seconds: int | None = None
        self.max_attempts: int | None = None

    def _request_json(self, *args, **kwargs) -> dict:
        self.request_timeout_seconds = kwargs["request_timeout_seconds"]
        self.max_attempts = kwargs["max_attempts"]
        return {}


APK_BYTES = b"signed-apk"


def write_release_files(directory: Path) -> tuple[Path, Path]:
    apk = directory / "geekplay-0.2.95.apk"
    apk.write_bytes(APK_BYTES)
    manifest = directory / "latest.json"
    manifest.write_text(
        json.dumps(
            {
                "schemaVersion": 1,
                "packageName": "com.shihab.geekplay",
                "versionCode": 105,
                "versionName": "0.2.95",
                "minSdk": 21,
                "apkFile": apk.name,
                "sha256": hashlib.sha256(APK_BYTES).hexdigest(),
                "sizeBytes": len(APK_BYTES),
                "publishedAt": "2026-10-09T08:00:00Z",
                "releaseNotes": {
                    "en": "Dual-source updates.",
                    "zh-CN": "双源更新。",
                },
            },
        ),
        encoding="utf-8",
    )
    return apk, manifest


def release(
    release_id: int,
    tag: str,
    created_at: str,
) -> dict:
    return {
        "id": release_id,
        "tag_name": tag,
        "created_at": created_at,
        "prerelease": False,
        "assets": [],
    }


if __name__ == "__main__":
    unittest.main()
