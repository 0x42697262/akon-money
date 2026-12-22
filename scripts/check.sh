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
if cargo fmt --all --check >/dev/null 2>&1; then
  echo "ok: formatted"
else
  unformatted="$(cargo fmt --all --check 2>/dev/null | grep -c '^Diff in' || true)"
  echo "REPORT: cargo fmt --check finds $unformatted unformatted hunks; not failing on fmt yet"
fi

step "cargo clippy --workspace --all-targets"
cargo clippy --workspace --all-targets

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
