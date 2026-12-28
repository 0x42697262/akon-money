#!/usr/bin/env bash
# Proves the hostname guard (no-owner-hostname.sh) itself works: run against a scratch repository,
# it fails on the owner's domain planted in a tracked file, in an untracked file, in capitals and in
# a commit message of the branch, and passes on a clean one. A broken pattern fails this test.
# Usage: scripts/tests/no-owner-hostname-guard.sh
set -euo pipefail

guard="$(cd "$(dirname "$0")" && pwd)/no-owner-hostname.sh"
sandbox="$(mktemp -d)"
trap 'rm -rf "$sandbox"' EXIT
domain="wineff"
domain+=".net"

failed=0
expect() {
  local want="$1" what="$2" repo="$3" status=0
  bash "$guard" "$repo" > "$sandbox/out" 2>&1 || status=$?
  if { [ "$want" = fail ] && [ "$status" -eq 1 ] && grep -q "^FAIL" "$sandbox/out"; } ||
     { [ "$want" = pass ] && [ "$status" -eq 0 ]; }; then
    echo "ok: the guard ${want/pass/passe}s $what"
  else
    echo "FAIL: the guard should $want $what (exit $status):"
    sed 's/^/    /' "$sandbox/out"
    failed=1
  fi
}

fresh() {
  local repo="$sandbox/$1"
  git init -q -b main "$repo"
  git -C "$repo" -c user.name=t -c user.email=t@example.com commit -q --allow-empty -m "chore: start"
  git -C "$repo" checkout -q -b lane
  mkdir -p "$repo/docs"
  echo "sync.example.com" > "$repo/docs/runbook.md"
  git -C "$repo" add docs/runbook.md
  git -C "$repo" -c user.name=t -c user.email=t@example.com commit -q -m "docs: runbook"
  echo "$repo"
}

expect pass "a clean repository" "$(fresh clean)"

repo="$(fresh tracked)"
echo "https://sync.$domain" >> "$repo/docs/runbook.md"
git -C "$repo" add docs/runbook.md
expect fail "the domain in a tracked file" "$repo"

repo="$(fresh untracked)"
echo "sync.$domain" > "$repo/docs/notes.md"
expect fail "the domain in an untracked file" "$repo"

repo="$(fresh capitals)"
echo "SYNC.${domain^^}" > "$repo/docs/notes.md"
expect fail "the domain in capitals" "$repo"

repo="$(fresh message)"
git -C "$repo" -c user.name=t -c user.email=t@example.com commit -q --allow-empty -m "chore: point at sync.$domain"
expect fail "the domain in a commit message of the branch" "$repo"

exit "$failed"
