#!/usr/bin/env bash
# Release class guard (ADR 0032): fails unless the APK's dex has every class and member listed in
# scripts/apk-required-classes.txt and scripts/apk-required-onnxruntime.txt under its original name
# (a member line is "class name" or "class name descriptor"). Native code (ONNX Runtime's JNI, JNA)
# and the platform (CameraX's manifest provider) find these by name, so a class or member R8 renamed
# or removed crashes the app at run time; debug builds are not shrunk and never show it.
# Uses dexdump from the newest $ANDROID_HOME/build-tools, else the one on PATH.
# Usage: scripts/check-apk-classes.sh APK
set -euo pipefail
export LC_ALL=C

repo_root="$(cd "$(dirname "$0")/.." && pwd)"
lists=("$repo_root/scripts/apk-required-classes.txt" "$repo_root/scripts/apk-required-onnxruntime.txt")

if [ "$#" -ne 1 ]; then
  echo "Usage: scripts/check-apk-classes.sh APK" >&2
  exit 1
fi
apk="$1"
if [ ! -f "$apk" ]; then
  echo "ERROR: no APK at $apk" >&2
  exit 1
fi
for list in "${lists[@]}"; do
  if [ ! -f "$list" ]; then
    echo "ERROR: no class list at $list" >&2
    exit 1
  fi
done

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
: >"$work/classes"
: >"$work/members"
grep -E "^  Class descriptor  : 'L|^      (name|type)          : '" "$work/dump" \
  | awk -v classes="$work/classes" -v members="$work/members" '
    substr($0, 3, 1) == "C" { class = substr($0, 25, length($0) - 26); print class > classes; next }
    substr($0, 7, 1) == "n" { name = substr($0, 24, length($0) - 24); next }
    { type = substr($0, 24, length($0) - 24); print class " " name > members; print class " " name " " type > members }
  '
if [ ! -s "$work/classes" ]; then
  echo "ERROR: dexdump listed no classes in $apk" >&2
  exit 1
fi
sort -u "$work/classes" "$work/members" >"$work/present"

sed -e 's/#.*//' -e 's/[[:space:]][[:space:]]*/ /g' -e 's/^ //' -e 's/ $//' "${lists[@]}" | sed '/^$/d' \
  | sort -u >"$work/required"
comm -23 "$work/required" "$work/present" >"$work/missing"
if [ -s "$work/missing" ]; then
  echo "ERROR: $apk lacks classes or members that native code or the platform load by name (renamed or removed by R8?):" >&2
  sed 's/^/    /' "$work/missing" >&2
  echo "Keep them in a consumer-rules.pro (ADR 0032)." >&2
  exit 1
fi
class_count="$(awk 'NF == 1' "$work/required" | wc -l | tr -d ' ')"
member_count="$(awk 'NF > 1' "$work/required" | wc -l | tr -d ' ')"
echo "ok: $class_count classes and $member_count members kept by name in $apk"
