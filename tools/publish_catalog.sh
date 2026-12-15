#!/usr/bin/env bash
set -euo pipefail
export AAPT="$ANDROID_HOME/build-tools/36.0.0/aapt"
export APKSIGNER="$ANDROID_HOME/build-tools/36.0.0/apksigner"
TMP=$(mktemp -d); trap 'rm -rf "$TMP"' EXIT
if gh release view catalog-v1 >/dev/null 2>&1; then
  gh release download catalog-v1 --pattern catalog.json --dir "$TMP"
fi
python3 -m venv "$TMP/icon-venv"
"$TMP/icon-venv/bin/python" -m pip install --disable-pip-version-check Pillow==11.3.0 CairoSVG==2.8.2
bash tools/icon-renderer/build.sh "$TMP/icon-renderer.apk"
adb install -r "$TMP/icon-renderer.apk"
"$TMP/icon-venv/bin/python" tools/build_catalog.py "$TMP/new.json" "$TMP/catalog.json"
mv "$TMP/new.json" "$TMP/catalog.json"
if gh release view catalog-v1 >/dev/null 2>&1; then
  gh release upload catalog-v1 "$TMP/catalog.json" --clobber
else
  gh release create catalog-v1 "$TMP/catalog.json" --prerelease --latest=false --title 'Catalogo MDO v1' --notes 'Catalogo generato dalle release APK verificate.'
fi
