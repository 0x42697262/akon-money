#!/usr/bin/env bash
# Proves scripts/check.sh also gates the Cloudflare Worker's own workspace (server/cloudflare, outside
# the root workspace): cargo fmt, clippy for wasm32-unknown-unknown with -D warnings, and cargo deny
# with its deny.toml run on it, and a clippy warning there fails the gate. Runs a copy of check.sh
# against stub cargo and gradlew.
# Usage: scripts/tests/check-covers-worker.sh
set -euo pipefail

repo_root="$(cd "$(dirname "$0")/../.." && pwd)"
sandbox="$(mktemp -d)"
trap 'rm -rf "$sandbox"' EXIT

mkdir -p "$sandbox/scripts/tests" "$sandbox/apps/android" "$sandbox/bin"
cp "$repo_root/scripts/check.sh" "$sandbox/scripts/"
printf '#!/usr/bin/env bash\nexit 0\n' > "$sandbox/scripts/tests/noop.sh"
printf '#!/usr/bin/env bash\nexit 0\n' > "$sandbox/apps/android/gradlew"
cat > "$sandbox/bin/cargo" <<'STUB'
#!/usr/bin/env bash
echo "$*" >> "$STUB_LOG"
worker=no
for arg in "$@"; do
  if [ "$arg" = server/cloudflare/Cargo.toml ]; then
    worker=yes
  fi
done
if [ "$1" = clippy ] && [ "$worker" = yes ] && [ "$STUB_WORKER" = warn ]; then
  echo "warning: used unwrap() on a Result value" >&2
  exit 101
fi
exit 0
STUB
chmod +x "$sandbox/scripts/tests/noop.sh" "$sandbox/apps/android/gradlew" "$sandbox/bin/cargo"

run_check() {
  rm -f "$sandbox/log"
  STUB_WORKER="$1" STUB_LOG="$sandbox/log" IN_NIX_SHELL=1 AKON_GRADLE_LOCK="$sandbox/gradle.lock" \
    PATH="$sandbox/bin:$PATH" bash "$sandbox/scripts/check.sh" >"$sandbox/out" 2>&1
}

failures=0
expect_call() {
  local want="$1"
  if grep -qF -- "$want" "$sandbox/log"; then
    echo "ok: check.sh runs cargo $want"
  else
    echo "FAIL: check.sh never runs cargo $want; it ran:"
    sed 's/^/    /' "$sandbox/log"
    failures=$((failures + 1))
  fi
}

if run_check clean; then
  echo "ok: a clean Worker workspace passes"
else
  echo "FAIL: a clean Worker workspace failed the gate"
  sed 's/^/    /' "$sandbox/out"
  failures=$((failures + 1))
fi
expect_call "fmt --manifest-path server/cloudflare/Cargo.toml --check"
expect_call "clippy --manifest-path server/cloudflare/Cargo.toml --target wasm32-unknown-unknown --all-targets -- -D warnings"
expect_call "deny --manifest-path server/cloudflare/Cargo.toml check --config server/cloudflare/deny.toml advisories licenses"

if run_check warn; then
  echo "FAIL: a clippy warning in the Worker workspace passed the gate"
  sed 's/^/    /' "$sandbox/out"
  failures=$((failures + 1))
else
  echo "ok: a clippy warning in the Worker workspace fails the gate"
fi

[ "$failures" = 0 ]
