#!/usr/bin/env bash
# Signs an unsigned release APK with the release key from apps/android/keystore.properties, then
# refuses the debug key and any certificate but the release one. The only place a release is signed.
# Usage: scripts/sign-apk.sh UNSIGNED_APK OUT_APK
set -euo pipefail

repo_root="$(cd "$(dirname "$0")/.." && pwd)"

if [ -z "${IN_NIX_SHELL:-}" ]; then
  exec nix --extra-experimental-features 'nix-command flakes' develop "$repo_root" --command bash "$0" "$@"
fi

if [ "$#" != 2 ]; then
  echo "Usage: scripts/sign-apk.sh UNSIGNED_APK OUT_APK" >&2
  exit 1
fi
unsigned_apk="$1"
out_apk="$2"
if [ ! -f "$unsigned_apk" ]; then
  echo "ERROR: no unsigned APK at $unsigned_apk" >&2
  exit 1
fi

expected_cert_prefix="${AKON_CERT_SHA256_PREFIX:-63ffb0808bd91818}"
android_dir="$repo_root/apps/android"
props="$android_dir/keystore.properties"
if [ ! -f "$props" ]; then
  echo "ERROR: apps/android/keystore.properties is missing; the release key is required." >&2
  exit 1
fi

property() {
  sed -n "s/^[[:space:]]*$1[[:space:]]*[=:][[:space:]]*//p" "$props" | awk 'NR == 1'
}
store_file="$(property storeFile)"
store_password="$(property storePassword)"
key_alias="$(property keyAlias)"
key_password="$(property keyPassword)"
for name in storeFile storePassword keyAlias keyPassword; do
  if [ -z "$(property "$name")" ]; then
    echo "ERROR: apps/android/keystore.properties has no $name" >&2
    exit 1
  fi
done
if [[ "$store_file" != /* ]]; then
  store_file="$android_dir/$store_file"
fi
if [ ! -f "$store_file" ]; then
  echo "ERROR: the keystore named by apps/android/keystore.properties is missing: $store_file" >&2
  exit 1
fi

build_tools="$(find -L "$ANDROID_HOME/build-tools" -mindepth 1 -maxdepth 1 -type d | sort -V | tail -n1)"
work_dir="$(mktemp -d)"
trap 'rm -rf "$work_dir"' EXIT
aligned="$work_dir/aligned.apk"
signed="$work_dir/signed.apk"

"$build_tools/zipalign" -P 16 -f 4 "$unsigned_apk" "$aligned"
AKON_KS_PASS="$store_password" AKON_KEY_PASS="$key_password" "$build_tools/apksigner" sign \
  --ks "$store_file" --ks-key-alias "$key_alias" --ks-pass env:AKON_KS_PASS --key-pass env:AKON_KEY_PASS \
  --out "$signed" "$aligned"

certs="$("$build_tools/apksigner" verify --print-certs "$signed")"
if grep -q "CN=Android Debug" <<<"$certs"; then
  echo "ERROR: $unsigned_apk was signed with the debug key" >&2
  exit 1
fi
digest="$(sed -n 's/^.*certificate SHA-256 digest: //p' <<<"$certs" | awk 'NR == 1')"
if [[ "$digest" != "$expected_cert_prefix"* ]]; then
  echo "ERROR: $unsigned_apk was signed by an unexpected certificate (SHA-256 ${digest:0:16}…)" >&2
  exit 1
fi

badging="$("$build_tools/aapt2" dump badging "$signed" | awk 'NR == 1')"
mv -f "$signed" "$out_apk"
echo "signed: $out_apk"
echo "$badging"
grep -m1 "certificate DN:" <<<"$certs"
echo "certificate SHA-256 digest: ${digest:0:16}…"
