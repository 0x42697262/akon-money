#!/usr/bin/env bash
# Proves the owner's real sync hostname appears nowhere in the repository, docs included: the app
# gets its server URL only from the Gradle property akon.syncServerUrl (in CI, a GitHub variable),
# the server never needs its public name, and docs use sync.example.com (RFC 2606). Searches every
# tracked and untracked file that git does not ignore, case-insensitively, and the messages of the
# branch's commits not on main (older history cannot change; only where a local main exists, so
# CI, which checks out one ref, skips that part and a local run before merging is the check). The pattern is built from parts so
# this script does not match itself; no-owner-hostname-guard.sh tests this guard.
# Usage: scripts/tests/no-owner-hostname.sh [REPO_DIR]
set -euo pipefail

repo="${1:-$(cd "$(dirname "$0")/../.." && pwd)}"
owner_domain="wineff"
owner_domain+='\.net'

if matches="$(git -C "$repo" grep --untracked -n -i -I -E -e "$owner_domain")"; then
  echo "FAIL: the owner's domain appears in the repository (use sync.example.com in docs):"
  sed 's/^/    /' <<<"$matches"
  exit 1
fi
if git -C "$repo" rev-parse -q --verify main >/dev/null &&
   messages="$(git -C "$repo" log --format='%h %B' main..HEAD | grep -i -E -e "$owner_domain")"; then
  echo "FAIL: the owner's domain appears in a commit message of this branch (reword it before merging):"
  sed 's/^/    /' <<<"$messages"
  exit 1
fi
echo "ok: the owner's domain appears nowhere in the repository"
