#!/usr/bin/env bash
set -euo pipefail
OUT="$1"
ROOT=$(cd "$(dirname "$0")" && pwd)
TMP=$(mktemp -d)
trap 'rm -rf "$TMP"' EXIT
SDK="$ANDROID_HOME/platforms/android-36/android.jar"
BT="$ANDROID_HOME/build-tools/36.0.0"
mkdir -p "$TMP/classes" "$TMP/dex"
javac -source 8 -target 8 -classpath "$SDK" -d "$TMP/classes" "$ROOT/IconActivity.java"
"$BT/d8" --min-api 26 --lib "$SDK" --output "$TMP/dex" "$TMP/classes/it/mdovideo/iconrenderer/IconActivity.class"
"$BT/aapt2" link -I "$SDK" --manifest "$ROOT/AndroidManifest.xml" -o "$TMP/unsigned.apk"
(cd "$TMP/dex" && zip -q "$TMP/unsigned.apk" classes.dex)
"$BT/zipalign" -f 4 "$TMP/unsigned.apk" "$TMP/aligned.apk"
keytool -genkeypair -keystore "$TMP/debug.p12" -storetype PKCS12 -storepass ci-debug-only -keypass ci-debug-only -alias icon-ci -keyalg RSA -keysize 2048 -validity 365 -dname "CN=MDO CI Icon Renderer"
"$BT/apksigner" sign --ks "$TMP/debug.p12" --ks-pass pass:ci-debug-only --out "$OUT" "$TMP/aligned.apk"
