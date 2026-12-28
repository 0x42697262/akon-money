#!/usr/bin/env bash
# Proves the owner's real sync hostname appears nowhere in the repository, docs included: the app
# gets its server URL only from the Gradle property akon.syncServerUrl (in CI, a GitHub variable),
# the server never needs its public name, and docs use sync.example.com (RFC 2606). Searches every
# tracked and untracked file that git does not ignore, case-insensitively. The pattern is built
# from parts so this script does not match itself.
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
echo "ok: the owner's domain appears nowhere in the repository"
