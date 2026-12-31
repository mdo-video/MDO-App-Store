#!/usr/bin/env bash
set -euo pipefail
python3 tools/test_catalog_policy.py
python3 tools/test_paid_release_sources.py
export AAPT="$ANDROID_HOME/build-tools/36.0.0/aapt"
export APKSIGNER="$ANDROID_HOME/build-tools/36.0.0/apksigner"
TMP=$(mktemp -d); trap 'rm -rf "$TMP"' EXIT
if gh release view catalog-v1 >/dev/null 2>&1; then
  # The v2 catalog is authoritative; for the first migration use the legacy one.
  if ! gh release download catalog-v1 --pattern catalog-v2.json --dir "$TMP"; then
    gh release download catalog-v1 --pattern catalog.json --dir "$TMP"
    mv "$TMP/catalog.json" "$TMP/catalog-v2.json"
  fi
fi
python3 -m venv "$TMP/icon-venv"
"$TMP/icon-venv/bin/python" -m pip install --disable-pip-version-check Pillow==11.3.0 CairoSVG==2.8.2
bash tools/icon-renderer/build.sh "$TMP/icon-renderer.apk"
adb install -r "$TMP/icon-renderer.apk"
"$TMP/icon-venv/bin/python" tools/build_catalog.py "$TMP/new.json" "$TMP/catalog-v2.json"
mv "$TMP/new.json" "$TMP/catalog-v2.json"
# Keep the old URL and repo allowlist: previous Store versions can still discover their own update.
python3 - "$TMP/catalog-v2.json" "$TMP/catalog.json" <<'PY'
import json,sys
legacy={"Rifornimento","PromptBox","Acqua","MDO-Skip","Share","Silent","MotionCues","Vicino","Doppia","KelvinMeter","Dimmer","Booth","TorchTest","DriveBridge","Torcia","BoothDedicheTV","BoothDediche-Android-8","MDO-App-Store"}
d=json.load(open(sys.argv[1]))
d["apps"]=[x for x in d["apps"] if x["repo"] in legacy and x.get("commercialMode") != "paid"]
assert d["apps"] and len(d["apps"])<=60
with open(sys.argv[2],"w") as f: json.dump(d,f,ensure_ascii=False,indent=2)
PY
if gh release view catalog-v1 >/dev/null 2>&1; then
  gh release upload catalog-v1 "$TMP/catalog.json" "$TMP/catalog-v2.json" --clobber
else
  gh release create catalog-v1 "$TMP/catalog.json" "$TMP/catalog-v2.json" --prerelease --latest=false --title 'Catalogo MDO' --notes 'Catalogo generato dalle release APK verificate.'
fi

# Check the uploaded copy, including the versions visible to clients.
gh release download catalog-v1 --pattern catalog-v2.json --dir "$TMP/verified"
cmp "$TMP/catalog-v2.json" "$TMP/verified/catalog-v2.json"
jq -r '.apps[] | [.name,.version,.package,.code,.sha256,.url] | @tsv' "$TMP/verified/catalog-v2.json"
