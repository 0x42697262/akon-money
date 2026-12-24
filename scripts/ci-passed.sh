#!/usr/bin/env bash
# Asks the GitHub API whether ci.yml passed on a push to main for exactly this commit, so the release
# build can skip running scripts/check.sh again (ADR 0027). Only a push run on main of this repository's
# .github/workflows/ci.yml for the exact SHA counts: pull request runs, other branches, other commits and
# forks never do. The newest such run decides; a queued or running one is polled until it ends.
# Prints the passing run's id. Needs GITHUB_REPOSITORY and a gh token with actions: read.
# Exit: 0 passed, 3 no such run (run the checks), 1 failed, cancelled, timed out or the API failed, 2 usage.
# Usage: scripts/ci-passed.sh COMMIT_SHA
set -euo pipefail

readonly CI_WORKFLOW_FILE="ci.yml"
readonly CI_WORKFLOW_PATH=".github/workflows/ci.yml"
readonly CI_EVENT="push"
readonly CI_BRANCH="main"
readonly POLL_SECONDS="${AKON_CI_POLL_SECONDS:-60}"
readonly MAX_POLLS="${AKON_CI_MAX_POLLS:-45}"
readonly RUNS_PER_PAGE=100
readonly EXIT_PASSED=0
readonly EXIT_FAILED=1
readonly EXIT_USAGE=2
readonly EXIT_NONE=3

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
if ! [[ "$POLL_SECONDS" =~ ^[0-9]+$ && "$MAX_POLLS" =~ ^[0-9]+$ ]]; then
  echo "ERROR: AKON_CI_POLL_SECONDS and AKON_CI_MAX_POLLS must be whole numbers" >&2
  exit "$EXIT_USAGE"
fi

newest_run() {
  local runs
  if ! runs="$(gh api -X GET "repos/$repo/actions/workflows/$CI_WORKFLOW_FILE/runs" \
    -f "event=$CI_EVENT" -f "branch=$CI_BRANCH" -f "head_sha=$sha" -f "per_page=$RUNS_PER_PAGE" \
    --jq '.workflow_runs[] | [.id, .event, .head_branch, .head_sha, .status, (.conclusion // ""),
      .head_repository.full_name, .path] | @tsv')"; then
    echo "ERROR: the GitHub API did not answer which CI runs exist for $sha" >&2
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

polls=0
seen=""
while :; do
  run="$(newest_run)" || exit "$EXIT_FAILED"
  if [ -z "$run" ]; then
    if [ -n "$seen" ]; then
      echo "ERROR: CI run $seen for $sha is gone from the API" >&2
      exit "$EXIT_FAILED"
    fi
    echo "No $CI_EVENT run of $CI_WORKFLOW_PATH on $CI_BRANCH for $sha; the release runs scripts/check.sh" >&2
    exit "$EXIT_NONE"
  fi
  IFS=$'\t' read -r run_id run_status run_conclusion <<<"$run"
  seen="$run_id"
  if [ "$run_status" = completed ]; then
    if [ "$run_conclusion" = success ]; then
      echo "CI run $run_id already passed on $sha" >&2
      echo "$run_id"
      exit "$EXIT_PASSED"
    fi
    echo "ERROR: CI run $run_id on $sha ended with '${run_conclusion:-no conclusion}'; fix main or re-run it" >&2
    exit "$EXIT_FAILED"
  fi
  if [ "$polls" -ge "$MAX_POLLS" ]; then
    echo "ERROR: CI run $run_id on $sha is still '$run_status' after $polls polls of ${POLL_SECONDS}s" >&2
    exit "$EXIT_FAILED"
  fi
  polls=$((polls + 1))
  echo "CI run $run_id on $sha is '$run_status'; checking again in ${POLL_SECONDS}s ($polls/$MAX_POLLS)" >&2
  sleep "$POLL_SECONDS"
done
