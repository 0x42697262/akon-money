#!/usr/bin/env bash
# Proves scripts/ci-passed.sh trusts only a push-to-main run of ci.yml in this repository for the exact
# commit: success passes (exit 0), a running one is polled, failed, cancelled or timed-out fails
# (exit 1), and pull request, other-branch, other-commit or fork runs count as no run (exit 3).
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
count=$(($(cat "$FAKE_GH_DIR/count" 2>/dev/null || echo 0) + 1))
echo "$count" >"$FAKE_GH_DIR/count"
printf '%s\n' "$*" >>"$FAKE_GH_DIR/calls"
answer="$FAKE_GH_DIR/answer.$count"
if [ ! -f "$answer" ]; then
  answer="$FAKE_GH_DIR/answer.$(cat "$FAKE_GH_DIR/answers")"
fi
if [ "$(cat "$answer")" = "!error" ]; then
  echo "HTTP 502: Bad Gateway" >&2
  exit 1
fi
cat "$answer"
STUB
chmod +x "$sandbox/bin/gh"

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
    AKON_CI_POLL_SECONDS=0 AKON_CI_MAX_POLLS="${max_polls:-5}" \
    bash "$repo_root/scripts/ci-passed.sh" "$@" >"$sandbox/stdout" 2>"$sandbox/stderr" || got_exit=$?
  got_calls="$(cat "$sandbox/gh/count" 2>/dev/null || echo 0)"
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
expect "a run in progress that then succeeds passes" 0 2 502

answers "$(run 503 push main "$sha" queued "")" "$(run 503 push main "$sha" in_progress "")" \
  "$(run 503 push main "$sha" completed failure)"
expect "a queued run that then fails fails" 1 3 ""
if grep -qF "503" "$sandbox/stderr" && grep -qF "failure" "$sandbox/stderr"; then
  echo "ok: a failed run is named with its conclusion"
else
  echo "FAIL: stderr does not name run 503 and its conclusion: $(cat "$sandbox/stderr")"
  failures=$((failures + 1))
fi

answers "$(run 504 push main "$sha" completed failure)"
expect "a failed run fails" 1 1 ""

answers "$(run 505 push main "$sha" completed cancelled)"
expect "a cancelled run fails" 1 1 ""

answers "$(run 506 push main "$sha" completed timed_out)"
expect "a timed-out run fails" 1 1 ""

answers "$(run 507 push main "$sha" completed "")"
expect "a completed run with no conclusion fails" 1 1 ""

max_polls=3
answers "$(run 508 push main "$sha" in_progress "")"
expect "a run still in progress after the last poll fails" 1 4 ""
unset max_polls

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
expect "only the push run on main counts among others" 1 1 ""

answers "$(run 520 push main "$sha" completed failure)
$(run 518 push main "$sha" completed success)"
expect "the newest push run on main decides" 1 1 ""

answers "$(run 518 push main "$sha" completed failure)
$(run 521 push main "$sha" completed success)"
expect "the newest push run on main decides in any order" 0 1 521

answers "!error"
expect "an API error fails" 1 1 ""

answers "$(run 522 push main "$sha" in_progress "")" "!error"
expect "an API error while polling fails" 1 2 ""

answers "$(run 523 push main "$sha" in_progress "")" ""
expect "a run that vanishes while polling fails" 1 2 ""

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
