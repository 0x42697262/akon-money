#!/usr/bin/env bash
# The one gate before a commit or a release: Rust format (report-only), clippy, tests, cargo-deny,
# the script tests, then the Android verify task under the shared Gradle lock.
# Exits non-zero on the first failing step. Usage: scripts/check.sh
set -euo pipefail

repo_root="$(cd "$(dirname "$0")/.." && pwd)"
cd "$repo_root"

if [ -z "${IN_NIX_SHELL:-}" ]; then
  exec nix --extra-experimental-features 'nix-command flakes' develop --command bash "$0" "$@"
fi

gradle_lock="${AKON_GRADLE_LOCK:-/tmp/akon-gradle.lock}"

step() {
  echo
  echo "==> $*"
}

step "cargo fmt --all --check (report-only)"
fmt_status=0
fmt_errors="$(mktemp)"
fmt_output="$(cargo fmt --all --check 2>"$fmt_errors")" || fmt_status=$?
unformatted="$(grep -c '^Diff in' <<<"$fmt_output" || true)"
if [ "$fmt_status" = 0 ]; then
  echo "ok: formatted"
fi
if [ "$unformatted" -gt 0 ]; then
  echo "REPORT: cargo fmt --check finds $unformatted unformatted hunks; not failing on fmt yet"
fi
if [ "$fmt_status" != 0 ] && [ "$unformatted" = 0 ]; then
  echo "REPORT: cargo fmt could not run (exit $fmt_status); not failing on fmt yet:"
  grep -v '^Diff in' "$fmt_errors" | head -n 5 || true
elif [ "$fmt_status" != 0 ] && [ -s "$fmt_errors" ]; then
  echo "REPORT: cargo fmt also reported errors; not failing on fmt yet:"
  grep -v '^Diff in' "$fmt_errors" | head -n 5 || true
fi
rm -f "$fmt_errors"

step "cargo clippy --workspace --all-targets -- -D warnings"
cargo clippy --workspace --all-targets -- -D warnings

step "cargo test --workspace"
cargo test --workspace

step "cargo deny check advisories licenses"
cargo deny check advisories licenses

step "scripts/tests"
for script_test in scripts/tests/*.sh; do
  bash "$script_test"
done

step "./gradlew verify (lock: $gradle_lock)"
(cd apps/android && flock "$gradle_lock" ./gradlew --no-daemon verify)

echo
echo "check.sh: all gates passed"
