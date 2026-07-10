#!/usr/bin/env bash
# semantic-release @exec prepareCmd. Runs AFTER @semantic-release/npm bumps the
# version in package.json (tauri.conf.json inherits it, and `tauri android build`
# turns that into the Android versionName). Executed inside `nix develop` (the
# full shell), so the Rust android target, NDK, JDK and the Android SDK env
# (ANDROID_HOME / NDK_HOME / GRADLE_OPTS) are all set.
#
# Arg $1 = release version (passed as ${nextRelease.version} from .releaserc.json),
# used to name the artifact. Falls back to the package.json version if run by hand.
set -euo pipefail

version="${1:-$(node -p "require('./package.json').version")}"

# Keep the Rust crate version in sync with the release. semantic-release only
# bumps package.json by default; without this, src-tauri/Cargo.toml (and thus
# env!("CARGO_PKG_VERSION") / the compile line) stays stuck at 0.1.0. Only the
# first `version = "..."` line is the [package] version (deps use inline forms).
sed -i "0,/^version = \".*\"/s//version = \"$version\"/" src-tauri/Cargo.toml

# Materialize the release keystore + signing props from CI secrets. Without them
# the gradle config falls back to unsigned (see gen/android/app/build.gradle.kts).
# storeFile is resolved relative to gen/android (rootProject).
if [ -n "${ANDROID_KEYSTORE_B64:-}" ]; then
  # CI path: materialize the keystore from the base64 secret.
  echo "$ANDROID_KEYSTORE_B64" | base64 -d > src-tauri/gen/android/release.keystore
  cat > src-tauri/gen/android/keystore.properties <<EOF
storeFile=release.keystore
storePassword=${ANDROID_KEYSTORE_PASSWORD}
keyAlias=${ANDROID_KEY_ALIAS}
keyPassword=${ANDROID_KEY_PASSWORD}
EOF
elif [ -f src-tauri/gen/android/keystore.properties ]; then
  # Local path: keystore already present (e.g. from `android-keygen`).
  echo "using existing gen/android/keystore.properties for signing."
else
  echo "WARNING: no keystore (ANDROID_KEYSTORE_B64 unset, no keystore.properties) -> building UNSIGNED." >&2
fi

pnpm build                                        # frontend (vite)
pnpm tauri android build --target aarch64 --apk   # arm64-only signed APK

# Rename the generic gradle output (app-universal-release[-unsigned].apk) to a
# descriptive, versioned name for the release. dist/ is gitignored.
apk=$(find src-tauri/gen/android/app/build/outputs/apk -type f -name '*release*.apk' | head -n1)
if [ -z "$apk" ]; then
  echo "ERROR: no release APK found under gen/android/app/build/outputs/apk" >&2
  exit 1
fi
suffix=""
case "$apk" in *-unsigned.apk) suffix="-unsigned" ;; esac
mkdir -p dist
dest="dist/akon-money-${version}-android-arm64-release${suffix}.apk"
cp -f "$apk" "$dest"
echo "packaged: $dest"

# Fail loudly if the release artifact isn't signed, rather than shipping an
# unusable APK. apksigner lives in the SDK build-tools (not on PATH by default).
sdk="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-}}"
apksigner=$(find "$sdk/build-tools" -name apksigner 2>/dev/null | sort | tail -n1)
if [ -z "$apksigner" ]; then
  echo "ERROR: apksigner not found under $sdk/build-tools" >&2
  exit 1
fi
if [ -n "$suffix" ] || ! "$apksigner" verify "$dest" >/dev/null 2>&1; then
  echo "ERROR: $dest is NOT signed. Generate a keystore first with 'android-keygen'" >&2
  echo "       (or set ANDROID_KEYSTORE_B64 in CI), then re-run." >&2
  exit 1
fi
echo "signature verified: $dest"
