import json
import pathlib
import tempfile
import unittest
from catalog_policy import load_policy, PROTECTED
from catalog_admin import edit, edit_batch, report, NONE, inventory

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

    def test_batch_and_stale_state(self):
        def batch(changes, master="m", policy="p"):
            return {"conferma": True, "request_id": "3e5b4b01-55ac-43a8-919e-81cc92bb2312",
                    "batch": json.dumps({"masterSha": master, "policySha": policy, "changes": changes})}
        changes = [{"key": CAMERA, "visible": True, "mode": "paid", "price": "12,99"},
                   {"key": CONTROL, "visible": False, "mode": "free", "price": ""}]
        result = edit_batch(SPECS, BASE, batch(changes), "m", "p")
        self.assertEqual(result[CAMERA]["priceCents"], 1299)
        self.assertFalse(result[CONTROL]["visible"])
        self.assertFalse(result[TORCH]["visible"])
        with self.assertRaises(ValueError):
            edit_batch(SPECS, BASE, batch(changes, policy="stale"), "m", "p")
        with self.assertRaises(ValueError):
            edit_batch(SPECS, BASE, batch(changes + [changes[0]]), "m", "p")
        with self.assertRaises(ValueError):
            edit_batch(SPECS, BASE, batch([{"key": PROTECTED, "visible": False, "mode": "free", "price": ""}]), "m", "p")
    def test_batch_web_fields_must_not_mix(self):
        with self.assertRaises(ValueError):
            edit_batch(SPECS, BASE, {"batch": "{}", "request_id": "3e5b4b01-55ac-43a8-919e-81cc92bb2312", "conferma": True, "app": "TorchTest"}, "m", "p")

if __name__ == "__main__":
    unittest.main()
