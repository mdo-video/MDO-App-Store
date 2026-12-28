import json
import pathlib
import tempfile
import unittest
from catalog_policy import load_policy, PROTECTED
from catalog_admin import edit, report, NONE, inventory

ROOT = pathlib.Path(__file__).parent
SPECS = json.loads((ROOT / "apps.json").read_text())
TORCH = "TorchTest/TorchTest"
CAMERA = "Booth/Booth Camera"
CONTROL = "Booth/Booth Control"
BASE = {TORCH: {"visible": False, "mode": "free"}}

class AdminTests(unittest.TestCase):
    def edit(self, inputs, rules=BASE):
        return edit(SPECS, rules, inputs)
    def test_listing_read_only(self):
        self.assertEqual(self.edit({"app": NONE}), BASE)
        r = report(SPECS, BASE)
        self.assertIn("A pagamento (0)", r)
        self.assertIn("Nascoste (1)", r)
        self.assertIn("TorchTest", r)
    def test_must_confirm(self):
        with self.assertRaises(ValueError):
            self.edit({"app": "TorchTest", "visibilita": "Mostra"})
    def test_no_target(self):
        with self.assertRaises(ValueError):
            self.edit({"app": NONE, "visibilita": "Mostra", "conferma": True})
    def test_restore_and_preserve(self):
        self.assertEqual(self.edit({"app": "TorchTest", "visibilita": "Mostra", "conferma": "true"}), {})
        r = self.edit({"app": "Booth Camera", "visibilita": "Nascondi", "conferma": True})
        self.assertEqual(r[TORCH], BASE[TORCH])
        self.assertFalse(r[CAMERA]["visible"])
        self.assertNotIn(CONTROL, r)
    def test_paid(self):
        r = self.edit({"app": "Booth Camera", "tipo": "A pagamento", "prezzo": "9,99", "conferma": True})
        self.assertEqual(r[CAMERA], {"visible": True, "mode": "paid", "priceCents": 999})
        self.assertIn("9,99 €", report(SPECS, r))
        self.assertEqual(self.edit({"app": "Booth Camera", "tipo": "Gratuita", "conferma": True}, r), BASE)
        with tempfile.TemporaryDirectory() as d:
            p = pathlib.Path(d) / "policy.json"
            p.write_text(json.dumps({"schema": 1, "apps": r}))
            self.assertEqual(load_policy(p, SPECS), r)
    def test_invalid_inputs(self):
        for inputs in [{"app": "Non esiste", "visibilita": "Nascondi"}, {"app": "Booth Camera", "tipo": "A pagamento", "prezzo": "10000,01"}, {"app": "Booth Camera", "prezzo": "9,99"}, {"app": "Booth Camera", "tipo": "A pagamento", "prezzo": "-2"}, {"app": "Booth Camera", "tipo": "non valida"}]:
            with self.assertRaises(ValueError):
                self.edit(dict(inputs, conferma=True))
    def test_store_protected(self):
        with self.assertRaises(ValueError):
            self.edit({"app": "MDO App Store", "visibilita": "Nascondi", "conferma": True})
        self.assertIn(PROTECTED, inventory(SPECS))
    def test_new_app_fallback(self):
        r = self.edit({"app": NONE, "altra_app": "TorchTest/TorchTest", "visibilita": "Mostra", "conferma": True})
        self.assertEqual(r, {})

if __name__ == "__main__":
    unittest.main()
