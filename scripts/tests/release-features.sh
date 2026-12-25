#!/usr/bin/env bash
# Proves the app's library never gets a test-only feature: the plaintext sync entry points
# (store `plaintext-sync`), the plaintext envelope and the in-memory keystore (sync
# `plaintext-test-envelope`, `test-keystore`) stay out of crates/ffi's normal dependency graph,
# for the host and for the phone.
# Usage: scripts/tests/release-features.sh
set -euo pipefail

repo_root="$(cd "$(dirname "$0")/../.." && pwd)"
cd "$repo_root"

forbidden='plaintext-sync|plaintext-test-envelope|test-keystore'
for target in "" "--target aarch64-linux-android"; do
  for crate in store sync; do
    # shellcheck disable=SC2086
    tree="$(cargo tree --offline --locked -p ffi -e normal,features -i "$crate" $target 2>/dev/null)"
    if grep -Eq "$forbidden" <<<"$tree"; then
      echo "FAIL: crates/ffi enables a test-only feature of $crate ${target:-(host)}:"
      grep -E "$forbidden" <<<"$tree"
      exit 1
    fi
  done
done
echo "ok: no test-only feature reaches crates/ffi"
