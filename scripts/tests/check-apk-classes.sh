#!/usr/bin/env bash
# Proves scripts/check-apk-classes.sh passes only an APK whose dex has every class and member of
# scripts/apk-required-classes.txt and scripts/apk-required-onnxruntime.txt under its original name,
# and fails closed (no APK, no dexdump, a dexdump error, an empty dump). Pins both lists: the hand list
# line for line, the ONNX Runtime list by digest and, when the AAR is in the Gradle cache, against a
# fresh scripts/onnxruntime-jni-names.sh run. Uses a stub dexdump; when the published v0.9.0 APK is in
# $HOME/.cache/akon-crash (R8 renamed ONNX Runtime there) and a real dexdump exists, it must fail.
# Usage: scripts/tests/check-apk-classes.sh
set -euo pipefail
export LC_ALL=C

repo_root="$(cd "$(dirname "$0")/../.." && pwd)"
guard="$repo_root/scripts/check-apk-classes.sh"
hand_list="$repo_root/scripts/apk-required-classes.txt"
ort_list="$repo_root/scripts/apk-required-onnxruntime.txt"
sandbox="$(mktemp -d)"
trap 'rm -rf "$sandbox"' EXIT

# The ONNX Runtime list as scripts/onnxruntime-jni-names.sh wrote it for the pinned version; a change
# to it is a regeneration, which updates this digest in the same commit.
ort_version="1.32.0"
ort_list_sha256="5bfa97539d34903939405a7999b7969e6182d7390be949c58c9450291d9d4476"

tools="$sandbox/sdk/build-tools/37.0.0"
mkdir -p "$tools" "$sandbox/bin"
echo apk >"$sandbox/app.apk"

failures=0
fail() {
  echo "FAIL: $1"
  [ -f "$sandbox/out" ] && sed 's/^/    /' "$sandbox/out"
  failures=$((failures + 1))
}

entries() {
  sed -e 's/#.*//' -e 's/[[:space:]]*$//' "$@" | sed '/^$/d'
}

for file in "$guard" "$hand_list" "$ort_list"; do
  if [ ! -f "$file" ]; then
    echo "FAIL: ${file#"$repo_root"/} is missing"
    exit 1
  fi
done

expected_hand="$(
  cat <<'LIST'
ai/onnxruntime/OnnxJavaType
ai/onnxruntime/OnnxTensorLike
ai/onnxruntime/OrtException$OrtErrorCode
ai/onnxruntime/OrtSession$Result
ai/onnxruntime/OrtUtil
ai/onnxruntime/ValueInfo
androidx/camera/camera2/Camera2Config$DefaultProvider
androidx/camera/core/ImageProcessingUtil
androidx/camera/core/impl/MetadataHolderService
com/sun/jna/Callback
com/sun/jna/Callback$UncaughtExceptionHandler
com/sun/jna/CallbackReference
com/sun/jna/CallbackReference$AttachOptions
com/sun/jna/FromNativeConverter
com/sun/jna/IntegerType
com/sun/jna/JNIEnv
com/sun/jna/LastErrorException
com/sun/jna/Native
com/sun/jna/Native$ffi_callback
com/sun/jna/NativeMapped
com/sun/jna/Pointer
com/sun/jna/PointerType
com/sun/jna/Structure
com/sun/jna/Structure$ByValue
com/sun/jna/Structure$FFIType$FFITypes
com/sun/jna/WString
com/wineff/akonmoney/ffi/IntegrityCheckingUniffiLib
com/wineff/akonmoney/ffi/RustBuffer
com/wineff/akonmoney/ffi/RustBuffer$ByValue
com/wineff/akonmoney/ffi/Store
com/wineff/akonmoney/ffi/UniffiLib
LIST
)"
if [ "$(entries "$hand_list" | sort)" = "$expected_hand" ]; then
  echo "ok: scripts/apk-required-classes.txt is exactly the pinned list"
else
  echo "FAIL: scripts/apk-required-classes.txt differs from the pinned list:"
  diff <(echo "$expected_hand") <(entries "$hand_list" | sort) | sed 's/^/    /' || true
  failures=$((failures + 1))
fi

if [ "$(sha256sum <"$ort_list" | cut -d' ' -f1)" = "$ort_list_sha256" ]; then
  echo "ok: scripts/apk-required-onnxruntime.txt is the generated list for $ort_version"
else
  echo "FAIL: scripts/apk-required-onnxruntime.txt changed by hand (its digest is not the pinned one)"
  failures=$((failures + 1))
fi
pinned_version="$(sed -n 's/^onnxruntime = "\(.*\)"$/\1/p' "$repo_root/apps/android/gradle/libs.versions.toml")"
if [ "$pinned_version" = "$ort_version" ] && grep -qF "from onnxruntime-android $ort_version;" "$ort_list"; then
  echo "ok: the ONNX Runtime list is for the pinned onnxruntime $pinned_version"
else
  echo "FAIL: libs.versions.toml pins onnxruntime '$pinned_version'; regenerate scripts/apk-required-onnxruntime.txt"
  failures=$((failures + 1))
fi
for line in 'ai/onnxruntime/OnnxTensor <init> (JJLai/onnxruntime/TensorInfo;)V' \
  'ai/onnxruntime/OrtException <init> (ILjava/lang/String;)V' 'ai/onnxruntime/TensorInfo <init> ([J[Ljava/lang/String;I)V' \
  'ai/onnxruntime/OrtSession$SessionOptions$EpContextDataReadCallback read (Ljava/lang/String;)[B' \
  'ai/onnxruntime/OrtSession createSession' 'ai/onnxruntime/MapInfo' 'ai/onnxruntime/OrtException'; do
  if ! grep -qxF -- "$line" <<<"$(entries "$ort_list")"; then
    fail "scripts/apk-required-onnxruntime.txt lacks '$line'"
  fi
done

aar="$(find -L "${GRADLE_USER_HOME:-$HOME/.gradle}/caches/modules-2/files-2.1/com.microsoft.onnxruntime/onnxruntime-android/$ort_version" \
  -name "onnxruntime-android-$ort_version.aar" 2>/dev/null | head -n1 || true)"
if [ -n "$aar" ] && command -v javap >/dev/null && command -v nm >/dev/null && command -v strings >/dev/null; then
  if bash "$repo_root/scripts/onnxruntime-jni-names.sh" "$aar" >"$sandbox/regenerated" 2>"$sandbox/out" \
    && cmp -s "$sandbox/regenerated" "$ort_list"; then
    echo "ok: scripts/apk-required-onnxruntime.txt matches a fresh run on the cached AAR"
  else
    diff "$ort_list" "$sandbox/regenerated" >>"$sandbox/out" || true
    fail "scripts/apk-required-onnxruntime.txt is not what scripts/onnxruntime-jni-names.sh derives from $aar"
  fi
else
  echo "skip: no onnxruntime-android $ort_version AAR in the Gradle cache, or no javap, nm or strings"
fi

# The stub prints dexdump's class blocks: every class in $sandbox/classes, with the members in
# $sandbox/members ("class name type") under it.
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
  echo "  Direct methods    -"
  while read -r owner name type; do
    [ "\$owner" = "\$class" ] || continue
    echo "    #0              : (in L\$class;)"
    echo "      name          : '\$name'"
    echo "      type          : '\$type'"
    echo "      access        : 0x0001 (PUBLIC)"
  done < "$sandbox/members"
  n=\$((n + 1))
done < "$sandbox/classes"
exit "\${STUB_DEXDUMP_EXIT:-0}"
STUB
chmod +x "$tools/dexdump"

all_required() {
  entries "$hand_list" "$ort_list"
}
complete_dex() {
  { all_required | cut -d' ' -f1; echo some/other/Klass; } | sort -u >"$sandbox/classes"
  all_required | awk 'NF == 3 { print } NF == 2 { print $1, $2, "()V" }' >"$sandbox/members"
  echo "some/other/Klass run ()V" >>"$sandbox/members"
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

complete_dex
expect "an APK with every required class and member passes" 0 "" "$sandbox/app.apk"
if [ "$(cat "$sandbox/dexdump-args" 2>/dev/null)" = "$sandbox/app.apk" ]; then
  echo "ok: dexdump reads the APK itself"
else
  fail "dexdump args '$(cat "$sandbox/dexdump-args" 2>/dev/null)'"
fi

complete_dex
grep -vxF 'ai/onnxruntime/OrtException' "$sandbox/classes" >"$sandbox/kept" && mv "$sandbox/kept" "$sandbox/classes"
echo ai/onnxruntime/a >>"$sandbox/classes"
expect "a renamed ONNX Runtime class fails" 1 "ai/onnxruntime/OrtException" "$sandbox/app.apk"

complete_dex
grep -vF 'ai/onnxruntime/OnnxTensor <init> (JJLai/onnxruntime/TensorInfo;)V' "$sandbox/members" >"$sandbox/kept"
mv "$sandbox/kept" "$sandbox/members"
echo 'ai/onnxruntime/OnnxTensor <init> (JLm83;Ljava/nio/Buffer;)V' >>"$sandbox/members"
expect "a class that kept its name but lost the constructor JNI calls fails (v0.9.0's OnnxTensor)" 1 \
  'ai/onnxruntime/OnnxTensor <init> (JJLai/onnxruntime/TensorInfo;)V' "$sandbox/app.apk"

complete_dex
grep -vxF 'ai/onnxruntime/OrtSession createSession ()V' "$sandbox/members" >"$sandbox/kept"
mv "$sandbox/kept" "$sandbox/members"
echo 'ai/onnxruntime/OrtSession a ()V' >>"$sandbox/members"
expect "a renamed native method fails" 1 "ai/onnxruntime/OrtSession createSession" "$sandbox/app.apk"

complete_dex
sed -i 's|^ai/onnxruntime/OrtSession\$SessionOptions\$EpContextDataReadCallback read .*|ai/onnxruntime/OrtSession$SessionOptions$EpContextDataReadCallback a (Ljava/lang/String;)[B|' \
  "$sandbox/members"
expect "a renamed callback method fails" 1 'EpContextDataReadCallback read (Ljava/lang/String;)[B' "$sandbox/app.apk"

complete_dex
echo 'ai/onnxruntime/TensorInfo <init> ([J[Ljava/lang/String;I)V' >"$sandbox/members-moved"
grep -vF 'ai/onnxruntime/TensorInfo <init>' "$sandbox/members" >"$sandbox/kept"
sed 's|^ai/onnxruntime/TensorInfo |ai/onnxruntime/MapInfo |' "$sandbox/members-moved" >>"$sandbox/kept"
mv "$sandbox/kept" "$sandbox/members"
expect "a member counts only in its own class" 1 'ai/onnxruntime/TensorInfo <init>' "$sandbox/app.apk"

complete_dex
grep -vxF 'androidx/camera/camera2/Camera2Config$DefaultProvider' "$sandbox/classes" >"$sandbox/kept"
mv "$sandbox/kept" "$sandbox/classes"
expect "a missing CameraX provider fails" 1 'androidx/camera/camera2/Camera2Config$DefaultProvider' \
  "$sandbox/app.apk"

complete_dex
sed -i 's/$/Kt/' "$sandbox/classes"
expect "a class name is matched whole, not as a prefix" 1 "com/sun/jna/Native" "$sandbox/app.apk"

complete_dex
STUB_DEXDUMP_EXIT=2 expect "a dexdump error fails" 1 "dexdump" "$sandbox/app.apk"

: >"$sandbox/classes"
expect "an empty dump fails" 1 "" "$sandbox/app.apk"

complete_dex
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
    && grep -qF "ai/onnxruntime/TensorInfo" "$sandbox/out" \
    && grep -qF "ai/onnxruntime/OnnxTensor <init> (JJLai/onnxruntime/TensorInfo;)V" "$sandbox/out"; then
    echo "ok: the published v0.9.0 APK fails (ONNX Runtime classes and OnnxTensor's JNI constructor renamed by R8)"
  else
    fail "the published v0.9.0 APK: exit $got_exit, want a failure naming OrtException, TensorInfo and OnnxTensor's constructor"
  fi
else
  echo "skip: no published v0.9.0 APK at $published or no dexdump"
fi

[ "$failures" = 0 ]
