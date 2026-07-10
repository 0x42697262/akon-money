#!/usr/bin/env bash
# semantic-release @exec prepareCmd. Runs AFTER @semantic-release/npm bumps the
# version in package.json (tauri.conf.json inherits it, and `tauri android build`
# turns that into the Android versionName). Executed inside `nix develop` (the
# full shell), so the Rust android target, NDK, JDK and the Android SDK env
# (ANDROID_HOME / NDK_HOME / GRADLE_OPTS) are all set.
set -euo pipefail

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
