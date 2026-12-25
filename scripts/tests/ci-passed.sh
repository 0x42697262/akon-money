#!/usr/bin/env bash
# Proves scripts/ci-passed.sh trusts only a push-to-main run of ci.yml in this repository for the exact
# commit: success passes (exit 0), a queued or running one is not waited for (exit 3, run the checks),
# only a failed or timed-out run fails (exit 1, printing its id), any other conclusion (cancelled, skipped,
# none, ...) runs the checks (exit 3), and pull request, other-branch, other-commit or fork runs count as no
# run (exit 3). A failing or hanging API call is retried 3 times in all, then the checks run (exit 3).
# Runs the script against a fake gh on PATH that replays canned API answers.
# Usage: scripts/tests/ci-passed.sh
set -euo pipefail

repo_root="$(cd "$(dirname "$0")/../.." && pwd)"
sandbox="$(mktemp -d)"
trap 'rm -rf "$sandbox"' EXIT

repo="owner/akon-money"
sha="0123456789abcdef0123456789abcdef01234567"
other_sha="89abcdef0123456789abcdef0123456789abcdef"
ci_path=".github/workflows/ci.yml"

mkdir -p "$sandbox/bin"
cat >"$sandbox/bin/gh" <<'STUB'
#!/usr/bin/env bash
sleep "${FAKE_GH_DELAY:-0}"
printf '.' >>"$FAKE_GH_DIR/count"
printf '%s\n' "$*" >>"$FAKE_GH_DIR/calls"
count=$(($(wc -c <"$FAKE_GH_DIR/count") + 0))
answer="$FAKE_GH_DIR/answer.$count"
if [ ! -f "$answer" ]; then
  answer="$FAKE_GH_DIR/answer.$(cat "$FAKE_GH_DIR/answers")"
fi
if [ "$(cat "$answer")" = "!hang" ]; then
  exec sleep 300
fi
if [ "$(cat "$answer")" = "!error" ]; then
  echo "HTTP 502: Bad Gateway" >&2
  exit 1
fi
cat "$answer"
STUB
chmod +x "$sandbox/bin/gh"

# A call that answers is never cut off, even under heavy load (a slow start of the fake gh is not a hang);
# only the hang cases wait for the cut-off, so they use a shorter one that still leaves the fake time to
# record its call.
readonly ANSWER_TIMEOUT_SECONDS=20
readonly HANG_TIMEOUT_SECONDS=4

failures=0
run() {
  local id="$1" event="$2" branch="$3" head_sha="$4" status="$5" conclusion="$6"
  local head_repo="${7:-$repo}" path="${8:-$ci_path}"
  printf '%s\t%s\t%s\t%s\t%s\t%s\t%s\t%s\n' "$id" "$event" "$branch" "$head_sha" "$status" "$conclusion" \
    "$head_repo" "$path"
}

answers() {
  rm -rf "$sandbox/gh"
  mkdir -p "$sandbox/gh"
  local n=0 answer
  for answer in "$@"; do
    n=$((n + 1))
    printf '%s' "$answer" >"$sandbox/gh/answer.$n"
  done
  echo "$n" >"$sandbox/gh/answers"
}

ci_passed() {
  got_exit=0
  FAKE_GH_DIR="$sandbox/gh" PATH="$sandbox/bin:$PATH" GITHUB_REPOSITORY="$repo" \
    AKON_CI_API_RETRY_SECONDS=0 AKON_CI_API_TIMEOUT_SECONDS="${api_timeout:-$ANSWER_TIMEOUT_SECONDS}" \
    bash "$repo_root/scripts/ci-passed.sh" "$@" >"$sandbox/stdout" 2>"$sandbox/stderr" || got_exit=$?
  got_calls=0
  if [ -f "$sandbox/gh/count" ]; then
    got_calls=$(($(wc -c <"$sandbox/gh/count") + 0))
  fi
}

expect() {
  local name="$1" want_exit="$2" want_calls="$3" want_stdout="$4"
  ci_passed "$sha"
  if [ "$got_exit" = "$want_exit" ] && [ "$got_calls" = "$want_calls" ] \
    && [ "$(cat "$sandbox/stdout")" = "$want_stdout" ]; then
    echo "ok: $name"
  else
    echo "FAIL: $name: exit $got_exit (want $want_exit), gh calls $got_calls (want $want_calls)," \
      "stdout '$(cat "$sandbox/stdout")' (want '$want_stdout')"
    sed 's/^/    /' "$sandbox/stderr"
    failures=$((failures + 1))
  fi
}

answers "$(run 501 push main "$sha" completed success)"
expect "a successful push run on main for the commit passes and prints its id" 0 1 501
query="api -X GET repos/$repo/actions/workflows/ci.yml/runs -f event=push -f branch=main -f head_sha=$sha"
if grep -qsF -- "$query " "$sandbox/gh/calls" && grep -qsF -- ' --jq ' "$sandbox/gh/calls"; then
  echo "ok: the query asks for ci.yml push runs on main for the exact commit"
else
  echo "FAIL: the query lacks '$query': $(cat "$sandbox/gh/calls" 2>/dev/null)"
  failures=$((failures + 1))
fi

answers "$(run 502 push main "$sha" in_progress "")" "$(run 502 push main "$sha" completed success)"
expect "a run in progress is not waited for: the release runs the checks" 3 1 ""

answers "$(run 503 push main "$sha" queued "")" "$(run 503 push main "$sha" completed success)"
expect "a queued run is not waited for: the release runs the checks" 3 1 ""

answers "$(run 504 push main "$sha" in_progress success)"
expect "a run still in progress with a stale success (a re-run) runs the checks" 3 1 ""

answers "$(run 503 push main "$sha" completed failure)"
expect "a failed run fails and prints its id" 1 1 503
if grep -qF "503" "$sandbox/stderr" && grep -qF "failure" "$sandbox/stderr"; then
  echo "ok: a failed run is named with its conclusion"
else
  echo "FAIL: stderr does not name run 503 and its conclusion: $(cat "$sandbox/stderr")"
  failures=$((failures + 1))
fi

answers "$(run 506 push main "$sha" completed timed_out)"
expect "a timed-out run fails and prints its id" 1 1 506

for conclusion in cancelled skipped stale startup_failure neutral action_required ""; do
  answers "$(run 507 push main "$sha" completed "$conclusion")"
  expect "a run that ended '$conclusion' proves nothing: the release runs the checks" 3 1 ""
done

answers ""
expect "no run for the commit means none found" 3 1 ""

answers "$(run 509 pull_request main "$sha" completed success)"
expect "a pull_request run is never trusted" 3 1 ""

answers "$(run 510 pull_request main "$sha" completed success fork/akon-money)"
expect "a fork's pull_request run from its main is never trusted" 3 1 ""

answers "$(run 511 push feature "$sha" completed success)"
expect "a push run on another branch is never trusted" 3 1 ""

answers "$(run 512 push main "$other_sha" completed success)"
expect "a run for another commit is never trusted" 3 1 ""

answers "$(run 526 push main "${sha:0:39}8" completed success)"
expect "a run whose commit differs only in the last digit is never trusted" 3 1 ""

answers "$(run 527 push main "${sha:0:7}" completed success)"
expect "a run whose commit is only the 7-digit prefix is never trusted" 3 1 ""

answers "$(run 513 push main "$sha" completed success fork/akon-money)"
expect "a run from another repository is never trusted" 3 1 ""

answers "$(run 514 push main "$sha" completed success "$repo" .github/workflows/release.yml)"
expect "a run of another workflow file is never trusted" 3 1 ""

answers "$(run 515 pull_request main "$sha" completed success)
$(run 516 push feature "$sha" completed success)
$(run 517 push main "$sha" completed failure)"
expect "only the push run on main counts among others" 1 1 517

answers "$(run 520 push main "$sha" completed failure)
$(run 518 push main "$sha" completed success)"
expect "the newest push run on main decides" 1 1 520

answers "$(run 518 push main "$sha" completed failure)
$(run 521 push main "$sha" completed success)"
expect "the newest push run on main decides in any order" 0 1 521

answers "!error"
expect "an API that keeps failing is asked 3 times, then the release runs the checks" 3 3 ""

answers "!error" "$(run 528 push main "$sha" completed success)"
expect "one API error is retried, and the run that passed then counts" 0 2 528

answers "!error" "!error" "$(run 529 push main "$sha" completed failure)"
expect "two API errors are retried, and the run that failed then counts" 1 3 529

answers "!hang" "$(run 530 push main "$sha" completed success)"
api_timeout="$HANG_TIMEOUT_SECONDS" expect "an API call that hangs is cut off and retried" 0 2 530

answers "!error"
FAKE_GH_DELAY=2 expect "under load (every gh call starts 2 s late) an API that keeps failing is still asked 3 times" 3 3 ""

answers "!hang"
api_timeout="$HANG_TIMEOUT_SECONDS" expect "an API that keeps hanging is asked 3 times, then the release runs the checks" 3 3 ""

answers "$(run 524 push main "$sha" completed success)"
for bad in "" "HEAD" "${sha:0:39}" "${sha^^}" "$sha "; do
  ci_passed "$bad"
  if [ "$got_exit" = 2 ] && [ "$got_calls" = 0 ]; then
    echo "ok: the argument '$bad' is refused before any API call"
  else
    echo "FAIL: the argument '$bad': exit $got_exit (want 2), gh calls $got_calls (want 0)"
    failures=$((failures + 1))
  fi
done

answers "$(run 525 push main "$sha" completed success)"
got_exit=0
FAKE_GH_DIR="$sandbox/gh" PATH="$sandbox/bin:$PATH" GITHUB_REPOSITORY="" \
  bash "$repo_root/scripts/ci-passed.sh" "$sha" >/dev/null 2>&1 || got_exit=$?
if [ "$got_exit" = 2 ] && [ ! -f "$sandbox/gh/count" ]; then
  echo "ok: no GITHUB_REPOSITORY is refused before any API call"
else
  echo "FAIL: no GITHUB_REPOSITORY: exit $got_exit (want 2)"
  failures=$((failures + 1))
fi

[ "$failures" = 0 ]
