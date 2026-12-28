#!/usr/bin/env bash
# The §19.3 contract suite against the real self-hosted server over HTTP (ADR 0031): starts
# `akon-sync serve` (registration: invite) on a free loopback port with a fresh data directory, then
# runs crates/sync-server's tests with the remote-host variables, so the `everywhere` cases (those
# that need neither a clock nor a particular registration mode) and the wrangler-dev cases of
# tests/worker.rs also run against it, with the app's real client code and invites minted by the
# real `akon-sync invite`. The registration cases (one host per mode) and the cases that move the
# clock run in process only. Needs cargo (scripts/check.sh runs it in the devshell).
# Usage: scripts/tests/selfhost-contract.sh
set -euo pipefail

repo_root="$(cd "$(dirname "$0")/../.." && pwd)"
manifest="$repo_root/server/selfhost/Cargo.toml"
readonly START_WAIT_S=60

cargo build --quiet --manifest-path "$manifest"
bin="$repo_root/server/selfhost/target/debug/akon-sync"
data="$(mktemp -d)"
server_log="$data/serve.log"
server_pid=""
cleanup() {
  if [ -n "$server_pid" ]; then
    kill "$server_pid" 2>/dev/null || true
    wait "$server_pid" 2>/dev/null || true
  fi
  rm -rf "$data"
}
trap cleanup EXIT

key="$("$bin" setup --data-dir "$data/state" 2>/dev/null)"
"$bin" serve --data-dir "$data/state" --port 0 --registration invite 2>"$server_log" &
server_pid=$!

address=""
for _ in $(seq "$START_WAIT_S"); do
  address="$(sed -n 's/^akon-sync: listening on \([^ ]*\).*/\1/p' "$server_log" | head -n 1)"
  [ -n "$address" ] && break
  sleep 1
done
if [ -z "$address" ]; then
  echo "FAIL: akon-sync serve did not start:"
  sed 's/^/    /' "$server_log"
  exit 1
fi

if AKON_SYNC_WORKER="$address" AKON_SYNC_WORKER_KEY="$key" \
  AKON_SYNC_INVITE_COMMAND="$bin invite --data-dir $data/state" \
  cargo test --quiet --manifest-path "$repo_root/Cargo.toml" -p sync-server -- --include-ignored; then
  requests="$(grep -c '^method=' "$server_log" || true)"
  echo "ok: the contract suite passed against akon-sync serve over HTTP ($requests requests)"
else
  echo "FAIL: the contract suite failed against akon-sync serve at $address; its last log lines:"
  tail -n 20 "$server_log" | sed 's/^/    /'
  exit 1
fi
