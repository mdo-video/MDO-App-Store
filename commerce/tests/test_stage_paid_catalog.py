"""Tests for fail-closed paid APK staging (no network or real credentials)."""
import hashlib
import pathlib
import sys
import tempfile
import unittest
from unittest.mock import patch

sys.path.insert(0, str(pathlib.Path(__file__).resolve().parents[1] / "tools"))
import stage_paid_catalog as stage

APK = b"example signed APK fixture"
SHA = hashlib.sha256(APK).hexdigest()
SIGNER = "b" * 64
APP = {"repo": "Doppia", "name": "Doppia", "package": "it.mdo.doppia", "code": 58,
       "version": "1.19.58", "bytes": len(APK), "sha256": SHA, "signer": SIGNER,
       "commercialMode": "paid", "priceCents": 1499}
SPEC = {"repo": "Doppia", "name": "Doppia", "assets": {"Doppia.apk": "Doppia"}}
POLICY = {"schema": 1, "apps": {"Doppia/Doppia": {"mode": "paid", "visible": True, "priceCents": 1499}}}
ASSET = {"name": "Doppia.apk", "digest": "sha256:" + SHA, "size": len(APK)}


class TestStage(unittest.TestCase):
    def test_paid_entry_and_key(self):
        rows = stage.entries(POLICY, {"schema": 1, "apps": [APP]}, [SPEC])
        self.assertEqual(rows, [(APP, SPEC)])
        self.assertEqual(stage.key_for(APP), "it.mdo.doppia/58-" + SHA + ".apk")

    def test_reject_stale_price(self):
        with self.assertRaises(ValueError):
            stage.entries(POLICY, {"schema": 1, "apps": [dict(APP, priceCents=999)]}, [SPEC])

    def test_reject_missing_duplicate_or_hidden(self):
        for apps in ([], [APP, APP]):
            with self.assertRaises(ValueError):
                stage.entries(POLICY, {"schema": 1, "apps": apps}, [SPEC])
        hidden = {"schema": 1, "apps": {"Doppia/Doppia": {"mode": "paid", "visible": False, "priceCents": 1499}}}
        with self.assertRaises(ValueError):
            stage.entries(hidden, {"schema": 1, "apps": [APP]}, [SPEC])

    def test_find_only_matching_stable_asset(self):
        releases = [
            {"tag_name": "draft", "draft": True, "assets": [ASSET]},
            {"tag_name": "preview", "prerelease": True, "assets": [ASSET]},
            {"tag_name": "new", "assets": [dict(ASSET, digest="sha256:"+"c"*64)]},
            {"tag_name": "verified", "assets": [ASSET]},
        ]
        self.assertEqual(stage.locate_asset(APP, SPEC, releases), ("verified", "Doppia.apk"))
        with self.assertRaises(ValueError):
            stage.locate_asset(APP, SPEC, releases[:-1])

    def test_verify_identity_and_signature(self):
        badge = "package: name='it.mdo.doppia' versionCode='58' versionName='1.19.58'"
        valid = "Signer #1 certificate SHA-256 digest: " + SIGNER
        with tempfile.TemporaryDirectory() as td:
            p = pathlib.Path(td) / "Doppia.apk"
            p.write_bytes(APK)
            with patch.object(stage.subprocess, "check_output", side_effect=[badge, valid]):
                stage.verify_apk(p, APP, "aapt", "apksigner")
            with patch.object(stage.subprocess, "check_output", side_effect=[badge, "Signer #1 certificate SHA-256 digest: " + "c"*64]):
                with self.assertRaises(ValueError):
                    stage.verify_apk(p, APP, "aapt", "apksigner")
            with self.assertRaises(ValueError):
                stage.verify_apk(p, dict(APP, sha256="d"*64), "aapt", "apksigner")


if __name__ == "__main__":
    unittest.main()
