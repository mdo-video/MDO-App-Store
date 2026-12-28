"""Owner-managed catalog publication rules. Missing rules retain legacy free visibility."""
import json

MODES = {"free", "freemium", "paid", "private"}
PROTECTED = "MDO-App-Store/MDO App Store"

def key(repo, name):
    return repo + "/" + ("InTempo" if repo == "MDO-Tools" and name == "Jarvis" else name)

def spec_labels(spec):
    return list(dict.fromkeys(spec.get("assets", {}).values())) or [spec["name"]]

def load_policy(path, specs):
    doc = json.loads(path.read_text())
    if doc.get("schema") != 1 or not isinstance(doc.get("apps"), dict):
        raise ValueError("Invalid catalog policy schema")
    known = {key(s["repo"], name) for s in specs for name in spec_labels(s)}
    rules = doc["apps"]
    for k, rule in rules.items():
        if k not in known or not isinstance(rule, dict):
            raise ValueError("Unknown catalog rule: " + k)
        if type(rule.get("visible")) is not bool or rule.get("mode") not in MODES:
            raise ValueError("Invalid catalog rule: " + k)
        price = rule.get("priceCents")
        if price is not None and (type(price) is not int or not 1 <= price <= 1_000_000):
            raise ValueError("Invalid price: " + k)
        if k == PROTECTED and (not rule["visible"] or rule["mode"] != "free"):
            raise ValueError("MDO App Store must remain free and visible for OTA")
    return rules

def publishable(rules, repo, name):
    rule = rules.get(key(repo, name), {"visible": True, "mode": "free"})
    # Paid/private apps are deliberately excluded from PUBLIC downloadable
    # catalog until payment, entitlement and controlled distribution exist.
    return rule["visible"] and rule["mode"] in ("free", "freemium")
