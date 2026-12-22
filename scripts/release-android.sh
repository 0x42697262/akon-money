#!/usr/bin/env bash
# Local release build of the Kotlin app (D-49): signed arm64 APK in dist/ and an annotated tag vVERSION on HEAD.
# Runs scripts/check.sh first unless --skip-checks is given.
# Usage: scripts/release-android.sh VERSION [--no-tag] [--skip-checks]
set -euo pipefail

repo_root="$(cd "$(dirname "$0")/.." && pwd)"
cd "$repo_root"

if [ -z "${IN_NIX_SHELL:-}" ]; then
  exec nix --extra-experimental-features 'nix-command flakes' develop --command bash "$0" "$@"
fi

version="${1:-}"
if [[ "$version" == -* ]]; then
  echo "ERROR: VERSION must be the first argument, got option '$version'" >&2
  exit 1
fi
shift || true
tag_release=1
run_checks=1
for option in "$@"; do
  case "$option" in
    --no-tag) tag_release=0 ;;
    --skip-checks) run_checks=0 ;;
    *)
      echo "ERROR: unknown option '$option'" >&2
      exit 1
      ;;
  esac
done
if ! [[ "$version" =~ ^[0-9]+\.[0-9]+\.[0-9]+$ ]]; then
  echo "ERROR: version must be MAJOR.MINOR.PATCH, got '$version'" >&2
  exit 1
fi

tag="v$version"
if [ "$tag_release" = 1 ]; then
  if [ -n "$(git status --porcelain --untracked-files=no)" ]; then
    echo "ERROR: tracked files have uncommitted changes; commit them before tagging $tag" >&2
    exit 1
  fi
  if git rev-parse -q --verify "refs/tags/$tag" >/dev/null; then
    echo "ERROR: tag $tag already exists" >&2
    exit 1
  fi
fi

expected_cert_prefix="${AKON_CERT_SHA256_PREFIX:-63ffb0808bd91818}"
android_dir="$repo_root/apps/android"
if [ ! -f "$android_dir/keystore.properties" ]; then
  echo "ERROR: apps/android/keystore.properties is missing; the release key is required." >&2
  exit 1
fi

if [ "$run_checks" = 1 ]; then
  "$repo_root/scripts/check.sh"
else
  echo "WARNING: --skip-checks given; releasing without scripts/check.sh" >&2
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

if [ "$tag_release" = 1 ]; then
  git tag -a "$tag" -m "akon-money $version" -m "Signed arm64 APK: $(basename "$dest") (certificate SHA-256 ${digest:0:16}…)"
  echo "tagged: $tag on $(git rev-parse --short HEAD) (push it with: git push origin $tag)"
fi
