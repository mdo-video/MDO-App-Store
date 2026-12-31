#!/usr/bin/env bash
# Run only in MDO's Store repository, with the existing central recovery
# key and newly approved, temporary GitHub Secrets-write token.
set -euo pipefail
umask 077
test "${GITHUB_REPOSITORY:-}" = "mdo-video/MDO-App-Store"
test -n "${SOURCE_TOKEN:-}" && test -n "${SECRETS_TOKEN:-}" && test -n "${RECOVERY_KEY:-}"
DIR=$(mktemp -d)
trap 'rm -rf "$DIR"' EXIT
printf '%s\n' "$RECOVERY_KEY" > "$DIR/recovery.pem"
unset RECOVERY_KEY
SIGN="$ANDROID_HOME/build-tools/35.0.0/apksigner"
test -x "$SIGN"
# Verify both original keys against their currently distributed APK certificates
# before writing any repository secrets. Never print key or password contents.
for APP in Conti Trading; do
  REPO="mdo-video/$APP"
  test "$(GH_TOKEN="$SOURCE_TOKEN" gh api "repos/$REPO" --jq .private)" = true
  mkdir "$DIR/$APP"
  case "$APP" in
    Conti) FIRST=v1.0.2 ;;
    Trading) FIRST=v1.0.1 ;;
    *) exit 1 ;;
  esac
  GH_TOKEN="$SOURCE_TOKEN" gh release download "$FIRST" --repo "$REPO" --pattern signing-recovery.p12 --pattern signing-password.enc --dir "$DIR/$APP"
  GH_TOKEN="$SOURCE_TOKEN" gh release download --repo "$REPO" --pattern "$APP.apk" --dir "$DIR/$APP"
  PW=$(openssl pkeyutl -decrypt -inkey "$DIR/recovery.pem" -pkeyopt rsa_padding_mode:oaep -pkeyopt rsa_oaep_md:sha256 -in "$DIR/$APP/signing-password.enc")
  test -n "$PW"
  printf '%s' "$PW" > "$DIR/$APP/password"
  export PW
  KEY_CERT=$(openssl pkcs12 -in "$DIR/$APP/signing-recovery.p12" -clcerts -nokeys -passin env:PW 2>/dev/null | openssl x509 -noout -fingerprint -sha256 | cut -d= -f2 | tr -d ':' | tr '[:upper:]' '[:lower:]')
  APK_CERT=$("$SIGN" verify --print-certs "$DIR/$APP/$APP.apk" | sed -n 's/^Signer #1 certificate SHA-256 digest: //p' | tr '[:upper:]' '[:lower:]')
  test "${#KEY_CERT}" = 64 && test "$KEY_CERT" = "$APK_CERT"
  unset PW
  printf '%s: original signing certificate verified\n' "$APP"
done
for APP in Conti Trading; do
  REPO="mdo-video/$APP"
  PREFIX=${APP^^}
  test "$(GH_TOKEN="$SOURCE_TOKEN" gh api "repos/$REPO" --jq .private)" = true
  # gh encrypts secret contents with the target repository's Actions public key.
  base64 -w0 "$DIR/$APP/signing-recovery.p12" | GH_TOKEN="$SECRETS_TOKEN" gh secret set "${PREFIX}_KEY_BASE64" --repo "$REPO"
  GH_TOKEN="$SECRETS_TOKEN" gh secret set "${PREFIX}_KEY_PASSWORD" --repo "$REPO" < "$DIR/$APP/password"
  printf '%s: encrypted app-specific signing secrets configured\n' "$APP"
done
