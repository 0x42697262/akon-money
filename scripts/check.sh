#!/usr/bin/env bash
# The one gate before a commit or a release: Rust format, clippy, tests, cargo-deny,
# the same checks on the Cloudflare Worker's and the self-hosted server's own workspaces, the script tests
# (among them the contract suite against the real akon-sync over HTTP), then the Android verify task
# under the shared Gradle lock.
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

step "cargo fmt --all --check"
fmt_status=0
fmt_errors="$(mktemp)"
fmt_output="$(cargo fmt --all --check 2>"$fmt_errors")" || fmt_status=$?
unformatted="$(grep -c '^Diff in' <<<"$fmt_output" || true)"
if [ "$fmt_status" = 0 ]; then
  rm -f "$fmt_errors"
  echo "ok: formatted"
else
  if [ "$unformatted" -gt 0 ]; then
    echo "FAIL: cargo fmt --check finds $unformatted unformatted hunks; run cargo fmt --all:"
    grep '^Diff in' <<<"$fmt_output" | head -n 20 || true
  fi
  if [ "$unformatted" = 0 ]; then
    echo "FAIL: cargo fmt could not run (exit $fmt_status):"
    head -n 5 "$fmt_errors" || true
  elif [ -s "$fmt_errors" ]; then
    echo "FAIL: cargo fmt also reported errors:"
    head -n 5 "$fmt_errors" || true
  fi
  rm -f "$fmt_errors"
  exit 1
fi

step "cargo clippy --workspace --all-targets -- -D warnings"
cargo clippy --workspace --all-targets -- -D warnings

step "cargo test --workspace"
cargo test --workspace

step "cargo deny check advisories licenses"
cargo deny check advisories licenses

worker_manifest=server/cloudflare/Cargo.toml
step "Cloudflare Worker ($worker_manifest): fmt, clippy (wasm32), cargo deny"
cargo fmt --manifest-path "$worker_manifest" --check
cargo clippy --manifest-path "$worker_manifest" --target wasm32-unknown-unknown --all-targets -- -D warnings
cargo deny --manifest-path "$worker_manifest" check --config server/cloudflare/deny.toml advisories licenses

selfhost_manifest=server/selfhost/Cargo.toml
step "Self-hosted server ($selfhost_manifest): fmt, clippy, tests, cargo deny"
cargo fmt --manifest-path "$selfhost_manifest" --check
cargo clippy --manifest-path "$selfhost_manifest" --all-targets -- -D warnings
cargo test --manifest-path "$selfhost_manifest"
cargo deny --manifest-path "$selfhost_manifest" check --config server/selfhost/deny.toml advisories licenses

step "scripts/tests"
for script_test in scripts/tests/*.sh; do
  bash "$script_test"
done

step "./gradlew verify (lock: $gradle_lock)"
(cd apps/android && flock "$gradle_lock" ./gradlew --no-daemon verify)

echo
echo "check.sh: all gates passed"
