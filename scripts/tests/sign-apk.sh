#!/usr/bin/env bash
# Proves scripts/sign-apk.sh aligns, signs with the passwords only in the environment, refuses the
# debug key and unexpected certificates, and leaves no temp file. Runs a copy against stub build tools.
# Usage: scripts/tests/sign-apk.sh
set -euo pipefail

repo_root="$(cd "$(dirname "$0")/../.." && pwd)"
sandbox="$(mktemp -d)"
trap 'rm -rf "$sandbox"' EXIT

store_password='st0re pass$word'
key_password='k3y-pass"word'
tools="$sandbox/sdk/build-tools/37.0.0"
mkdir -p "$sandbox/scripts" "$sandbox/apps/android" "$sandbox/tmp" "$tools"
if [ -f "$repo_root/scripts/sign-apk.sh" ]; then
  cp "$repo_root/scripts/sign-apk.sh" "$sandbox/scripts/"
fi
printf '%s\n' "storeFile=release.keystore" "storePassword=$store_password" "keyAlias=akon" \
  "keyPassword=$key_password" >"$sandbox/keystore.properties"
touch "$sandbox/apps/android/release.keystore"
echo unsigned >"$sandbox/in.apk"

cat > "$tools/zipalign" <<STUB
#!/usr/bin/env bash
echo zipalign >> "$sandbox/calls"
printf '%s\n' "\$@" > "$sandbox/zipalign-args"
cp "\${*: -2:1}" "\${*: -1}"
STUB
cat > "$tools/apksigner" <<STUB
#!/usr/bin/env bash
echo "apksigner-\$1" >> "$sandbox/calls"
if [ "\$1" = sign ]; then
  printf '%s\n' "\$@" > "$sandbox/apksigner-argv"
  out=""
  : > "$sandbox/apksigner-env"
  while [ "\$#" -gt 0 ]; do
    case "\$1" in
      --out) out="\$2" ;;
      --ks-pass | --key-pass)
        if [[ "\$2" == env:* ]]; then
          name="\${2#env:}"
          printf '%s=%s\n' "\$1" "\${!name:-}" >> "$sandbox/apksigner-env"
        fi
        ;;
    esac
    shift
  done
  echo signed > "\$out"
else
  cat "$sandbox/certs"
fi
STUB
cat > "$tools/aapt2" <<STUB
#!/usr/bin/env bash
echo aapt2 >> "$sandbox/calls"
echo "package: name='com.wineff.akonmoney' versionCode='9009009' versionName='9.9.9'"
STUB
chmod +x "$tools/zipalign" "$tools/apksigner" "$tools/aapt2"

release_certs() {
  printf '%s\n' "Signer #1 certificate DN: CN=akon-money" \
    "Signer #1 certificate SHA-256 digest: 63ffb0808bd91818aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa" \
    >"$sandbox/certs"
}
debug_certs() {
  printf '%s\n' "Signer #1 certificate DN: C=US, O=Android, CN=Android Debug" \
    "Signer #1 certificate SHA-256 digest: 63ffb0808bd91818bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb" \
    >"$sandbox/certs"
}
other_certs() {
  printf '%s\n' "Signer #1 certificate DN: CN=someone-else" \
    "Signer #1 certificate SHA-256 digest: 0123456789abcdefcccccccccccccccccccccccccccccccccccccccccccccccc" \
    >"$sandbox/certs"
}

failures=0
fail() {
  echo "FAIL: $1"
  sed 's/^/    /' "$sandbox/out"
  failures=$((failures + 1))
}

run_sign() {
  rm -f "$sandbox/calls" "$sandbox/apksigner-argv" "$sandbox/apksigner-env" "$sandbox/zipalign-args" \
    "$sandbox/out.apk"
  got_exit=0
  IN_NIX_SHELL=1 ANDROID_HOME="$sandbox/sdk" TMPDIR="$sandbox/tmp" \
    bash "$sandbox/scripts/sign-apk.sh" "$@" >"$sandbox/out" 2>&1 || got_exit=$?
  got_calls=""
  if [ -f "$sandbox/calls" ]; then
    got_calls="$(tr '\n' ' ' <"$sandbox/calls")"
  fi
}

check() {
  local name="$1"
  shift
  if "$@"; then
    echo "ok: $name"
  else
    fail "$name: exit $got_exit, calls '$got_calls'"
  fi
}

no_temp_left() {
  [ -z "$(ls -A "$sandbox/tmp")" ]
}

cp "$sandbox/keystore.properties" "$sandbox/apps/android/keystore.properties"
release_certs
run_sign "$sandbox/in.apk" "$sandbox/out.apk"
check "it aligns, signs, verifies and prints the badging" \
  bash -c 'test "$1" = 0 && test "$2" = "zipalign apksigner-sign apksigner-verify aapt2 "' _ "$got_exit" "$got_calls"
check "the signed APK is written to the output path" \
  test "$(cat "$sandbox/out.apk" 2>/dev/null)" = signed
check "zipalign uses 16 KB pages and 4-byte alignment" \
  test "$(head -n 4 "$sandbox/zipalign-args" 2>/dev/null | tr '\n' ' ')" = "-P 16 -f 4 "
check "apksigner gets the keystore and alias from keystore.properties" \
  grep -sqFx -- "$sandbox/apps/android/release.keystore" "$sandbox/apksigner-argv"
check "apksigner gets the alias" grep -sqFx -- akon "$sandbox/apksigner-argv"
check "the store password never appears in argv" \
  bash -c 'test -f "$2" && ! grep -qF -- "$1" "$2"' _ "$store_password" "$sandbox/apksigner-argv"
check "the key password never appears in argv" \
  bash -c 'test -f "$2" && ! grep -qF -- "$1" "$2"' _ "$key_password" "$sandbox/apksigner-argv"
check "both passwords go through env:" \
  test "$(grep -c '^env:' "$sandbox/apksigner-argv" 2>/dev/null)" = 2
check "the env variables carry the exact passwords" \
  test "$(cat "$sandbox/apksigner-env" 2>/dev/null)" = "$(printf '%s\n' "--ks-pass=$store_password" "--key-pass=$key_password")"
check "neither password is printed" \
  bash -c '! grep -qF -e "$1" -e "$2" "$3"' _ "$store_password" "$key_password" "$sandbox/out"
check "it prints the badging, DN and digest prefix" \
  bash -c 'grep -qF "package: name=" "$1" && grep -qF "CN=akon-money" "$1" && grep -qF "63ffb0808bd91818" "$1"' _ \
  "$sandbox/out"
check "no temp file is left after signing" no_temp_left

debug_certs
run_sign "$sandbox/in.apk" "$sandbox/out.apk"
check "it refuses the debug key" \
  bash -c 'test "$1" != 0 && grep -qF "debug key" "$2" && test ! -e "$3"' _ "$got_exit" "$sandbox/out" "$sandbox/out.apk"
check "no temp file is left after refusing the debug key" no_temp_left

other_certs
run_sign "$sandbox/in.apk" "$sandbox/out.apk"
check "it refuses an unexpected certificate" \
  bash -c 'test "$1" != 0 && grep -qF "unexpected certificate" "$2" && test ! -e "$3"' _ "$got_exit" "$sandbox/out" \
  "$sandbox/out.apk"
check "no temp file is left after refusing a certificate" no_temp_left

release_certs
rm -f "$sandbox/apps/android/keystore.properties"
run_sign "$sandbox/in.apk" "$sandbox/out.apk"
check "it fails cleanly on a missing keystore.properties" \
  bash -c 'test "$1" = 1 && test -z "$2" && grep -qF "keystore.properties is missing" "$3"' _ "$got_exit" "$got_calls" \
  "$sandbox/out"

grep -v '^keyPassword=' "$sandbox/keystore.properties" >"$sandbox/apps/android/keystore.properties"
run_sign "$sandbox/in.apk" "$sandbox/out.apk"
check "it fails cleanly on a keystore.properties without keyPassword" \
  bash -c 'test "$1" = 1 && test -z "$2" && grep -qF "keyPassword" "$3"' _ "$got_exit" "$got_calls" "$sandbox/out"

cp "$sandbox/keystore.properties" "$sandbox/apps/android/keystore.properties"
run_sign "$sandbox/missing.apk" "$sandbox/out.apk"
check "it fails cleanly on a missing input APK" \
  bash -c 'test "$1" = 1 && test -z "$2"' _ "$got_exit" "$got_calls"

run_sign "$sandbox/in.apk"
check "it needs both arguments" bash -c 'test "$1" = 1 && test -z "$2"' _ "$got_exit" "$got_calls"

[ "$failures" = 0 ]
