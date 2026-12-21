#!/usr/bin/env bash
# One-time: create the Android release keystore and set the four GitHub secrets the release workflow reads.
# You run this (it prompts for passwords; nothing is printed or written except the keystore file).
# BACK UP the keystore and both passwords: every future update must be signed with this same key.
set -euo pipefail
REPO="${REPO:-hencydsouza/osmo-core}"
DIR="${OSMO_KEY_DIR:-$HOME/.osmo-release}"
KS="$DIR/osmo-release.jks"
ALIAS="${OSMO_KEY_ALIAS:-osmo}"
[ -e "$KS" ] && { echo "$KS already exists; refusing to overwrite. Move it first." >&2; exit 1; }
mkdir -p "$DIR" && chmod 700 "$DIR"
read -r -s -p "Keystore password (min 6 chars): " STORE_PW; echo
read -r -s -p "Key password (Enter = same as keystore): " KEY_PW; echo
KEY_PW="${KEY_PW:-$STORE_PW}"
keytool -genkeypair -v -keystore "$KS" -alias "$ALIAS" -keyalg RSA -keysize 4096 -validity 10000 \
  -storepass "$STORE_PW" -keypass "$KEY_PW" -dname "CN=Osmo, O=Osmo" >/dev/null
chmod 600 "$KS"
base64 < "$KS" | tr -d '\n' | gh secret set OSMO_KEYSTORE_B64 -R "$REPO"
printf %s "$STORE_PW" | gh secret set OSMO_KEYSTORE_PASSWORD -R "$REPO"
printf %s "$ALIAS" | gh secret set OSMO_KEY_ALIAS -R "$REPO"
printf %s "$KEY_PW" | gh secret set OSMO_KEY_PASSWORD -R "$REPO"
echo "Done. Keystore: $KS (alias: $ALIAS). Back it up with both passwords. Then: git tag app-v0.1.0 && git push origin app-v0.1.0"
