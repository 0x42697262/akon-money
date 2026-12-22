#!/usr/bin/env bash
# Proves scripts/check.sh fails when clippy reports a warning, so the gate matches the warning-free
# rule in AGENTS.md. Runs a copy of check.sh against stub cargo and gradlew.
# Usage: scripts/tests/check-fails-on-clippy-warnings.sh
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
if [ "$1" != clippy ] || [ "$STUB_CLIPPY" = clean ]; then
  exit 0
fi
echo "warning: this ident consists of a single char" >&2
for arg in "$@"; do
  if [ "$arg" = warnings ] && [ "$previous" = -D ]; then
    exit 101
  fi
  previous="$arg"
done
exit 0
STUB
chmod +x "$sandbox/scripts/tests/noop.sh" "$sandbox/apps/android/gradlew" "$sandbox/bin/cargo"

run_check() {
  STUB_CLIPPY="$1" IN_NIX_SHELL=1 AKON_GRADLE_LOCK="$sandbox/gradle.lock" PATH="$sandbox/bin:$PATH" \
    bash "$sandbox/scripts/check.sh" >"$sandbox/out" 2>&1
}

failures=0
if run_check clean; then
  echo "ok: a warning-free clippy passes"
else
  echo "FAIL: a warning-free clippy failed the gate"
  sed 's/^/    /' "$sandbox/out"
  failures=$((failures + 1))
fi
if run_check warn; then
  echo "FAIL: a clippy warning passed the gate"
  sed 's/^/    /' "$sandbox/out"
  failures=$((failures + 1))
else
  echo "ok: a clippy warning fails the gate"
fi

[ "$failures" = 0 ]
