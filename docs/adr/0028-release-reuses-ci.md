# 0028. The release build skips scripts/check.sh when CI on main already passed on the same commit

- Status: accepted
- Amends: [0022](0022-release-apk-from-github-actions.md) (the release `build` job ran `scripts/check.sh`
  every time)
- Builds on: [0023](0023-ci-and-caches.md) (`ci.yml` checks every push to `main`)
- Recorded from: the owner's request (2026-12-24), `.github/workflows/release.yml`,
  `scripts/ci-passed.sh`, `scripts/tests/ci-passed.sh` and `scripts/tests/release-workflow.sh`

## Context

A release is tagged on a commit that is already on `main`, and `ci.yml` (ADR 0023) ran
`scripts/check.sh` on it when it was pushed. The release `build` job then ran `scripts/check.sh`
again: about 12 of a release's 24 minutes, repeating a result GitHub already has. The owner wants
that repeat skipped, but only on evidence that cannot come from untrusted code.

## Decision

- Before the build, the release `build` job runs the step "Find a passing CI run for this commit"
  (`id: ci`). It takes the commit from the checkout, `git rev-parse 'HEAD^{commit}'`, so an annotated
  tag is peeled to the commit that is built, and runs `scripts/ci-passed.sh SHA` with the job's own
  token (`GH_TOKEN: ${{ github.token }}`). No new secret, no new action: `gh` is preinstalled on the
  `ubuntu-24.04` runner and has jq built in.
- `scripts/ci-passed.sh` makes one API call, repeated while it polls:

  ```sh
  gh api -X GET "repos/$GITHUB_REPOSITORY/actions/workflows/ci.yml/runs" \
    -f event=push -f branch=main -f head_sha=SHA -f per_page=100 --jq '…'
  ```

  The server filters on the workflow file, event, branch and commit; the script then checks every
  field again on its side (event `push`, `head_branch` `main`, `head_sha` the exact 40-hex SHA,
  `head_repository.full_name` this repository and `path` `.github/workflows/ci.yml`) and keeps only
  the newest matching run (highest id).
  - That run `completed` with `success`: exit 0 and print the run id. The workflow outputs
    `checks=skip`.
  - Queued or in progress: poll every 60 s, at most 45 times (`AKON_CI_POLL_SECONDS`,
    `AKON_CI_MAX_POLLS`); then decide as above.
  - Completed with anything else (failure, cancelled, timed out, no conclusion), still running after
    the last poll, gone from the API while polling, or the API failing: exit 1, and the release
    fails with an `::error::` naming the commit. A broken or unanswered lookup never turns into a skip.
  - No matching run: exit 3. The workflow outputs `checks=run` and the build runs `scripts/check.sh`
    as before, e.g. for a tag on a commit that was never pushed to `main`.
- The build step reads `steps.ci.outputs.checks`: `skip` adds `--skip-checks` and sets
  `AKON_SKIP_CHECKS_REASON="CI run ID already passed on SHA"`, which `scripts/release-android.sh` adds
  to its warning, so the log says why; `run` passes no flag; any other value fails the build.
- Permissions: the `build` job is exactly `contents: read` and `actions: read` (to list runs). The
  `sign` job is unchanged (`contents: write` only); it never reads Actions runs.

## Why the evidence cannot be forged

- The only runs accepted are `push` runs of this repository's `.github/workflows/ci.yml` on `main`,
  for the exact commit being built. `ci.yml` runs only on `push` to `main` and on `pull_request`
  (ADR 0023), never on tags, `workflow_dispatch` or `pull_request_target`.
- A pull request, including one from a fork, creates only `pull_request` runs, which are rejected
  whatever their branch or result. A fork cannot create a `push` run in this repository, and a push
  run on any other branch is rejected. Only someone who can push to `main` can create an accepted run,
  and that person can already change what a release builds.
- Run records are written by GitHub, not by the workflow: the conclusion is the jobs' result, and a
  step cannot set it to `success` while `scripts/check.sh` fails.
- The accepted run checked the same commit the release builds, so it ran that commit's
  `scripts/check.sh` and `ci.yml`. A commit that weakened them would have weakened the release's own
  `scripts/check.sh` run just the same; skipping adds no new trust.
- Without that evidence the release runs `scripts/check.sh` itself; with contrary evidence it fails.
- `scripts/tests/ci-passed.sh` runs the script against a fake `gh` on `PATH` (success, in progress
  then success or failure, failure, cancelled, timed out, none, pull request only, another branch,
  another commit, another repository, another workflow, API errors). `scripts/tests/release-workflow.sh`
  checks the permissions, the query and its filters, that `--skip-checks` appears once, only under
  `if [ "$CHECKS" = skip ]` from the lookup's output, and that anything but none found fails.

## Consequences

- A release on a commit whose `main` CI passed only builds and signs (about 12 minutes saved). A tag
  pushed right after `main` waits for that CI run (up to 45 minutes) instead of checking twice.
- If `main`'s CI failed or was cancelled for that commit (for example a queued run replaced by a
  newer push, ADR 0023), the release fails. Fix `main` and tag the fixed commit, or re-run the
  cancelled CI run and then re-run the release.
- A `main` CI run that passed despite a flaky check is trusted as it is; it is the same check.
- A local `scripts/release-android.sh` still runs `scripts/check.sh` unless `--skip-checks` is given.
