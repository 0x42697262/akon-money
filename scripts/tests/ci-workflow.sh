#!/usr/bin/env bash
# Proves .github/workflows/ci.yml runs the checks without secrets and writes caches only from main:
# no secrets, environment or pull_request_target, a read-only token, every cache save gated on a push
# to main in one exact if: form, the same cache restores as the release build, and every action pinned to a commit SHA.
# Usage: scripts/tests/ci-workflow.sh [CI_WORKFLOW] [RELEASE_WORKFLOW]
set -euo pipefail

repo_root="$(cd "$(dirname "$0")/../.." && pwd)"
workflow="${1:-$repo_root/.github/workflows/ci.yml}"
release_workflow="${2:-$repo_root/.github/workflows/release.yml}"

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

ci_text="$(cat "$workflow" 2>/dev/null || true)"

job_lines() {
  awk -v job="$2" '
    /^jobs:/ { in_jobs = 1; next }
    /^[^ #]/ { in_jobs = 0 }
    in_jobs && /^  [A-Za-z0-9_-]+:/ { current = $1; sub(/:$/, "", current) }
    in_jobs && current == job { print $0 }
  ' "$1" 2>/dev/null || true
}

all_job_lines() {
  awk '
    /^jobs:/ { in_jobs = 1; next }
    /^[^ #]/ { in_jobs = 0 }
    in_jobs { print $0 }
  ' "$1" 2>/dev/null || true
}

numbered_steps() {
  awk '
    /^    steps:/ { in_steps = 1; next }
    /^  [A-Za-z0-9_-]+:/ { in_steps = 0 }
    in_steps && /^      - / { step++ }
    in_steps && step > 0 { print step "\t" $0 }
  ' <<<"$1"
}

saving_steps() {
  awk -F '\t' '$2 ~ /uses: [^ ]*cache[^ ]*@/ && $2 !~ /\/restore@/ { print $1 }' <<<"$1" | sort -un
}

restoring_steps() {
  awk -F '\t' '$2 ~ /uses: [^ ]*cache[^ ]*\/restore@/ { print $1 }' <<<"$1" | sort -un
}

step_text() {
  awk -F '\t' -v step="$2" '$1 == step { print $2 }' <<<"$1"
}

restore_blocks() {
  local steps="$1" step
  for step in $(restoring_steps "$steps"); do
    step_text "$steps" "$step"
    echo "--"
  done
}

ci_steps="$(numbered_steps "$(all_job_lines "$workflow")")"
release_build_steps="$(numbered_steps "$(job_lines "$release_workflow" build)")"

runs_on_main_and_pull_requests() {
  grep -qE '^  pull_request:( *$| )' <<<"$ci_text" &&
    awk '/^  push:/ { in_push = 1; next } /^  [^ ]/ { in_push = 0 } in_push && /^ +- main$/ { found = 1 }
      END { exit !found }' <<<"$ci_text"
}
no_secrets() {
  [ -n "$ci_text" ] && ! grep -qw 'secrets' <<<"$ci_text"
}
no_environment() {
  [ -n "$ci_text" ] && ! grep -qE '^ *environment:' <<<"$ci_text"
}
no_pull_request_target() {
  [ -n "$ci_text" ] && ! grep -qF 'pull_request_target' <<<"$ci_text"
}
read_only_token() {
  grep -qE '^permissions:$' <<<"$ci_text" && grep -qE '^  contents: read$' <<<"$ci_text" &&
    ! grep -qE '^ *[a-z-]+: write' <<<"$ci_text" && ! grep -qE 'permissions: *write-all' <<<"$ci_text"
}
save_condition="^ +if: github\\.event_name == 'push' && github\\.ref == 'refs/heads/main' && "
save_condition+="steps\\.[a-z-]+\\.outputs\\.(hit-primary-key|cache-hit) != 'true'$"
saves_only_on_push_to_main() {
  local step conditions saves
  saves="$(saving_steps "$ci_steps")"
  [ -n "$saves" ] || return 1
  for step in $saves; do
    conditions="$(step_text "$ci_steps" "$step" | grep -E '^ +if:')" || return 1
    [ "$(wc -l <<<"$conditions")" = 1 ] || return 1
    grep -qE "$save_condition" <<<"$conditions" || return 1
  done
}
release_restores_the_same_caches() {
  local ci_restores
  ci_restores="$(restore_blocks "$ci_steps")"
  [ -n "$ci_restores" ] && [ "$ci_restores" = "$(restore_blocks "$release_build_steps")" ]
}
actions_pinned() {
  local uses
  uses="$(grep -E '^[[:space:]-]*uses:' <<<"$ci_text")"
  [ -n "$uses" ] && ! grep -vqE 'uses: [A-Za-z0-9_.-]+/[A-Za-z0-9_./-]+@[0-9a-f]{40}( |$)' <<<"$uses"
}

check "ci.yml runs on a push to main and on pull requests" runs_on_main_and_pull_requests
check "ci.yml uses no secrets" no_secrets
check "ci.yml has no environment" no_environment
check "ci.yml never runs on pull_request_target" no_pull_request_target
check "ci.yml has a read-only token" read_only_token
check "every cache save in ci.yml runs only on a push to main" saves_only_on_push_to_main
check "the release build restores exactly the caches ci.yml restores" release_restores_the_same_caches
check "every action in ci.yml is pinned to a 40-hex commit SHA" actions_pinned

[ "$failures" = 0 ]
