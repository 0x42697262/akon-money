#!/usr/bin/env bash
# Evaluates nixosModules.akon-sync the way the target host uses it (an aarch64 NixOS container) and
# checks what a first deploy needs: the data directory exists before `akon-sync setup` runs (the
# runbook's first step, before the service has ever started), backups go to /var/backup/akon-sync
# by default, the server may open more files than connections, it listens on the loopback, and a
# listen address the binary would refuse fails at evaluation instead of at start.
# The full first deploy runs in a VM: nix build .#checks.x86_64-linux.akon-sync-vm (README).
# Usage: scripts/tests/selfhost-module.sh [REPO_DIR]
set -euo pipefail

repo="${1:-$(cd "$(dirname "$0")/../.." && pwd)}"

read -r -d '' expr <<'NIX' || true
repo:
let
  lock = builtins.fromJSON (builtins.readFile (repo + "/flake.lock"));
  nixpkgs = builtins.fetchTree lock.nodes.${lock.nodes.root.inputs.nixpkgs}.locked;
  lib = import (nixpkgs + "/lib");
  # The module's own `self` only supplies the default package, which this check never builds.
  self.packages.aarch64-linux.akon-sync = {
    type = "derivation";
    name = "akon-sync";
    outPath = "/nix/store/00000000000000000000000000000000-akon-sync";
    meta.mainProgram = "akon-sync";
  };
  eval = settings: (import (nixpkgs + "/nixos/lib/eval-config.nix") {
    system = "aarch64-linux";
    modules = [
      (import (repo + "/server/selfhost/module.nix") self)
      {
        boot.isContainer = true;
        system.stateVersion = "25.05";
        services.akon-sync = { enable = true; } // settings;
      }
    ];
  }).config;
  config = eval { };
  service = config.systemd.services.akon-sync.serviceConfig;
  refused = settings: !(builtins.tryEval (builtins.deepSeq (eval settings).systemd.services.akon-sync.serviceConfig.ExecStart true)).success;
in {
  tmpfiles = builtins.filter (lib.hasInfix "akon-sync") config.systemd.tmpfiles.rules;
  limitNofile = service.LimitNOFILE or 0;
  execStart = service.ExecStart;
  backupTimer = config.systemd.timers ? akon-sync-backup;
  localhostRefused = refused { listenAddress = "localhost"; };
  ipv6Taken = !(refused { listenAddress = "::1"; });
  customDataDir = builtins.filter (lib.hasInfix "/srv/akon") (eval { dataDir = "/srv/akon"; }).systemd.tmpfiles.rules;
}
NIX

json="$(nix eval --impure --json --expr "($expr) $repo/.")"
failed=0
check() {
  if python3 -c "import json,sys; d=json.loads(sys.argv[1]); sys.exit(0 if ($2) else 1)" "$json"; then
    echo "ok: $1"
  else
    echo "FAIL: $1"
    failed=1
  fi
}
check "the data directory is created at boot, before the first setup" \
  "'d /var/lib/akon-sync 0700 akon-sync akon-sync -' in d['tmpfiles']"
check "backups go to /var/backup/akon-sync by default, with the timer on" \
  "'d /var/backup/akon-sync 0700 akon-sync akon-sync -' in d['tmpfiles'] and d['backupTimer']"
check "a custom data directory is created too, with its lock files the service's" \
  "d['customDataDir'] == ['d /srv/akon 0700 akon-sync akon-sync -', 'f /srv/akon/akon-sync.lock 0600 akon-sync akon-sync -', 'f /srv/akon/akon-sync-tools.lock 0600 akon-sync akon-sync -']"
check "the server may open more files than its connections" \
  "d['limitNofile'] > 256 and '--max-connections 256' in d['execStart']"
check "the server listens on the loopback" "'--listen 127.0.0.1 ' in d['execStart']"
check "a listen address the binary refuses fails at evaluation" "d['localhostRefused'] and d['ipv6Taken']"
if [ "$failed" -ne 0 ]; then
  echo "$json"
  exit 1
fi
