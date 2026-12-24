#!/usr/bin/env bash
# Asks the GitHub API whether ci.yml passed on a push to main for exactly this commit, so the release
# build can skip running scripts/check.sh again (ADR 0028). Only a push run on main of this repository's
# .github/workflows/ci.yml for the exact SHA counts: pull request runs, other branches, other commits and
# forks never do. The newest such run decides, and only once it has completed: a queued or running one is
# not waited for, so the release runs the checks itself and is never slower than without this lookup.
# Only a completed failure or timed_out fails the release; anything that proves neither (cancelled, skipped,
# no conclusion, ...) runs the checks. Prints the deciding run's id when it passed or failed.
# Needs GITHUB_REPOSITORY and a gh token with actions: read.
# An API call that fails or hangs is retried; when it keeps failing, the checks run.
# Exit: 0 passed, 3 no proof either way (run the checks), 1 failed or timed out, 2 usage.
# Usage: scripts/ci-passed.sh COMMIT_SHA
set -euo pipefail

readonly CI_WORKFLOW_FILE="ci.yml"
readonly CI_WORKFLOW_PATH=".github/workflows/ci.yml"
readonly CI_EVENT="push"
readonly CI_BRANCH="main"
readonly RUNS_PER_PAGE=100
readonly API_ATTEMPTS=3
readonly API_RETRY_SECONDS="${AKON_CI_API_RETRY_SECONDS:-5}"
readonly API_TIMEOUT_SECONDS="${AKON_CI_API_TIMEOUT_SECONDS:-30}"
readonly EXIT_PASSED=0
readonly EXIT_FAILED=1
readonly EXIT_USAGE=2
readonly EXIT_RUN_CHECKS=3

sha="${1:-}"
repo="${GITHUB_REPOSITORY:-}"
if [ "$#" != 1 ] || ! [[ "$sha" =~ ^[0-9a-f]{40}$ ]]; then
  echo "ERROR: usage: scripts/ci-passed.sh COMMIT_SHA (40 lowercase hex digits), got '$sha'" >&2
  exit "$EXIT_USAGE"
fi
if ! [[ "$repo" =~ ^[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+$ ]]; then
  echo "ERROR: GITHUB_REPOSITORY must be OWNER/REPO, got '$repo'" >&2
  exit "$EXIT_USAGE"
fi

if ! [[ "$API_RETRY_SECONDS" =~ ^[0-9]+$ && "$API_TIMEOUT_SECONDS" =~ ^[1-9][0-9]*$ ]]; then
  echo "ERROR: AKON_CI_API_RETRY_SECONDS and AKON_CI_API_TIMEOUT_SECONDS must be whole numbers" >&2
  exit "$EXIT_USAGE"
fi

newest_run() {
  local runs
  if ! runs="$(timeout "$API_TIMEOUT_SECONDS" gh api -X GET "repos/$repo/actions/workflows/$CI_WORKFLOW_FILE/runs" \
    -f "event=$CI_EVENT" -f "branch=$CI_BRANCH" -f "head_sha=$sha" -f "per_page=$RUNS_PER_PAGE" \
    --jq '.workflow_runs[] | [.id, .event, .head_branch, .head_sha, .status, (.conclusion // ""),
      .head_repository.full_name, .path] | @tsv')"; then
    echo "WARNING: the GitHub API did not answer which CI runs exist for $sha" >&2
    return 1
  fi
  awk -F '\t' -v event="$CI_EVENT" -v branch="$CI_BRANCH" -v sha="$sha" -v repo="$repo" \
    -v path="$CI_WORKFLOW_PATH" '
      $1 ~ /^[0-9]+$/ && $2 == event && $3 == branch && $4 == sha && $7 == repo && $8 == path {
        if (!found || $1 + 0 > newest + 0) { newest = $1; line = $1 "\t" $5 "\t" $6 }
        found = 1
      }
      END { if (found) print line }
    ' <<<"$runs"
}

attempt=1
until run="$(newest_run)"; do
  if [ "$attempt" -ge "$API_ATTEMPTS" ]; then
    echo "No answer from the GitHub API after $attempt attempts; the release runs scripts/check.sh" >&2
    exit "$EXIT_RUN_CHECKS"
  fi
  attempt=$((attempt + 1))
  sleep "$API_RETRY_SECONDS"
done
if [ -z "$run" ]; then
  echo "No $CI_EVENT run of $CI_WORKFLOW_PATH on $CI_BRANCH for $sha; the release runs scripts/check.sh" >&2
  exit "$EXIT_RUN_CHECKS"
fi
IFS=$'\t' read -r run_id run_status run_conclusion <<<"$run"
if [ "$run_status" != completed ]; then
  echo "CI run $run_id on $sha is '$run_status'; not waiting, the release runs scripts/check.sh" \
    "(push the tag after main's CI has passed to skip it)" >&2
  exit "$EXIT_RUN_CHECKS"
fi
case "$run_conclusion" in
  success)
    echo "CI run $run_id already passed on $sha" >&2
    echo "$run_id"
    exit "$EXIT_PASSED"
    ;;
  failure | timed_out)
    echo "ERROR: CI run $run_id on $sha ended with '$run_conclusion'" >&2
    echo "$run_id"
    exit "$EXIT_FAILED"
    ;;
  *)
    echo "CI run $run_id on $sha ended with '${run_conclusion:-no conclusion}', which proves nothing;" \
      "the release runs scripts/check.sh" >&2
    exit "$EXIT_RUN_CHECKS"
    ;;
esac
