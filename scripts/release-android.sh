#!/usr/bin/env bash
# Release build of the Kotlin app (D-49): unsigned arm64 APK in dist/, signed by scripts/sign-apk.sh, and an
# annotated tag vVERSION on HEAD. Runs scripts/check.sh first unless --skip-checks; --unsigned stops before signing.
# With --skip-checks, AKON_SKIP_CHECKS_REASON (if set) is added to the warning, e.g. which CI run already passed.
# Usage: scripts/release-android.sh VERSION [--no-tag] [--skip-checks] [--unsigned]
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
sign_release=1
for option in "$@"; do
  case "$option" in
    --no-tag) tag_release=0 ;;
    --skip-checks) run_checks=0 ;;
    --unsigned) sign_release=0 ;;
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

if [ "$sign_release" = 0 ] && [ "$tag_release" = 1 ]; then
  echo "--unsigned: not tagging; an unsigned build is never tagged"
  tag_release=0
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

android_dir="$repo_root/apps/android"
if [ "$sign_release" = 1 ] && [ ! -f "$android_dir/keystore.properties" ]; then
  echo "ERROR: apps/android/keystore.properties is missing; the release key is required (or use --unsigned)." >&2
  exit 1
fi

if [ "$run_checks" = 1 ]; then
  "$repo_root/scripts/check.sh"
else
  echo "WARNING: --skip-checks given; releasing without scripts/check.sh${AKON_SKIP_CHECKS_REASON:+: $AKON_SKIP_CHECKS_REASON}" >&2
fi

no_keystore="/dev/null/no-keystore.properties"
apk_dir="$android_dir/app/build/outputs/apk/release"
rm -f "$apk_dir/app-release.apk" "$apk_dir/app-release-unsigned.apk"
# The sync server's URL and pinned key (public values): from the environment when set (in CI, the
# repository variables AKON_SYNC_SERVER_URL and AKON_SYNC_SERVER_KEY, ADR 0031), else Gradle's own.
sync_server=()
if [ -n "${AKON_SYNC_SERVER_URL:-}" ]; then
  sync_server+=(-Pakon.syncServerUrl="$AKON_SYNC_SERVER_URL")
fi
if [ -n "${AKON_SYNC_SERVER_KEY:-}" ]; then
  sync_server+=(-Pakon.syncServerKey="$AKON_SYNC_SERVER_KEY")
fi
(cd "$android_dir" && ./gradlew --no-daemon -q \
  -Pakon.version="$version" -Pakon.abis=arm64-v8a -Pakon.keystoreProperties="$no_keystore" \
  "${sync_server[@]}" :app:assembleRelease)

if [ -e "$apk_dir/app-release.apk" ]; then
  echo "ERROR: Gradle signed $apk_dir/app-release.apk; the release build must not see a key" >&2
  exit 1
fi
apk="$apk_dir/app-release-unsigned.apk"
if [ ! -f "$apk" ]; then
  echo "ERROR: no unsigned release APK at $apk" >&2
  exit 1
fi
# The release class guard (ADR 0032): R8 must keep every class native code or the platform load by name.
"$repo_root/scripts/check-apk-classes.sh" "$apk"

mkdir -p dist
unsigned="dist/akon-money-${version}-android-arm64-unsigned.apk"
cp -f "$apk" "$unsigned"
echo "built: $unsigned"
if [ "$sign_release" = 0 ]; then
  exit 0
fi

dest="dist/akon-money-${version}-android-arm64.apk"
signing="$("$repo_root/scripts/sign-apk.sh" "$unsigned" "$dest")"
echo "$signing"
digest="$(sed -n 's/^certificate SHA-256 digest: //p' <<<"$signing")"

if [ "$tag_release" = 1 ]; then
  git tag -a "$tag" -m "akon-money $version" -m "Signed arm64 APK: $(basename "$dest") (certificate SHA-256 $digest)"
  echo "tagged: $tag on $(git rev-parse --short HEAD) (push it with: git push origin $tag)"
fi
