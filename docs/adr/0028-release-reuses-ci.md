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
that repeat skipped, but only on evidence that cannot come from untrusted code. The rule: skip
`scripts/check.sh` only on proof that it passed; anything unclear runs it; only a real failure fails
the release.

## Decision

- Before the build, the release `build` job runs the step "Find a passing CI run for this commit"
  (`id: ci`). It takes the commit from the checkout, `git rev-parse 'HEAD^{commit}'`, so an annotated
  tag is peeled to the commit that is built, and runs `scripts/ci-passed.sh SHA` with the job's own
  token (`GH_TOKEN: ${{ github.token }}`). No new secret, no new action: `gh` is preinstalled on the
  `ubuntu-24.04` runner and has jq built in.
- `scripts/ci-passed.sh` makes one API call (retried when it fails, see below):

  ```sh
  gh api -X GET "repos/$GITHUB_REPOSITORY/actions/workflows/ci.yml/runs" \
    -f event=push -f branch=main -f head_sha=SHA -f per_page=100 --jq '…'
  ```

  The server filters on the workflow file, event, branch and commit; the script then checks every
  field again on its side (event `push`, `head_branch` `main`, `head_sha` the exact 40-hex SHA,
  `head_repository.full_name` this repository and `path` `.github/workflows/ci.yml`) and keeps only
  the newest matching run (highest id).
  - Skip (exit 0, prints the run id): that run is already `completed` with `success`. The workflow
    outputs `checks=skip`.
  - Fail (exit 1, prints the run id): that run `completed` with `failure` or `timed_out`. The release
    fails with `::error::CI run ID on main failed for SHA. Fix main and push a new version, or re-run
    CI if it was a flake, then re-run this release`.
  - Run the checks (exit 3): no matching run (for example a tag on a commit never pushed to `main`),
    a run still queued or in progress (it is never waited for), or a run that ended with anything
    that proves neither (`cancelled`, `skipped`, `stale`, `startup_failure`, `neutral`,
    `action_required`, no conclusion). The workflow outputs `checks=run` and the build runs
    `scripts/check.sh` as before.
  - Each API call has 30 s (`timeout`); a call that fails or hangs is tried again after 5 s, 3 times
    in all. When none answers, exit 3: the checks run, the release never fails on the API. The step
    has a 5-minute timeout. A broken or unanswered lookup never turns into a skip.
  - The workflow fails the build on any other exit (2 is a usage error, a bug in the workflow).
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
- `scripts/tests/ci-passed.sh` runs the script against a fake `gh` on `PATH` (success, queued and in
  progress, failure, timed out, every other conclusion, none, pull request only, another branch,
  another commit, a commit equal but for its last digit, a 7-digit prefix, another repository,
  another workflow, API errors and hangs with retries). `scripts/tests/release-workflow.sh` checks
  the permissions, the query and its filters, the 5-minute step timeout, that `--skip-checks`
  appears once, only under `if [ "$CHECKS" = skip ]` from the lookup's output, and that exit 1
  fails the release with the recovery advice.

## Consequences

- The saving (about 12 minutes of the release's build job) comes only when the tag is pushed after
  `main`'s CI run for that commit has passed: push `main`, wait for its green check, then push the
  tag. Pushing both together (`git push origin main vX.Y.Z`) still works; the CI run is then not
  finished, the release runs `scripts/check.sh` itself and takes as long as before. It never waits,
  so it is never slower than before this change.
- If `main`'s CI failed or timed out for that commit, the release fails: fix `main` and push a new
  version, or re-run CI if it was a flake, then re-run the release. A cancelled run (for example a
  queued run replaced by a newer push, ADR 0023) proves nothing, so the release just runs the checks.
- A `main` CI run that passed despite a flaky check is trusted as it is; it is the same check.
- A local `scripts/release-android.sh` still runs `scripts/check.sh` unless `--skip-checks` is given.
