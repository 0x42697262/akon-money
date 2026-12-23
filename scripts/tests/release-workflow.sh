#!/usr/bin/env bash
# Proves .github/workflows/release.yml keeps the key away from the build: no secrets outside the sign
# job, no build code in it, the sign shell built before the key exists, the key always removed, the
# build only restoring caches, no cache in the sign job, and every action pinned to a commit SHA.
# Usage: scripts/tests/release-workflow.sh [WORKFLOW]
set -euo pipefail

repo_root="$(cd "$(dirname "$0")/../.." && pwd)"
workflow="${1:-$repo_root/.github/workflows/release.yml}"

failures=0
check() {
  local name="$1"
  shift
  if "$@"; then
    echo "ok: $name"
  else
    echo "FAIL: $name"
    failures=$((failures + 1))
  fi
}

job_lines() {
  awk -v job="$1" '
    /^jobs:/ { in_jobs = 1; next }
    /^[^ #]/ { in_jobs = 0 }
    in_jobs && /^  [A-Za-z0-9_-]+:/ { current = $1; sub(/:$/, "", current) }
    in_jobs && current == job { print NR "\t" $0 }
  ' "$workflow"
}

first_line() {
  awk -F '\t' -v text="$2" 'index($2, text) { print $1; exit }' <<<"$1"
}

step_of() {
  local lines="$1" line="$2"
  awk -F '\t' -v line="$line" '
    $2 ~ /^      - / { if ($1 > line) exit; step = "" }
    { step = step $0 "\n" }
    END { printf "%s", step }
  ' <<<"$lines"
}

build="$(job_lines build)"
sign="$(job_lines sign)"
outside_sign="$(awk -v first="$(awk -F '\t' 'NR == 1 { print $1 }' <<<"$sign")" \
  -v last="$(awk -F '\t' 'END { print $1 }' <<<"$sign")" 'NR < first || NR > last' "$workflow")"
prewarm="$(first_line "$sign" "nix develop .#sign --command true")"
first_secret="$(first_line "$sign" "secrets.")"
key_removal="$(first_line "$sign" "rm -f apps/android/release.keystore")"

has_jobs() {
  [ -n "$build" ] && [ -n "$sign" ] && grep -qE $'\t +needs: build$' <<<"$sign"
}
build_has_no_secrets() {
  ! grep -qE 'environment:|secrets\.' <<<"$build"
}
secrets_only_in_sign() {
  ! grep -qF 'secrets.' <<<"$outside_sign"
}
sign_runs_no_build_code() {
  ! grep -qE 'gradlew|cargo|check\.sh|release-android\.sh' <<<"$sign"
}
prewarm_before_key() {
  [ -n "$prewarm" ] && [ -n "$first_secret" ] && [ "$prewarm" -lt "$first_secret" ]
}
key_removal_always_runs() {
  [ -n "$key_removal" ] && grep -qE $'\t +if: always\\(\\)$' <<<"$(step_of "$sign" "$key_removal")"
}
build_never_saves_a_cache() {
  ! grep -E $'\t *(- )?uses: [^ ]*cache[^ ]*@' <<<"$build" | grep -vqE '/restore@'
}
sign_has_no_cache() {
  ! grep -qi 'cache' <<<"$sign"
}
actions_pinned() {
  local uses
  uses="$(grep -E '^[[:space:]-]*uses:' "$workflow")"
  [ -n "$uses" ] && ! grep -vqE 'uses: [A-Za-z0-9_.-]+/[A-Za-z0-9_./-]+@[0-9a-f]{40}( |$)' <<<"$uses"
}

check "the workflow has a build job and a sign job that needs it" has_jobs
check "the build job has no environment and no secrets" build_has_no_secrets
check "no secret is used outside the sign job" secrets_only_in_sign
check "the sign job runs no gradlew, cargo, check.sh or release-android.sh" sign_runs_no_build_code
check "the sign shell is built before the key is written" prewarm_before_key
check "the key removal step runs always" key_removal_always_runs
check "the build job only restores caches and never saves one" build_never_saves_a_cache
check "the sign job has no cache step" sign_has_no_cache
check "every action is pinned to a 40-hex commit SHA" actions_pinned

[ "$failures" = 0 ]
