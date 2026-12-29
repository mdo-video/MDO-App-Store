"""Owner-managed catalog publication rules. Missing rules retain legacy free visibility; paid apps stay discoverable."""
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
    # Paid apps remain discoverable; the client gates installation on entitlement.
    # Private apps remain excluded entirely.
    return rule["visible"] and rule["mode"] != "private"

# Preserve the legacy URL shape without publishing any genuine download link.
# Old Android versions accept this path but no release is created at this tag.
LOCKED_TAG = "mdo-license-required"

def public_entry(entry):
    row = dict(entry)
    if row.get("commercialMode") == "paid":
        row["url"] = f"https://github.com/mdo-video/{row['repo']}/releases/download/{LOCKED_TAG}/unavailable.apk"
    elif f"/releases/download/{LOCKED_TAG}/" in row["url"]:
        raise ValueError("Cannot publish a free app without a verified download")
    return row
