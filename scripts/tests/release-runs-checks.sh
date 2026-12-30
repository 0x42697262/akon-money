#!/usr/bin/env bash
# Proves scripts/release-android.sh runs scripts/check.sh before building, skips it only with
# --skip-checks, always builds unsigned and signs only through scripts/sign-apk.sh. Runs a copy of
# the release scripts against stub check.sh, gradlew and build tools in a throwaway git repo.
# Usage: scripts/tests/release-runs-checks.sh
set -euo pipefail

repo_root="$(cd "$(dirname "$0")/../.." && pwd)"
sandbox="$(mktemp -d)"
trap 'rm -rf "$sandbox"' EXIT

check_exit=7
gradle_exit=3
tools="$sandbox/sdk/build-tools/37.0.0"
mkdir -p "$sandbox/scripts" "$sandbox/apps/android" "$tools"
cp "$repo_root/scripts/release-android.sh" "$sandbox/scripts/"
if [ -f "$repo_root/scripts/sign-apk.sh" ]; then
  cp "$repo_root/scripts/sign-apk.sh" "$sandbox/scripts/"
fi
printf '%s\n' "storeFile=release.keystore" "storePassword=store-secret" "keyAlias=akon" \
  "keyPassword=key-secret" >"$sandbox/keystore.properties"
touch "$sandbox/apps/android/release.keystore"
cat > "$sandbox/scripts/check-apk-classes.sh" <<STUB
#!/usr/bin/env bash
echo apk-classes >> "$sandbox/calls"
printf "%s\n" "\$@" > "$sandbox/apk-classes-args"
exit "\${STUB_APK_CLASSES_EXIT:-0}"
STUB
cat > "$sandbox/scripts/check.sh" <<STUB
#!/usr/bin/env bash
echo check >> "$sandbox/calls"
exit "\${STUB_CHECK_EXIT:-$check_exit}"
STUB
cat > "$sandbox/apps/android/gradlew" <<STUB
#!/usr/bin/env bash
echo gradle >> "$sandbox/calls"
printf '%s\n' "\$@" > "$sandbox/gradle-args"
if [ "\${STUB_GRADLE_EXIT:-$gradle_exit}" = 0 ]; then
  mkdir -p app/build/outputs/apk/release
  echo unsigned > app/build/outputs/apk/release/app-release-unsigned.apk
  if [ -n "\${STUB_GRADLE_SIGNS:-}" ]; then
    echo signed-by-gradle > app/build/outputs/apk/release/app-release.apk
  fi
fi
exit "\${STUB_GRADLE_EXIT:-$gradle_exit}"
STUB
cat > "$tools/zipalign" <<STUB
#!/usr/bin/env bash
echo zipalign >> "$sandbox/calls"
cp "\${*: -2:1}" "\${*: -1}"
STUB
cat > "$tools/apksigner" <<STUB
#!/usr/bin/env bash
echo "apksigner-\$1" >> "$sandbox/calls"
if [ "\$1" = sign ]; then
  out=""
  while [ "\$#" -gt 0 ]; do
    if [ "\$1" = --out ]; then out="\$2"; fi
    shift
  done
  echo signed > "\$out"
else
  echo "Signer #1 certificate DN: CN=akon-money"
  echo "Signer #1 certificate SHA-256 digest: 63ffb0808bd91818aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"
fi
STUB
cat > "$tools/aapt2" <<STUB
#!/usr/bin/env bash
echo aapt2 >> "$sandbox/calls"
echo "package: name='com.wineff.akonmoney' versionCode='9009009' versionName='9.9.9'"
STUB
chmod +x "$sandbox/scripts/check.sh" "$sandbox/scripts/check-apk-classes.sh" "$sandbox/apps/android/gradlew" "$tools/zipalign" "$tools/apksigner" \
  "$tools/aapt2"

export GIT_CONFIG_GLOBAL=/dev/null GIT_CONFIG_NOSYSTEM=1
export GIT_AUTHOR_NAME=test GIT_AUTHOR_EMAIL=test@example.invalid
export GIT_COMMITTER_NAME=test GIT_COMMITTER_EMAIL=test@example.invalid
git -C "$sandbox" init -q
git -C "$sandbox" add scripts apps
git -C "$sandbox" commit -q -m sandbox

with_keystore() {
  cp "$sandbox/keystore.properties" "$sandbox/apps/android/keystore.properties"
}
without_keystore() {
  rm -f "$sandbox/apps/android/keystore.properties"
}
with_keystore

failures=0
preset_tag=""
fail() {
  echo "FAIL: $1"
  sed 's/^/    /' "$sandbox/out"
  failures=$((failures + 1))
}

run_release() {
  rm -f "$sandbox/calls" "$sandbox/gradle-args" "$sandbox/apk-classes-args"
  rm -rf "$sandbox/dist" "$sandbox/apps/android/app"
  git -C "$sandbox" tag -l | xargs -r git -C "$sandbox" tag -d >/dev/null
  if [ -n "$preset_tag" ]; then
    git -C "$sandbox" tag -a "$preset_tag" -m "already there"
  fi
  got_exit=0
  IN_NIX_SHELL=1 ANDROID_HOME="$sandbox/sdk" bash "$sandbox/scripts/release-android.sh" "$@" \
    >"$sandbox/out" 2>&1 || got_exit=$?
  got_calls=""
  if [ -f "$sandbox/calls" ]; then
    got_calls="$(tr '\n' ' ' <"$sandbox/calls")"
  fi
}

expect() {
  local name="$1" want_exit="$2" want_calls="$3"
  shift 3
  run_release "$@"
  if [ "$got_exit" = "$want_exit" ] && [ "$got_calls" = "$want_calls" ]; then
    echo "ok: $name"
  else
    fail "$name: exit $got_exit (want $want_exit), calls '$got_calls' (want '$want_calls')"
  fi
}

expect "a failing check stops the release before Gradle" "$check_exit" "check " 9.9.9 --no-tag
expect "--skip-checks goes straight to Gradle" "$gradle_exit" "gradle " 9.9.9 --no-tag --skip-checks
expect "flags work in either order" "$gradle_exit" "gradle " 9.9.9 --skip-checks --no-tag
expect "an unknown option stops before anything runs" 1 "" 9.9.9 --skip-check

expect_message() {
  local name="$1" want_text="$2"
  shift 2
  run_release "$@"
  if [ "$got_exit" != 0 ] && grep -qF -- "$want_text" "$sandbox/out"; then
    echo "ok: $name"
  else
    fail "$name: exit $got_exit, output lacks '$want_text'"
  fi
}

expect "an option before the version stops before anything runs" 1 "" --skip-checks 9.9.9
expect_message "an option before the version is named in the error" "'--skip-checks'" --skip-checks 9.9.9
expect_message "--skip-checks warns that check.sh did not run" \
  "WARNING: --skip-checks given; releasing without scripts/check.sh" 9.9.9 --no-tag --skip-checks
AKON_SKIP_CHECKS_REASON="CI run 42 already passed on abc123" expect_message \
  "--skip-checks says why in the warning" \
  "releasing without scripts/check.sh: CI run 42 already passed on abc123" 9.9.9 --no-tag --skip-checks

gradle_builds_unsigned() {
  local props
  props="$(sed -n 's/^-Pakon\.keystoreProperties=//p' "$sandbox/gradle-args" 2>/dev/null)"
  [ -n "$props" ] && [ ! -e "$props" ] && grep -qx ':app:assembleRelease' "$sandbox/gradle-args"
}

export STUB_GRADLE_EXIT=0 STUB_CHECK_EXIT=0

without_keystore
run_release 9.9.9 --unsigned
name="--unsigned runs check then an unsigned Gradle build, with no keystore and no signing"
if [ "$got_exit" = 0 ] && [ "$got_calls" = "check gradle apk-classes " ] && gradle_builds_unsigned \
  && [ -f "$sandbox/dist/akon-money-9.9.9-android-arm64-unsigned.apk" ] \
  && [ ! -e "$sandbox/dist/akon-money-9.9.9-android-arm64.apk" ]; then
  echo "ok: $name"
else
  fail "$name: exit $got_exit, calls '$got_calls', gradle args '$(tr '\n' ' ' 2>/dev/null <"$sandbox/gradle-args")'"
fi
name="--unsigned does not tag and says so"
if [ -z "$(git -C "$sandbox" tag -l)" ] && grep -qi "not tagging" "$sandbox/out"; then
  echo "ok: $name"
else
  fail "$name: tags '$(git -C "$sandbox" tag -l | tr '\n' ' ')'"
fi
run_release 9.9.9 --unsigned --no-tag
name="--unsigned --no-tag is accepted"
if [ "$got_exit" = 0 ] && [ "$got_calls" = "check gradle apk-classes " ] && [ -z "$(git -C "$sandbox" tag -l)" ]; then
  echo "ok: $name"
else
  fail "$name: exit $got_exit, calls '$got_calls'"
fi

expect "a signed release refuses a missing keystore before anything runs" 1 "" 9.9.9
expect_message "the missing keystore is named in the error" "keystore.properties" 9.9.9

with_keystore
run_release 9.9.9
name="a signed release checks, builds unsigned, signs, verifies, then tags"
want_calls="check gradle apk-classes zipalign apksigner-sign apksigner-verify aapt2 "
if [ "$got_exit" = 0 ] && [ "$got_calls" = "$want_calls" ] && gradle_builds_unsigned \
  && [ -f "$sandbox/dist/akon-money-9.9.9-android-arm64-unsigned.apk" ] \
  && [ "$(cat "$sandbox/dist/akon-money-9.9.9-android-arm64.apk" 2>/dev/null)" = signed ] \
  && [ "$(git -C "$sandbox" tag -l)" = v9.9.9 ] \
  && git -C "$sandbox" tag -l --format='%(contents)' v9.9.9 | grep -qF "63ffb0808bd91818"; then
  echo "ok: $name"
else
  fail "$name: exit $got_exit, calls '$got_calls' (want '$want_calls'), tags '$(git -C "$sandbox" tag -l | tr '\n' ' ')'"
fi

STUB_GRADLE_SIGNS=1 run_release 9.9.9 --no-tag
name="a Gradle-signed APK stops the release before signing"
if [ "$got_exit" = 1 ] && [ "$got_calls" = "check gradle " ] && grep -qF "app-release.apk" "$sandbox/out" \
  && [ ! -e "$sandbox/dist/akon-money-9.9.9-android-arm64.apk" ]; then
  echo "ok: $name"
else
  fail "$name: exit $got_exit, calls '$got_calls'"
fi

run_release 9.9.9 --no-tag
name="the class guard checks the unsigned APK Gradle built"
if [ "$got_exit" = 0 ] \
  && [ "$(cat "$sandbox/apk-classes-args" 2>/dev/null)" = "$sandbox/apps/android/app/build/outputs/apk/release/app-release-unsigned.apk" ]; then
  echo "ok: $name"
else
  fail "$name: exit $got_exit, guard args '$(cat "$sandbox/apk-classes-args" 2>/dev/null)'"
fi

STUB_APK_CLASSES_EXIT=1 run_release 9.9.9
name="a failing class guard stops the release before signing, dist/ and the tag"
if [ "$got_exit" = 1 ] && [ "$got_calls" = "check gradle apk-classes " ] \
  && [ ! -e "$sandbox/dist/akon-money-9.9.9-android-arm64-unsigned.apk" ] \
  && [ ! -e "$sandbox/dist/akon-money-9.9.9-android-arm64.apk" ] && [ -z "$(git -C "$sandbox" tag -l)" ]; then
  echo "ok: $name"
else
  fail "$name: exit $got_exit, calls '$got_calls'"
fi
STUB_APK_CLASSES_EXIT=1 run_release 9.9.9 --unsigned
name="a failing class guard stops an unsigned build before dist/"
if [ "$got_exit" = 1 ] && [ ! -e "$sandbox/dist/akon-money-9.9.9-android-arm64-unsigned.apk" ]; then
  echo "ok: $name"
else
  fail "$name: exit $got_exit, calls '$got_calls'"
fi

expect "a version without a patch number stops before anything runs" 1 "" 9.9
expect "a version with a v prefix stops before anything runs" 1 "" v9.9.9 --no-tag
expect "a version with a suffix stops before anything runs" 1 "" 9.9.9-rc1 --unsigned
expect_message "a malformed version is named in the error" "MAJOR.MINOR.PATCH" 9.9

echo changed >>"$sandbox/apps/android/release.keystore"
expect "a dirty tracked file stops a tagged release before anything runs" 1 "" 9.9.9
expect_message "the dirty tree is named in the error" "uncommitted changes" 9.9.9
expect "--no-tag builds from a dirty tree" 0 "check gradle apk-classes zipalign apksigner-sign apksigner-verify aapt2 " \
  9.9.9 --no-tag
git -C "$sandbox" checkout -q -- apps/android/release.keystore

preset_tag=v9.9.9
expect "an existing tag stops a tagged release before anything runs" 1 "" 9.9.9
expect_message "the existing tag is named in the error" "tag v9.9.9 already exists" 9.9.9
preset_tag=""

[ "$failures" = 0 ]
