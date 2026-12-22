#!/usr/bin/env bash
# Proves scripts/check.sh reports the cargo fmt result truthfully: formatted, a hunk count, or that
# cargo fmt could not run. Runs a copy of check.sh against stub cargo and gradlew.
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
  local name="$1" mode="$2" want_text="$3"
  local got_exit=0
  STUB_FMT="$mode" IN_NIX_SHELL=1 AKON_GRADLE_LOCK="$sandbox/gradle.lock" PATH="$sandbox/bin:$PATH" \
    bash "$sandbox/scripts/check.sh" >"$sandbox/out" 2>&1 || got_exit=$?
  if [ "$got_exit" = 0 ] && grep -qF -- "$want_text" "$sandbox/out"; then
    echo "ok: $name"
  else
    echo "FAIL: $name: exit $got_exit, output lacks '$want_text'"
    sed 's/^/    /' "$sandbox/out"
    failures=$((failures + 1))
  fi
}

expect "a formatted workspace reports ok" clean "ok: formatted"
expect "unformatted code reports the hunk count" diffs "finds 2 unformatted hunks"
expect "a cargo fmt that cannot run is reported as such" broken "cargo fmt could not run (exit 101)"
expect "a cargo fmt that cannot run shows its error" broken "no such command"
expect "errors next to hunks are shown" mixed "error: expected item"
expect "hunks next to errors are still counted" mixed "finds 1 unformatted hunks"

[ "$failures" = 0 ]
