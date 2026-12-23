#!/usr/bin/env bash
# Proves scripts/check.sh gates on cargo fmt: a formatted workspace passes, while unformatted code or a
# cargo fmt that could not run fails with the hunk count or the error. Runs a copy of check.sh against
# stub cargo and gradlew.
# Usage: scripts/tests/check-reports-fmt.sh
set -euo pipefail

repo_root="$(cd "$(dirname "$0")/../.." && pwd)"
sandbox="$(mktemp -d)"
trap 'rm -rf "$sandbox"' EXIT

mkdir -p "$sandbox/scripts/tests" "$sandbox/apps/android" "$sandbox/bin"
cp "$repo_root/scripts/check.sh" "$sandbox/scripts/"
printf '#!/usr/bin/env bash\nexit 0\n' > "$sandbox/scripts/tests/noop.sh"
printf '#!/usr/bin/env bash\nexit 0\n' > "$sandbox/apps/android/gradlew"
cat > "$sandbox/bin/cargo" <<'STUB'
#!/usr/bin/env bash
if [ "$1" != fmt ]; then
  exit 0
fi
case "$STUB_FMT" in
  clean) exit 0 ;;
  diffs)
    echo "Diff in /src/a.rs:1:"
    echo "Diff in /src/b.rs:9:"
    exit 1
    ;;
  mixed)
    echo "Diff in /src/a.rs:1:"
    echo "-fn  stub_body() {}"
    echo "+fn stub_body() {}"
    echo "error: expected item, found \`}\`" >&2
    exit 1
    ;;
  broken)
    echo "error: no such command: \`fmt\`" >&2
    exit 101
    ;;
esac
STUB
chmod +x "$sandbox/scripts/tests/noop.sh" "$sandbox/apps/android/gradlew" "$sandbox/bin/cargo"

failures=0
expect() {
  local name="$1" mode="$2" want_outcome="$3" want_text="$4"
  local got_exit=0 got_outcome=fail
  STUB_FMT="$mode" IN_NIX_SHELL=1 AKON_GRADLE_LOCK="$sandbox/gradle.lock" PATH="$sandbox/bin:$PATH" \
    bash "$sandbox/scripts/check.sh" >"$sandbox/out" 2>&1 || got_exit=$?
  if [ "$got_exit" = 0 ]; then
    got_outcome=pass
  fi
  if [ "$got_outcome" = "$want_outcome" ] && grep -qF -- "$want_text" "$sandbox/out"; then
    echo "ok: $name"
  else
    echo "FAIL: $name: want $want_outcome, got exit $got_exit; output must contain '$want_text'"
    sed 's/^/    /' "$sandbox/out"
    failures=$((failures + 1))
  fi
}

expect "a formatted workspace passes" clean pass "ok: formatted"
expect "unformatted code fails with the hunk count" diffs fail "finds 2 unformatted hunks"
expect "unformatted code names the files" diffs fail "Diff in /src/b.rs:9:"
expect "a cargo fmt that cannot run fails" broken fail "cargo fmt could not run (exit 101)"
expect "a cargo fmt that cannot run shows its error" broken fail "no such command"
expect "errors next to hunks fail and are shown" mixed fail "error: expected item"
expect "hunks next to errors are still counted" mixed fail "finds 1 unformatted hunks"

[ "$failures" = 0 ]
