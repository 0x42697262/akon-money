#!/usr/bin/env bash
# The devshells (and CI's release shell) have no python3 or jq, so no test script may call them:
# a script that does fails for everyone but a machine that happens to have them.
# Usage: scripts/tests/tests-need-no-python.sh
set -euo pipefail

repo_root="$(cd "$(dirname "$0")/../.." && pwd)"
failed=0
for script in "$repo_root"/scripts/*.sh "$repo_root"/scripts/tests/*.sh; do
  [ "$(basename "$script")" = "tests-need-no-python.sh" ] && continue
  if grep -nE '(^|[^[:alnum:]_-])(python3?|jq)([[:space:]]|$)' "$script" | grep -vE '^[0-9]+:[[:space:]]*#' >/dev/null; then
    echo "FAIL: $(basename "$script") calls python or jq, which the devshells do not provide"
    failed=1
  fi
done
[ "$failed" -eq 0 ] && echo "ok: no test script calls python or jq"
exit "$failed"
