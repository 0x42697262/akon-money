#!/usr/bin/env bash
# Proves .github/workflows/release.yml keeps the key away from the build: no secrets outside the sign
# job, no build code in it, the sign shell built before the key exists, the key always removed, the
# build only restoring caches, no cache in the sign job, and every action pinned to a commit SHA. Also that
# the build skips scripts/check.sh only when scripts/ci-passed.sh found a passing push-to-main CI run for
# the checked-out commit, that the lookup never waits (a 5-minute step timeout), that its exit 1 (a failed
# or timed-out run) fails the release with recovery advice while exit 3 runs the checks, and that only the
# build job can read Actions runs (ADR 0028). Also that the build step passes the sync server's URL and
# pinned key from the repository variables (public values, never secrets) and that
# scripts/release-android.sh forwards them to Gradle as akon.syncServerUrl and akon.syncServerKey
# (ADR 0031).
# Usage: scripts/tests/release-workflow.sh [WORKFLOW [CI_PASSED_SCRIPT [RELEASE_SCRIPT]]]
# The single-quoted patterns match literal $ text in the workflow and the script.
# shellcheck disable=SC2016
set -euo pipefail

repo_root="$(cd "$(dirname "$0")/../.." && pwd)"
workflow="${1:-$repo_root/.github/workflows/release.yml}"
ci_passed="${2:-$repo_root/scripts/ci-passed.sh}"

readonly LOOKUP_MAX_MINUTES=5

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

permissions_of() {
  awk -F '\t' '
    $2 ~ /^    permissions:/ { inside = 1; rest = $2; sub(/^    permissions: */, "", rest); if (rest != "") print rest; next }
    inside && $2 ~ /^      [^ ]/ { line = $2; sub(/^ +/, "", line); print line; next }
    inside { exit }
  ' <<<"$1" | sort | paste -sd ',' -
}
build_permissions_exact() {
  [ "$(permissions_of "$build")" = "actions: read,contents: read" ]
}
sign_permissions_exact() {
  [ "$(permissions_of "$sign")" = "contents: write" ] && ! grep -qE $'\t +actions:' <<<"$sign"
}

lookup_line="$(first_line "$build" "id: ci")"
lookup=""
if [ -n "$lookup_line" ]; then
  lookup="$(step_of "$build" "$lookup_line")"
fi
build_line="$(first_line "$build" "release-android.sh")"
build_step=""
if [ -n "$build_line" ]; then
  build_step="$(step_of "$build" "$build_line")"
fi
checkout_line="$(first_line "$build" "uses: actions/checkout@")"

lookup_asks_about_the_checked_out_commit() {
  [ -n "$lookup" ] && grep -qE $'\t +id: ci$' <<<"$lookup" \
    && grep -qF $'\t''          sha="$(git rev-parse '\''HEAD^{commit}'\'')"' <<<"$lookup" \
    && grep -qF 'run_id="$(scripts/ci-passed.sh "$sha")" || status=$?' <<<"$lookup" \
    && grep -qE $'\t +GH_TOKEN: \\$\\{\\{ github\\.token \\}\\}$' <<<"$lookup" \
    && [ -n "$checkout_line" ] && [ -n "$build_line" ] \
    && [ "$checkout_line" -lt "$lookup_line" ] && [ "$lookup_line" -lt "$build_line" ]
}
ci_query_filters_push_main_and_sha() {
  [ -f "$ci_passed" ] \
    && grep -qxF 'readonly CI_WORKFLOW_FILE="ci.yml"' "$ci_passed" \
    && grep -qxF 'readonly CI_EVENT="push"' "$ci_passed" \
    && grep -qxF 'readonly CI_BRANCH="main"' "$ci_passed" \
    && grep -qF 'gh api -X GET "repos/$repo/actions/workflows/$CI_WORKFLOW_FILE/runs"' "$ci_passed" \
    && grep -qF -- '-f "event=$CI_EVENT" -f "branch=$CI_BRANCH" -f "head_sha=$sha"' "$ci_passed" \
    && grep -qF '$2 == event && $3 == branch && $4 == sha && $7 == repo && $8 == path' "$ci_passed"
}
skip_checks_only_when_ci_passed() {
  local skip_lines control
  skip_lines="$(grep -c -- '--skip-checks' "$workflow" || true)"
  [ "$skip_lines" = 1 ] && [ -n "$build_step" ] && grep -qF -- '--skip-checks' <<<"$build_step" \
    && grep -qE $'\t +CHECKS: \\$\\{\\{ steps\\.ci\\.outputs\\.checks \\}\\}$' <<<"$build_step" \
    && ! grep -qE $'\t +if:' <<<"$build_step" || return 1
  control="$(awk -F '\t' '
    $2 ~ /^ +(if|elif|else|fi)( |;|$)/ { last = $2 }
    index($2, "--skip-checks") { print last; exit }
  ' <<<"$build_step")"
  [ "$control" = '          if [ "$CHECKS" = skip ]; then' ] \
    && grep -qF $'\t''            skip_checks=(--skip-checks)' <<<"$build_step" \
    && grep -qF '          elif [ "$CHECKS" != run ]; then' <<<"$build_step"
}
lookup_does_not_wait() {
  local minutes
  minutes="$(awk -F '\t' '$2 ~ /^        timeout-minutes: [0-9]+$/ { sub(/.*: /, "", $2); print $2 }' <<<"$lookup")"
  [ -n "$minutes" ] && [ "$minutes" -le "$LOOKUP_MAX_MINUTES" ]
}
failed_ci_fails_the_release() {
  [ -n "$lookup" ] \
    && [ "$(grep -c 'checks=skip' "$workflow" || true)" = 1 ] \
    && [ "$(grep -c 'checks=run' "$workflow" || true)" = 1 ] \
    && grep -qE $'\t {12}0\\) echo "checks=skip" >> "\\$GITHUB_OUTPUT" ;;$' <<<"$lookup" \
    && grep -qE $'\t {12}3\\) echo "checks=run" >> "\\$GITHUB_OUTPUT" ;;$' <<<"$lookup" \
    && grep -qE $'\t {12}1\\) echo "::error::CI run \\$run_id on main failed for \\$sha[^"]*re-run CI[^"]*re-run[^"]*"; exit 1 ;;$' <<<"$lookup" \
    && grep -qE $'\t {12}\\*\\) echo "::error::[^"]*"; exit 1 ;;$' <<<"$lookup" \
    && ! grep -qE 'continue-on-error' <<<"$build"
}

release_script="${3:-$repo_root/scripts/release-android.sh}"
sync_server_from_variables() {
  [ -n "$build_step" ] \
    && grep -qE $'\t +AKON_SYNC_SERVER_URL: \\$\\{\\{ vars\\.AKON_SYNC_SERVER_URL \\}\\}$' <<<"$build_step" \
    && grep -qE $'\t +AKON_SYNC_SERVER_KEY: \\$\\{\\{ vars\\.AKON_SYNC_SERVER_KEY \\}\\}$' <<<"$build_step" \
    && ! grep -qE 'secrets\.AKON_SYNC' "$workflow"
}
release_script_passes_sync_server() {
  [ -f "$release_script" ] \
    && grep -qF -- '-Pakon.syncServerUrl="$AKON_SYNC_SERVER_URL"' "$release_script" \
    && grep -qF -- '-Pakon.syncServerKey="$AKON_SYNC_SERVER_KEY"' "$release_script"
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
check "the build job's token is exactly contents: read and actions: read" build_permissions_exact
check "the sign job's token is exactly contents: write, with no actions: permission" sign_permissions_exact
check "after checkout and before the build, the CI lookup asks about the checked-out commit" \
  lookup_asks_about_the_checked_out_commit
check "the CI lookup asks only for ci.yml push runs on main for the exact SHA" ci_query_filters_push_main_and_sha
check "--skip-checks is passed only when the CI lookup's output is skip" skip_checks_only_when_ci_passed
check "the CI lookup never waits for a run: its step times out within $LOOKUP_MAX_MINUTES minutes" lookup_does_not_wait
check "a failed or timed-out CI run fails the release with recovery advice; exit 3 runs the checks" \
  failed_ci_fails_the_release
check "the build step takes the sync server's URL and key from repository variables, never secrets" \
  sync_server_from_variables
check "release-android.sh passes them to Gradle as akon.syncServerUrl and akon.syncServerKey" \
  release_script_passes_sync_server

[ "$failures" = 0 ]
