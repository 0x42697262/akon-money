#!/usr/bin/env bash
# Proves scripts/release-android.sh runs scripts/check.sh before building, and skips it only with
# --skip-checks. Runs a copy of the release script against stub check.sh and gradlew.
# Usage: scripts/tests/release-runs-checks.sh
set -euo pipefail

repo_root="$(cd "$(dirname "$0")/../.." && pwd)"
sandbox="$(mktemp -d)"
trap 'rm -rf "$sandbox"' EXIT

check_exit=7
gradle_exit=3
mkdir -p "$sandbox/scripts" "$sandbox/apps/android"
cp "$repo_root/scripts/release-android.sh" "$sandbox/scripts/"
touch "$sandbox/apps/android/keystore.properties"
cat > "$sandbox/scripts/check.sh" <<STUB
#!/usr/bin/env bash
echo check >> "$sandbox/calls"
exit $check_exit
STUB
cat > "$sandbox/apps/android/gradlew" <<STUB
#!/usr/bin/env bash
echo gradle >> "$sandbox/calls"
exit $gradle_exit
STUB
chmod +x "$sandbox/scripts/check.sh" "$sandbox/apps/android/gradlew"

failures=0
expect() {
  local name="$1" want_exit="$2" want_calls="$3"
  shift 3
  rm -f "$sandbox/calls"
  local got_exit=0
  IN_NIX_SHELL=1 bash "$sandbox/scripts/release-android.sh" "$@" >"$sandbox/out" 2>&1 || got_exit=$?
  local got_calls
  got_calls=""
  if [ -f "$sandbox/calls" ]; then
    got_calls="$(tr '\n' ' ' <"$sandbox/calls")"
  fi
  if [ "$got_exit" = "$want_exit" ] && [ "$got_calls" = "$want_calls" ]; then
    echo "ok: $name"
  else
    echo "FAIL: $name: exit $got_exit (want $want_exit), calls '$got_calls' (want '$want_calls')"
    sed 's/^/    /' "$sandbox/out"
    failures=$((failures + 1))
  fi
}

expect "a failing check stops the release before Gradle" "$check_exit" "check " 9.9.9 --no-tag
expect "--skip-checks goes straight to Gradle" "$gradle_exit" "gradle " 9.9.9 --no-tag --skip-checks
expect "flags work in either order" "$gradle_exit" "gradle " 9.9.9 --skip-checks --no-tag
expect "an unknown option stops before anything runs" 1 "" 9.9.9 --skip-check

expect_message() {
  local name="$1" want_text="$2"
  shift 2
  local got_exit=0
  IN_NIX_SHELL=1 bash "$sandbox/scripts/release-android.sh" "$@" >"$sandbox/out" 2>&1 || got_exit=$?
  if [ "$got_exit" != 0 ] && grep -qF -- "$want_text" "$sandbox/out"; then
    echo "ok: $name"
  else
    echo "FAIL: $name: exit $got_exit, output lacks '$want_text'"
    sed 's/^/    /' "$sandbox/out"
    failures=$((failures + 1))
  fi
}

expect "an option before the version stops before anything runs" 1 "" --skip-checks 9.9.9
expect_message "an option before the version is named in the error" "'--skip-checks'" --skip-checks 9.9.9

[ "$failures" = 0 ]
