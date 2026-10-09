#!/usr/bin/env python3
"""Publish one verified GeekPlay build to a Gitee Release."""

from __future__ import annotations

import argparse
import hashlib
import json
import mimetypes
import os
from pathlib import Path
import re
import time
from typing import Any
from urllib.error import HTTPError, URLError
from urllib.parse import quote, urlencode, urlparse
from urllib.request import Request, urlopen
import uuid


GITEE_API_BASE = "https://gitee.com/api/v5"
GITEE_PUBLIC_HOST = "gitee.com"
RELEASE_TAG = re.compile(r"v[0-9]+(?:\.[0-9]+){2}")
SHA256 = re.compile(r"[0-9a-f]{64}")
REQUEST_TIMEOUT_SECONDS = 60
REQUEST_MAX_ATTEMPTS = 4
UPLOAD_TIMEOUT_SECONDS = 15 * 60
UPLOAD_MAX_ATTEMPTS = 2
UPLOAD_VISIBILITY_ATTEMPTS = 3


class GiteeReleaseError(RuntimeError):
    pass


class GiteeRequestError(GiteeReleaseError):
    def __init__(self, message: str, retryable: bool) -> None:
        super().__init__(message)
        self.retryable = retryable


class GiteeClient:
    def __init__(
        self,
        owner: str,
        repo: str,
        access_token: str,
        api_base: str = GITEE_API_BASE,
    ) -> None:
        self.owner = owner
        self.repo = repo
        self.access_token = access_token
        self.api_base = api_base.rstrip("/")
        self.repository_path = f"{quote(owner, safe='')}/{quote(repo, safe='')}"

    def release_by_tag(self, tag: str) -> dict[str, Any] | None:
        return self._request_json(
            "GET",
            f"repos/{self.repository_path}/releases/tags/{quote(tag, safe='')}",
            authenticated=True,
            allow_not_found=True,
        )

    def latest_release(self, authenticated: bool) -> dict[str, Any]:
        result = self._request_json(
            "GET",
            f"repos/{self.repository_path}/releases/latest",
            authenticated=authenticated,
        )
        if result is None:
            raise GiteeReleaseError("Gitee latest release is unavailable")
        return result

    def create_release(
        self,
        tag: str,
        name: str,
        body: str,
        target_commitish: str,
    ) -> dict[str, Any]:
        result = self._request_json(
            "POST",
            f"repos/{self.repository_path}/releases",
            payload={
                "access_token": self.access_token,
                "tag_name": tag,
                "name": name,
                "body": body,
                "target_commitish": target_commitish,
                "prerelease": False,
            },
            authenticated=False,
        )
        if result is None:
            raise GiteeReleaseError("Gitee did not return the created release")
        return result

    def upload_asset(self, release_id: int, path: Path) -> dict[str, Any]:
        boundary = f"geekplay-{uuid.uuid4().hex}"
        content_type = mimetypes.guess_type(path.name)[0] or "application/octet-stream"
        body = _multipart_body(
            boundary=boundary,
            access_token=self.access_token,
            file_name=path.name,
            content_type=content_type,
            content=path.read_bytes(),
        )
        result = self._request_json(
            "POST",
            (
                f"repos/{self.repository_path}/releases/"
                f"{release_id}/attach_files"
            ),
            body=body,
            content_type=f"multipart/form-data; boundary={boundary}",
            authenticated=False,
            request_timeout_seconds=UPLOAD_TIMEOUT_SECONDS,
            max_attempts=1,
        )
        if result is None:
            raise GiteeReleaseError(f"Gitee did not return uploaded asset {path.name}")
        return result

    def list_releases(self) -> list[dict[str, Any]]:
        result = self._request_json(
            "GET",
            f"repos/{self.repository_path}/releases?per_page=100",
            authenticated=True,
        )
        if not isinstance(result, list):
            raise GiteeReleaseError("Gitee release list is invalid")
        return [item for item in result if isinstance(item, dict)]

    def delete_release(self, release_id: int) -> None:
        self._request_json(
            "DELETE",
            f"repos/{self.repository_path}/releases/{release_id}",
            authenticated=True,
            expect_json=False,
        )

    def delete_asset(self, release_id: int, asset_id: int) -> None:
        self._request_json(
            "DELETE",
            (
                f"repos/{self.repository_path}/releases/"
                f"{release_id}/attach_files/{asset_id}"
            ),
            authenticated=True,
            expect_json=False,
        )

    def download_public(self, url: str) -> bytes:
        parsed = urlparse(url)
        if parsed.scheme != "https" or parsed.hostname not in {
            GITEE_PUBLIC_HOST,
            "foruda.gitee.com",
        }:
            raise GiteeReleaseError("Gitee asset URL is not an allowed HTTPS endpoint")
        return self._request_bytes(Request(url, headers={"User-Agent": "GeekPlay-Release/1"}))

    def _request_json(
        self,
        method: str,
        path: str,
        payload: dict[str, Any] | None = None,
        body: bytes | None = None,
        content_type: str = "application/json",
        authenticated: bool = True,
        allow_not_found: bool = False,
        expect_json: bool = True,
        request_timeout_seconds: int = REQUEST_TIMEOUT_SECONDS,
        max_attempts: int = REQUEST_MAX_ATTEMPTS,
    ) -> Any:
        url = f"{self.api_base}/{path}"
        if authenticated:
            delimiter = "&" if "?" in url else "?"
            url = f"{url}{delimiter}{urlencode({'access_token': self.access_token})}"
        if payload is not None:
            body = json.dumps(payload, ensure_ascii=True).encode("utf-8")
        headers = {
            "Accept": "application/json",
            "Content-Type": content_type,
            "User-Agent": "GeekPlay-Release/1",
        }
        try:
            response = self._request_bytes(
                Request(url, data=body, headers=headers, method=method),
                allow_not_found=allow_not_found,
                request_timeout_seconds=request_timeout_seconds,
                max_attempts=max_attempts,
            )
        except GiteeRequestError as error:
            raise GiteeRequestError(
                f"Gitee API {method} {path} failed: {error}",
                retryable=error.retryable,
            ) from error
        except GiteeReleaseError as error:
            raise GiteeReleaseError(f"Gitee API {method} {path} failed: {error}") from error
        if response is None:
            return None
        if not expect_json or not response:
            return {}
        try:
            return json.loads(response.decode("utf-8"))
        except (UnicodeDecodeError, json.JSONDecodeError) as error:
            raise GiteeReleaseError(
                f"Gitee API {method} {path} returned invalid JSON",
            ) from error

    @staticmethod
    def _request_bytes(
        request: Request,
        allow_not_found: bool = False,
        request_timeout_seconds: int = REQUEST_TIMEOUT_SECONDS,
        max_attempts: int = REQUEST_MAX_ATTEMPTS,
    ) -> bytes | None:
        if request_timeout_seconds < 1 or max_attempts < 1:
            raise ValueError("Gitee request timeout and attempts must be positive")
        last_error: GiteeRequestError | None = None
        for attempt in range(max_attempts):
            try:
                with urlopen(request, timeout=request_timeout_seconds) as response:
                    return response.read()
            except HTTPError as error:
                if allow_not_found and error.code == 404:
                    return None
                last_error = GiteeRequestError(
                    f"HTTP {error.code}",
                    retryable=error.code >= 500,
                )
                if not last_error.retryable:
                    break
            except (URLError, TimeoutError) as error:
                last_error = GiteeRequestError(str(error), retryable=True)
            if attempt < max_attempts - 1:
                time.sleep(2**attempt)
        raise last_error or GiteeRequestError("request failed", retryable=True)


def publish_release(
    client: GiteeClient,
    tag: str,
    target_commitish: str,
    source_commit: str,
    apk_path: Path,
    manifest_path: Path,
) -> dict[str, Any]:
    manifest = _validate_local_release(tag, apk_path, manifest_path)
    release = client.release_by_tag(tag)
    if release is None:
        notes = manifest["releaseNotes"]
        body = (
            f"{notes['zh-CN']}\n\n"
            f"---\n\n{notes['en']}\n\n"
            f"GitHub source commit: {source_commit}\n"
            f"SHA-256: {manifest['sha256']}"
        )
        release = client.create_release(
            tag=tag,
            name=f"GeekPlay {manifest['versionName']}",
            body=body,
            target_commitish=target_commitish,
        )
    release_id = _release_id(release)
    expected_assets = (
        (apk_path.name, apk_path),
        ("latest.json", manifest_path),
    )
    for asset_name, local_path in expected_assets:
        asset = _find_asset(release, asset_name)
        if asset is None:
            release, asset = _upload_or_reconcile_asset(
                client=client,
                release_id=release_id,
                tag=tag,
                asset_name=asset_name,
                local_path=local_path,
            )
        _verify_public_asset(client, asset, local_path, client.owner, client.repo, tag)

    latest = client.latest_release(authenticated=False)
    if latest.get("tag_name") != tag:
        raise GiteeReleaseError(f"Gitee latest release is not {tag}")
    for asset_name, local_path in expected_assets:
        asset = _find_asset(latest, asset_name)
        if asset is None:
            raise GiteeReleaseError(f"Gitee latest release omitted {asset_name}")
        _verify_public_asset(client, asset, local_path, client.owner, client.repo, tag)
    return {
        "releaseId": release_id,
        "tag": tag,
        "apkFile": apk_path.name,
        "sha256": manifest["sha256"],
        "sizeBytes": manifest["sizeBytes"],
    }


def _upload_or_reconcile_asset(
    client: GiteeClient,
    release_id: int,
    tag: str,
    asset_name: str,
    local_path: Path,
) -> tuple[dict[str, Any], dict[str, Any]]:
    last_error: GiteeRequestError | None = None
    for upload_attempt in range(UPLOAD_MAX_ATTEMPTS):
        try:
            client.upload_asset(release_id, local_path)
            last_error = None
        except GiteeRequestError as error:
            last_error = error

        for visibility_attempt in range(UPLOAD_VISIBILITY_ATTEMPTS):
            release = client.release_by_tag(tag)
            if release is None:
                raise GiteeReleaseError("Gitee release disappeared after asset upload")
            asset = _find_asset(release, asset_name)
            if asset is not None:
                return release, asset
            if visibility_attempt < UPLOAD_VISIBILITY_ATTEMPTS - 1:
                time.sleep(2**visibility_attempt)

        if last_error is None:
            raise GiteeReleaseError(
                f"Gitee asset {asset_name} is unavailable after upload",
            )
        if not last_error.retryable:
            raise last_error
        if upload_attempt < UPLOAD_MAX_ATTEMPTS - 1:
            time.sleep(2**upload_attempt)
    raise last_error or GiteeReleaseError(
        f"Gitee asset {asset_name} is unavailable after upload",
    )


def prune_releases(
    client: GiteeClient,
    keep: int,
) -> list[int]:
    if keep < 1:
        raise GiteeReleaseError("Gitee retention must keep at least one release")
    releases = [
        release
        for release in client.list_releases()
        if (
            isinstance(release.get("tag_name"), str)
            and RELEASE_TAG.fullmatch(release["tag_name"])
            and not release.get("prerelease", False)
        )
    ]
    releases.sort(
        key=lambda release: (
            str(release.get("created_at", "")),
            _release_id(release),
        ),
        reverse=True,
    )
    stale_ids = [_release_id(release) for release in releases[keep:]]
    for release_id in stale_ids:
        client.delete_release(release_id)
    retained = [
        release
        for release in client.list_releases()
        if (
            isinstance(release.get("tag_name"), str)
            and RELEASE_TAG.fullmatch(release["tag_name"])
            and not release.get("prerelease", False)
        )
    ]
    if len(retained) > keep:
        raise GiteeReleaseError(
            f"Gitee retention failed: {len(retained)} releases remain",
        )
    return stale_ids


def remove_release_asset(
    client: GiteeClient,
    tag: str,
    asset_name: str,
) -> bool:
    if not RELEASE_TAG.fullmatch(tag):
        raise GiteeReleaseError("Invalid release tag")
    release = client.release_by_tag(tag)
    if release is None:
        return False
    asset = _find_asset(release, asset_name)
    if asset is None:
        return False
    asset_id = asset.get("id")
    if not isinstance(asset_id, int) or asset_id <= 0:
        raise GiteeReleaseError(f"Gitee asset {asset_name} has no valid ID")
    client.delete_asset(_release_id(release), asset_id)
    refreshed = client.release_by_tag(tag)
    if refreshed is None:
        raise GiteeReleaseError("Gitee release disappeared after asset deletion")
    if _find_asset(refreshed, asset_name) is not None:
        raise GiteeReleaseError(f"Gitee asset {asset_name} remains after deletion")
    return True


def _validate_local_release(
    tag: str,
    apk_path: Path,
    manifest_path: Path,
) -> dict[str, Any]:
    if not RELEASE_TAG.fullmatch(tag):
        raise GiteeReleaseError("Invalid release tag")
    if not apk_path.is_file() or not manifest_path.is_file():
        raise GiteeReleaseError("Release APK or manifest is missing")
    manifest = json.loads(manifest_path.read_text(encoding="utf-8"))
    if tag != f"v{manifest.get('versionName')}":
        raise GiteeReleaseError("Release tag does not match manifest version")
    if manifest.get("apkFile") != apk_path.name:
        raise GiteeReleaseError("Release APK name does not match manifest")
    if manifest.get("sizeBytes") != apk_path.stat().st_size:
        raise GiteeReleaseError("Release APK size does not match manifest")
    actual_sha256 = _sha256(apk_path)
    if not SHA256.fullmatch(str(manifest.get("sha256", ""))):
        raise GiteeReleaseError("Release manifest SHA-256 is invalid")
    if manifest["sha256"] != actual_sha256:
        raise GiteeReleaseError("Release APK SHA-256 does not match manifest")
    notes = manifest.get("releaseNotes")
    if not isinstance(notes, dict) or not all(
        isinstance(notes.get(language), str) and notes[language].strip()
        for language in ("en", "zh-CN")
    ):
        raise GiteeReleaseError("Release notes are incomplete")
    return manifest


def _find_asset(
    release: dict[str, Any],
    name: str,
) -> dict[str, Any] | None:
    matches = [
        asset
        for asset in release.get("assets", [])
        if isinstance(asset, dict) and asset.get("name") == name
    ]
    if len(matches) > 1:
        raise GiteeReleaseError(f"Gitee release contains duplicate {name} assets")
    return matches[0] if matches else None


def _verify_public_asset(
    client: GiteeClient,
    asset: dict[str, Any],
    local_path: Path,
    owner: str,
    repo: str,
    tag: str,
) -> None:
    url = asset.get("browser_download_url")
    expected_url = f"https://gitee.com/{owner}/{repo}/releases/download/{tag}/{local_path.name}"
    if url != expected_url:
        raise GiteeReleaseError(f"Gitee asset URL is invalid for {local_path.name}")
    downloaded = client.download_public(url)
    if len(downloaded) != local_path.stat().st_size:
        raise GiteeReleaseError(f"Gitee asset size differs for {local_path.name}")
    if hashlib.sha256(downloaded).hexdigest() != _sha256(local_path):
        raise GiteeReleaseError(f"Gitee asset bytes differ for {local_path.name}")


def _release_id(release: dict[str, Any]) -> int:
    release_id = release.get("id")
    if not isinstance(release_id, int) or release_id <= 0:
        raise GiteeReleaseError("Gitee release ID is invalid")
    return release_id


def _multipart_body(
    boundary: str,
    access_token: str,
    file_name: str,
    content_type: str,
    content: bytes,
) -> bytes:
    delimiter = f"--{boundary}\r\n".encode("ascii")
    return b"".join(
        (
            delimiter,
            b'Content-Disposition: form-data; name="access_token"\r\n\r\n',
            access_token.encode("utf-8"),
            b"\r\n",
            delimiter,
            (
                'Content-Disposition: form-data; name="file"; '
                f'filename="{file_name}"\r\n'
            ).encode("utf-8"),
            f"Content-Type: {content_type}\r\n\r\n".encode("ascii"),
            content,
            b"\r\n",
            f"--{boundary}--\r\n".encode("ascii"),
        ),
    )


def _sha256(path: Path) -> str:
    digest = hashlib.sha256()
    with path.open("rb") as stream:
        for chunk in iter(lambda: stream.read(1024 * 1024), b""):
            digest.update(chunk)
    return digest.hexdigest()


def main() -> None:
    parser = argparse.ArgumentParser()
    parser.add_argument("--owner", required=True)
    parser.add_argument("--repo", required=True)
    parser.add_argument("--token-env", default="GITEE_ACCESS_TOKEN")
    subparsers = parser.add_subparsers(dest="command", required=True)

    publish = subparsers.add_parser("publish")
    publish.add_argument("--tag", required=True)
    publish.add_argument("--target-commitish", required=True)
    publish.add_argument("--source-commit", required=True)
    publish.add_argument("--apk", required=True, type=Path)
    publish.add_argument("--manifest", required=True, type=Path)

    prune = subparsers.add_parser("prune")
    prune.add_argument("--keep", required=True, type=int)

    remove_asset = subparsers.add_parser("remove-asset")
    remove_asset.add_argument("--tag", required=True)
    remove_asset.add_argument("--name", required=True)

    args = parser.parse_args()
    token = os.environ.get(args.token_env, "")
    if not token:
        raise SystemExit(f"Missing Gitee token environment variable: {args.token_env}")
    client = GiteeClient(args.owner, args.repo, token)
    if args.command == "publish":
        result = publish_release(
            client=client,
            tag=args.tag,
            target_commitish=args.target_commitish,
            source_commit=args.source_commit,
            apk_path=args.apk,
            manifest_path=args.manifest,
        )
        print(json.dumps(result, sort_keys=True))
    elif args.command == "prune":
        deleted = prune_releases(client, args.keep)
        print(json.dumps({"deletedReleaseIds": deleted}, sort_keys=True))
    else:
        removed = remove_release_asset(
            client=client,
            tag=args.tag,
            asset_name=args.name,
        )
        print(json.dumps({"assetName": args.name, "removed": removed}, sort_keys=True))


if __name__ == "__main__":
    main()
