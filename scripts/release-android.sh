#!/usr/bin/env bash
# Local release build of the Kotlin app (D-49): signed arm64 APK in dist/.
# Usage: scripts/release-android.sh [version]   (default 0.4.0)
set -euo pipefail

repo_root="$(cd "$(dirname "$0")/.." && pwd)"
cd "$repo_root"

if [ -z "${IN_NIX_SHELL:-}" ]; then
  exec nix --extra-experimental-features 'nix-command flakes' develop --command bash "$0" "$@"
fi

version="${1:-0.4.0}"
if ! [[ "$version" =~ ^[0-9]+\.[0-9]+\.[0-9]+$ ]]; then
  echo "ERROR: version must be MAJOR.MINOR.PATCH, got '$version'" >&2
  exit 1
fi

expected_cert_prefix="${AKON_CERT_SHA256_PREFIX:-63ffb0808bd91818}"
android_dir="$repo_root/apps/android"
if [ ! -f "$android_dir/keystore.properties" ]; then
  echo "ERROR: apps/android/keystore.properties is missing; the release key is required." >&2
  exit 1
fi

(cd "$android_dir" && ./gradlew --no-daemon -q \
  -Pakon.version="$version" -Pakon.abis=arm64-v8a :app:assembleRelease)

apk="$android_dir/app/build/outputs/apk/release/app-release.apk"
if [ ! -f "$apk" ]; then
  echo "ERROR: no signed release APK at $apk (unsigned build?)" >&2
  exit 1
fi

mkdir -p dist
dest="dist/akon-money-${version}-android-arm64.apk"
cp -f "$apk" "$dest"

build_tools="$(find -L "$ANDROID_HOME/build-tools" -mindepth 1 -maxdepth 1 -type d | sort -V | tail -n1)"
certs="$("$build_tools/apksigner" verify --print-certs "$dest")"
if grep -q "CN=Android Debug" <<<"$certs"; then
  echo "ERROR: $dest is signed with the debug key" >&2
  exit 1
fi
digest="$(sed -n 's/^.*certificate SHA-256 digest: //p' <<<"$certs" | awk 'NR == 1')"
if [[ "$digest" != "$expected_cert_prefix"* ]]; then
  echo "ERROR: $dest is signed by an unexpected certificate (SHA-256 ${digest:0:16}…)" >&2
  exit 1
fi

badging="$("$build_tools/aapt2" dump badging "$dest" | awk 'NR == 1')"
echo "packaged: $dest"
echo "$badging"
grep -m1 "certificate DN:" <<<"$certs"
echo "certificate SHA-256 digest: ${digest:0:16}…"
