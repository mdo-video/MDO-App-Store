"""Server-side admin for the MDO catalog. Only the workflow accepts mutation requests."""
import json
import os
import pathlib
import re
from decimal import Decimal
from catalog_policy import key, spec_labels, load_policy, publishable, PROTECTED

ROOT = pathlib.Path(__file__).resolve().parent
NONE = "Consulta tutte le app"

def inventory(specs):
    return {key(s["repo"], name): key(s["repo"], name).split("/", 1)[1]
            for s in specs for name in spec_labels(s)}

def boolean(value):
    return value is True or value == "true"

def select_app(apps, inputs):
    label = inputs.get("altra_app", "").strip()
    if not label:
        label = inputs.get("app", NONE)
    if label == NONE:
        return None
    if label in apps:
        return label
    matches = [k for k, name in apps.items() if name == label]
    if len(matches) != 1:
        raise ValueError("Applicazione non riconosciuta. Usa il nome esatto o repository/nome.")
    return matches[0]

def edit(specs, rules, inputs):
    apps = inventory(specs)
    target = select_app(apps, inputs)
    visibility = inputs.get("visibilita", "Mantieni")
    classification = inputs.get("tipo", "Mantieni")
    raw = inputs.get("prezzo", "").strip()
    allowed_v = {"Mantieni": None, "Mostra": True, "Nascondi": False}
    allowed_m = {"Mantieni": None, "Gratuita": "free", "Freemium": "freemium",
                 "A pagamento": "paid", "Privata": "private"}
    if visibility not in allowed_v or classification not in allowed_m:
        raise ValueError("Impostazione non valida.")
    if visibility == "Mantieni" and classification == "Mantieni" and not raw:
        return dict(rules)
    if not target:
        raise ValueError("Seleziona un'app da modificare.")
    if not boolean(inputs.get("conferma", False)):
        raise ValueError("Spunta Conferma prima di modificare il catalogo.")
    if target == PROTECTED:
        raise ValueError("MDO App Store deve rimanere sempre pubblico e gratuito per gli aggiornamenti.")
    row = dict(rules.get(target, {"visible": True, "mode": "free"}))
    if allowed_v[visibility] is not None:
        row["visible"] = allowed_v[visibility]
    if allowed_m[classification] is not None:
        row["mode"] = allowed_m[classification]
    if raw.lower() == "nessuno":
        row.pop("priceCents", None)
    elif raw:
        if row["mode"] not in ("paid", "freemium"):
            raise ValueError("Il prezzo è ammesso solo per app a pagamento o freemium.")
        if not re.fullmatch(r"[0-9]{1,5}([.,][0-9]{1,2})?", raw):
            raise ValueError("Prezzo non valido. Esempio: 9,99.")
        cents = int(Decimal(raw.replace(",", ".")) * 100)
        if not 1 <= cents <= 1_000_000:
            raise ValueError("Il prezzo deve essere tra 0,01 e 10.000 euro.")
        row["priceCents"] = cents
    if row["mode"] not in ("paid", "freemium"):
        row.pop("priceCents", None)
    if row == {"visible": True, "mode": "free"}:
        result = dict(rules)
        result.pop(target, None)
        return result
    return dict(rules, **{target: row})

def report(specs, rules):
    groups = {"Gratuite e freemium": [], "A pagamento": [], "Nascoste": [], "Private": []}
    for app_key, name in sorted(inventory(specs).items(), key=lambda item: item[1].casefold()):
        row = rules.get(app_key, {"visible": True, "mode": "free"})
        mode = row["mode"]
        public = publishable(rules, *app_key.split("/", 1))
        if mode == "private":
            group = "Private"
        elif mode == "paid":
            group = "A pagamento"
        elif not row["visible"]:
            group = "Nascoste"
        else:
            group = "Gratuite e freemium"
        cents = row.get("priceCents")
        price = f"{cents // 100},{cents % 100:02d} €" if cents is not None else "—"
        status = "Abilitata nel catalogo" if public else "Esclusa dal download pubblico"
        if not row["visible"] and group != "Nascoste":
            status += " · nascosta"
        mode_label = {"free": "Gratuita", "freemium": "Freemium", "paid": "A pagamento", "private": "Privata"}[mode]
        groups[group].append((name, mode_label, price, status))
    lines = ["# MDO Store Manager", "", "Configurazione globale del catalogo: le app abilitate devono avere una release APK valida per apparire. Non attiva acquisti o licenze.", ""]
    for group, rows in groups.items():
        lines.append(f"## {group} ({len(rows)})")
        if not rows:
            lines += ["Nessuna app.", ""]
            continue
        lines += ["| App | Tipo | Prezzo indicativo | Stato |", "| --- | --- | --- | --- |"]
        lines += ["| " + " | ".join(x.replace("|", "\\|").replace("\n", " ") for x in row) + " |" for row in rows]
        lines.append("")
    return "\n".join(lines)

def main():
    # The job already checks immutable GitHub identity and the main ref before checkout.
    p = ROOT / "catalog_policy.json"
    specs = json.loads((ROOT / "apps.json").read_text())
    rules = load_policy(p, specs)
    payload = json.loads(pathlib.Path(os.environ["GITHUB_EVENT_PATH"]).read_text())
    inputs = payload.get("inputs") or {}
    updated = edit(specs, rules, inputs)
    changed = updated != rules
    if changed:
        candidate = p.with_suffix(".tmp")
        try:
            candidate.write_text(json.dumps({"schema": 1, "apps": updated}, ensure_ascii=False, indent=2, sort_keys=True) + "\n")
            load_policy(candidate, specs)
            candidate.replace(p)
        finally:
            candidate.unlink(missing_ok=True)
    republish = boolean(inputs.get("ripubblica", False))
    if republish and not boolean(inputs.get("conferma", False)):
        raise ValueError("Conferma la ripubblicazione.")
    with open(os.environ["GITHUB_OUTPUT"], "a") as out:
        out.write("changed=" + str(changed).lower() + "\n")
        out.write("publish=" + str(changed or republish).lower() + "\n")
    with open(os.environ["GITHUB_STEP_SUMMARY"], "a") as summary:
        summary.write(report(specs, updated) + "\n")

if __name__ == "__main__":
    main()
