import json
import pathlib
import tempfile
import unittest
from catalog_policy import key, load_policy, publishable

SPECS = [
    {"repo": "MDO-App-Store", "name": "MDO App Store", "assets": {"store.apk": "MDO App Store", "ai.apk": "MDO AI"}},
    {"repo": "TorchTest", "name": "TorchTest"},
    {"repo": "Booth", "name": "Booth", "assets": {"camera.apk": "Booth Camera", "control.apk": "Booth Control"}},
    {"repo": "MDO-Tools", "name": "InTempo", "assets": {"Jarvis.apk": "Jarvis", "InTempo.apk": "InTempo"}},
]

class PolicyTests(unittest.TestCase):
    def load(self, rules):
        with tempfile.TemporaryDirectory() as d:
            p = pathlib.Path(d) / "policy.json"
            p.write_text(json.dumps({"schema": 1, "apps": rules}))
            return load_policy(p, SPECS)

    def test_default_and_hidden(self):
        rules = self.load({"TorchTest/TorchTest": {"visible": False, "mode": "free"}})
        self.assertFalse(publishable(rules, "TorchTest", "TorchTest"))
        self.assertTrue(publishable(rules, "Booth", "Booth Camera"))

    def test_paid_visible_private_excluded(self):
        rules = self.load({
            "Booth/Booth Camera": {"visible": True, "mode": "paid", "priceCents": 999},
            "Booth/Booth Control": {"visible": True, "mode": "private"}
        })
        self.assertTrue(publishable(rules, "Booth", "Booth Camera"))
        self.assertFalse(publishable(rules, "Booth", "Booth Control"))

    def test_independent_variants(self):
        rules = self.load({"Booth/Booth Camera": {"visible": False, "mode": "free"}})
        self.assertTrue(publishable(rules, "Booth", "Booth Control"))
        self.assertFalse(publishable(rules, "Booth", "Booth Camera"))

    def test_alias_and_freemium(self):
        rules = self.load({"MDO-Tools/InTempo": {"visible": True, "mode": "freemium"}})
        self.assertEqual(key("MDO-Tools", "Jarvis"), key("MDO-Tools", "InTempo"))
        self.assertTrue(publishable(rules, "MDO-Tools", "Jarvis"))

    def test_protect_ota(self):
        with self.assertRaises(ValueError):
            self.load({"MDO-App-Store/MDO App Store": {"visible": False, "mode": "free"}})

    def test_invalid_price(self):
        with self.assertRaises(ValueError):
            self.load({"TorchTest/TorchTest": {"visible": True, "mode": "paid", "priceCents": -1}})

if __name__ == "__main__":
    unittest.main()
