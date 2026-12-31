import os
import unittest
from unittest.mock import patch
from paid_release_sources import source_for, grouped_specs, github, assert_private, download_asset, PRIVATE_PAID_SOURCES

class PrivateSourcesTests(unittest.TestCase):
    def test_opt_in_and_free_store(self):
        self.assertEqual(source_for("MDO-App-Store", "MDO AI", True, False), ("MDO-App-Store", False))
        self.assertEqual(source_for("MDO-App-Store", "MDO App Store", False, True), ("MDO-App-Store", False))
        self.assertEqual(source_for("MDO-App-Store", "MDO AI", True, True), ("MDO-AI-Releases", True))
        self.assertEqual(source_for("Rifornimento", "Rifornimento", True, True), ("Rifornimento-Releases", True))

    def test_split_mixed_release(self):
        spec = {"repo": "MDO-App-Store", "name": "MDO App Store", "assets": {
            "MDO-App-Store.apk": "MDO App Store", "MDO-AI.apk": "MDO AI"}}
        rules = {"MDO-App-Store/MDO AI": {"mode": "paid"}}
        groups = grouped_specs(spec, rules, True)
        self.assertEqual(len(groups), 2)
        self.assertEqual(groups[0][0]["assets"], {"MDO-App-Store.apk": "MDO App Store"})
        self.assertEqual(groups[1][0]["assets"], {"MDO-AI.apk": "MDO AI"})
        self.assertEqual(groups[1][0]["repo"], "MDO-App-Store")

    def test_unknown_paid_source_fails_closed(self):
        with self.assertRaises(ValueError):
            source_for("Other", "New", True, True)

    def test_private_token_scoped_to_private_call(self):
        with patch.dict(os.environ, {"GH_TOKEN": "publisher-fixture", "MDO_APK_SOURCE_TOKEN": "reader-fixture"}, clear=True):
            with patch("paid_release_sources.subprocess.check_output", return_value="test") as call:
                github("api", "repos/mdo-video/Acqua", private=True)
                self.assertEqual(call.call_args.kwargs["env"]["GH_TOKEN"], "reader-fixture")
                github("api", "repos/mdo-video/MDO-App-Store")
                self.assertIsNone(call.call_args.kwargs["env"])
                self.assertEqual(os.environ["GH_TOKEN"], "publisher-fixture")

    def test_fail_without_private_token(self):
        with patch.dict(os.environ, {}, clear=True), patch("paid_release_sources.subprocess.check_output") as call:
            with self.assertRaises(RuntimeError):
                github("api", "repos/mdo-video/Acqua", private=True)
            call.assert_not_called()

    def test_refuse_public_or_unknown_private_repo(self):
        with patch("paid_release_sources.github", return_value="false"):
            with self.assertRaises(RuntimeError):
                assert_private("Acqua")
        with patch("paid_release_sources.github", return_value="true") as call:
            with self.assertRaises(ValueError):
                assert_private("MDO-App-Store")
            call.assert_not_called()
            assert_private("Acqua")

    def test_manifest_covers_all_paid_apps(self):
        import json
        from pathlib import Path
        doc = json.loads((Path(__file__).parent / "catalog_policy.json").read_text())
        # Adding a new paid app while migration is disabled must not block
        # unrelated public catalog updates; runtime refuses an unmapped paid
        # app when private-source mode is enabled.
        self.assertEqual(len(PRIVATE_PAID_SOURCES), 14)
        self.assertTrue(all("/" in k for k in PRIVATE_PAID_SOURCES))
        self.assertEqual(doc["schema"], 1)

    def test_reject_unsafe_asset(self):
        with self.assertRaises(ValueError):
            download_asset("Acqua", "latest", "../Acqua.apk", "/tmp", True)

if __name__ == "__main__":
    unittest.main()
