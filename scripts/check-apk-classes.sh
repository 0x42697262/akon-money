#!/usr/bin/env bash
# Release class guard (ADR 0032): fails unless the APK's dex has every class listed in
# scripts/apk-required-classes.txt under its original name. Native code (ONNX Runtime's JNI, JNA)
# and the platform (CameraX's manifest provider) find these classes by name, so a class R8 renamed
# or removed crashes the app at run time; debug builds are not shrunk and never show it.
# Uses dexdump from the newest $ANDROID_HOME/build-tools, else the one on PATH.
# Usage: scripts/check-apk-classes.sh APK
set -euo pipefail

repo_root="$(cd "$(dirname "$0")/.." && pwd)"
list="$repo_root/scripts/apk-required-classes.txt"

if [ "$#" -ne 1 ]; then
  echo "Usage: scripts/check-apk-classes.sh APK" >&2
  exit 1
fi
apk="$1"
if [ ! -f "$apk" ]; then
  echo "ERROR: no APK at $apk" >&2
  exit 1
fi
if [ ! -f "$list" ]; then
  echo "ERROR: no class list at $list" >&2
  exit 1
fi

dexdump=""
if [ -n "${ANDROID_HOME:-}" ] && [ -d "$ANDROID_HOME/build-tools" ]; then
  dexdump="$(find -L "$ANDROID_HOME/build-tools" -mindepth 2 -maxdepth 2 -name dexdump -type f | sort -V | tail -n1)"
fi
if [ -z "$dexdump" ]; then
  dexdump="$(command -v dexdump || true)"
fi
if [ -z "$dexdump" ]; then
  echo "ERROR: no dexdump in \$ANDROID_HOME/build-tools or on PATH" >&2
  exit 1
fi

work="$(mktemp -d)"
trap 'rm -rf "$work"' EXIT

if ! "$dexdump" "$apk" >"$work/dump" 2>"$work/err"; then
  echo "ERROR: dexdump failed on $apk:" >&2
  sed 's/^/    /' "$work/err" >&2
  exit 1
fi
sed -n "s/^  Class descriptor  : 'L\(.*\);'\$/\1/p" "$work/dump" | sort -u >"$work/present"
if [ ! -s "$work/present" ]; then
  echo "ERROR: dexdump listed no classes in $apk" >&2
  exit 1
fi

sed -e 's/#.*//' -e 's/[[:space:]]*$//' "$list" | sed '/^$/d' | sort -u >"$work/required"
comm -23 "$work/required" "$work/present" >"$work/missing"
if [ -s "$work/missing" ]; then
  echo "ERROR: $apk lacks classes that native code or the platform load by name (renamed or removed by R8?):" >&2
  sed 's/^/    /' "$work/missing" >&2
  echo "Keep them in a consumer-rules.pro (ADR 0032)." >&2
  exit 1
fi
echo "ok: $(wc -l <"$work/required") classes kept by name in $apk"
