#!/usr/bin/env bash
# Proves scripts/check-apk-classes.sh passes only an APK whose dex has every class of
# scripts/apk-required-classes.txt under its original name, and fails closed (no APK, no dexdump,
# a dexdump error, an empty dump). Uses a stub dexdump; when the published v0.9.0 APK is in
# $HOME/.cache/akon-crash (R8 renamed ONNX Runtime there) and a real dexdump exists, it must fail.
# Usage: scripts/tests/check-apk-classes.sh
set -euo pipefail

repo_root="$(cd "$(dirname "$0")/../.." && pwd)"
guard="$repo_root/scripts/check-apk-classes.sh"
list="$repo_root/scripts/apk-required-classes.txt"
sandbox="$(mktemp -d)"
trap 'rm -rf "$sandbox"' EXIT

tools="$sandbox/sdk/build-tools/37.0.0"
mkdir -p "$tools" "$sandbox/bin"
echo apk >"$sandbox/app.apk"

required() {
  sed -e 's/#.*//' -e 's/[[:space:]]*$//' "$list" | sed '/^$/d'
}

# The stub prints dexdump's class lines for the classes in $sandbox/classes.
cat >"$tools/dexdump" <<STUB
#!/usr/bin/env bash
echo "\$@" > "$sandbox/dexdump-args"
echo "Processing '\$1'..."
echo "Opened '\$1', DEX version '038'"
n=0
while IFS= read -r class; do
  echo "Class #\$n            -"
  echo "  Class descriptor  : 'L\$class;'"
  echo "  Access flags      : 0x0001 (PUBLIC)"
  n=\$((n + 1))
done < "$sandbox/classes"
exit "\${STUB_DEXDUMP_EXIT:-0}"
STUB
chmod +x "$tools/dexdump"

failures=0
fail() {
  echo "FAIL: $1"
  sed 's/^/    /' "$sandbox/out"
  failures=$((failures + 1))
}

run_guard() {
  got_exit=0
  ANDROID_HOME="$sandbox/sdk" PATH="$sandbox/bin:$PATH" bash "$guard" "$@" >"$sandbox/out" 2>&1 || got_exit=$?
}

expect() {
  local name="$1" want_exit="$2" want_text="$3"
  shift 3
  run_guard "$@"
  if { [ "$want_exit" = 0 ] && [ "$got_exit" = 0 ]; } || { [ "$want_exit" != 0 ] && [ "$got_exit" != 0 ]; }; then
    if [ -z "$want_text" ] || grep -qF -- "$want_text" "$sandbox/out"; then
      echo "ok: $name"
      return
    fi
  fi
  fail "$name: exit $got_exit (want $want_exit), output lacks '$want_text'"
}

if [ ! -f "$guard" ]; then
  echo "FAIL: scripts/check-apk-classes.sh is missing"
  exit 1
fi
if [ "$(required | wc -l)" -lt 10 ]; then
  echo "FAIL: scripts/apk-required-classes.txt lists fewer than 10 classes"
  exit 1
fi
for class in ai/onnxruntime/OrtException ai/onnxruntime/OrtUtil ai/onnxruntime/OnnxJavaType \
  ai/onnxruntime/TensorInfo 'ai/onnxruntime/OrtSession$Result' com/sun/jna/Native \
  com/wineff/akonmoney/ffi/UniffiLib 'androidx/camera/camera2/Camera2Config$DefaultProvider'; do
  if ! required | grep -qxF -- "$class"; then
    echo "FAIL: scripts/apk-required-classes.txt does not list $class"
    failures=$((failures + 1))
  fi
done

{ required; echo some/other/Klass; } >"$sandbox/classes"
expect "an APK with every required class passes" 0 "" "$sandbox/app.apk"
if [ "$(cat "$sandbox/dexdump-args" 2>/dev/null)" = "$sandbox/app.apk" ]; then
  echo "ok: dexdump reads the APK itself"
else
  fail "dexdump args '$(cat "$sandbox/dexdump-args" 2>/dev/null)'"
fi

required | grep -vxF 'ai/onnxruntime/OrtException' >"$sandbox/classes"
echo ai/onnxruntime/a >>"$sandbox/classes"
expect "a renamed ONNX Runtime class fails" 1 "ai/onnxruntime/OrtException" "$sandbox/app.apk"

required | grep -vxF 'androidx/camera/camera2/Camera2Config$DefaultProvider' >"$sandbox/classes"
expect "a missing CameraX provider fails" 1 'androidx/camera/camera2/Camera2Config$DefaultProvider' \
  "$sandbox/app.apk"

required | sed 's/$/Kt/' >"$sandbox/classes"
expect "a class name is matched whole, not as a prefix" 1 "com/sun/jna/Native" "$sandbox/app.apk"

required >"$sandbox/classes"
STUB_DEXDUMP_EXIT=2 expect "a dexdump error fails" 1 "dexdump" "$sandbox/app.apk"

: >"$sandbox/classes"
expect "an empty dump fails" 1 "" "$sandbox/app.apk"

required >"$sandbox/classes"
expect "a missing APK fails" 1 "no APK" "$sandbox/missing.apk"
expect "no argument fails" 1 "Usage"

mv "$tools/dexdump" "$sandbox/bin/dexdump"
expect "dexdump on PATH is used when the SDK has none" 0 "" "$sandbox/app.apk"
rm -f "$sandbox/bin/dexdump"
if command -v dexdump >/dev/null; then
  echo "skip: a dexdump is on PATH, so the no-dexdump case cannot run here"
else
  expect "no dexdump fails" 1 "dexdump" "$sandbox/app.apk"
fi

published="${AKON_PUBLISHED_090_APK:-$HOME/.cache/akon-crash/akon-money-0.9.0-android-arm64.apk}"
real_dexdump=""
if [ -n "${ANDROID_HOME:-}" ] && [ -d "$ANDROID_HOME/build-tools" ]; then
  real_dexdump="$(find -L "$ANDROID_HOME/build-tools" -mindepth 2 -maxdepth 2 -name dexdump -type f | sort -V | tail -n1)"
fi
if [ -f "$published" ] && [ -n "$real_dexdump" ]; then
  got_exit=0
  bash "$guard" "$published" >"$sandbox/out" 2>&1 || got_exit=$?
  if [ "$got_exit" != 0 ] && grep -qF "ai/onnxruntime/OrtException" "$sandbox/out" \
    && grep -qF "ai/onnxruntime/TensorInfo" "$sandbox/out"; then
    echo "ok: the published v0.9.0 APK fails (ONNX Runtime renamed by R8)"
  else
    fail "the published v0.9.0 APK: exit $got_exit, want a failure naming OrtException and TensorInfo"
  fi
else
  echo "skip: no published v0.9.0 APK at $published or no dexdump"
fi

[ "$failures" = 0 ]
