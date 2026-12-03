import hashlib
from pathlib import Path
import tempfile
import unittest
from unittest.mock import patch
import zipfile

from verify_release import verify_manifest, verify_package


class VerifyReleaseTest(unittest.TestCase):
    def test_rejects_wrong_source_package_or_bytes(self):
        with tempfile.TemporaryDirectory() as directory:
            apk = Path(directory) / "geekplay-1.0.0.apk"
            apk.write_bytes(b"apk")
            manifest = {"schemaVersion": 1, "sourceCommit": "a" * 40, "packageName": "com.geekplay",
                        "versionName": "1.0.0", "apkFile": apk.name, "sizeBytes": 3,
                        "sha256": hashlib.sha256(b"apk").hexdigest()}
            verify_manifest(apk, manifest, "v1.0.0", "a" * 40)
            for field, value in [("sourceCommit", "b" * 40), ("packageName", "com.example.other"),
                                 ("versionName", "1.0.1"), ("sizeBytes", 4), ("sha256", "0" * 64)]:
                with self.assertRaises(ValueError):
                    verify_manifest(apk, manifest | {field: value}, "v1.0.0", "a" * 40)

    def test_checks_signer_and_private_asset_allowlist(self):
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            apk = root / "geekplay-1.0.0.apk"
            for name in ["identity.pk8", "certificate.p7b"]:
                (root / name).write_bytes(b"fixture")
            with zipfile.ZipFile(apk, "w") as archive:
                archive.writestr("assets/offline-mfi/identity.pk8", b"fixture")
                archive.writestr("assets/offline-mfi/certificate.p7b", b"fixture")
            manifest = {"packageName": "com.geekplay", "versionName": "1.0.0", "versionCode": 2001, "minSdk": 21}
            outputs = ["package: name='com.geekplay' versionCode='2001' versionName='1.0.0'\nsdkVersion:'21'",
                       "Signer #1 certificate SHA-256 digest: " + "a" * 64]
            with patch("verify_release.subprocess.check_output", side_effect=outputs):
                verify_package(apk, manifest, Path("aapt"), Path("apksigner"), "a" * 64, root)
            with patch("verify_release.subprocess.check_output", side_effect=outputs), self.assertRaisesRegex(ValueError, "signing certificate"):
                verify_package(apk, manifest, Path("aapt"), Path("apksigner"), "b" * 64, root)
            with zipfile.ZipFile(apk, "a") as archive:
                archive.writestr("assets/signing.jks", b"not allowed")
            with patch("verify_release.subprocess.check_output", side_effect=outputs), self.assertRaisesRegex(ValueError, "signing keys"):
                verify_package(apk, manifest, Path("aapt"), Path("apksigner"), "a" * 64, root)
