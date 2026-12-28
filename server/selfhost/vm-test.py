# The runbook's first deploy (server/selfhost/README.md), step by step, on a fresh NixOS with
# nixosModules.akon-sync enabled and nothing else done.
machine.wait_for_unit("multi-user.target")

with subtest("the data directory exists before the first setup, the service waits for it"):
    machine.succeed("[ \"$(stat -c %U:%a /var/lib/akon-sync)\" = akon-sync:700 ]")
    machine.succeed("[ \"$(systemctl show akon-sync -p ConditionResult --value)\" = no ]")

with subtest("setup as the service user, then start"):
    key = machine.succeed("sudo -u akon-sync akon-sync setup").strip()
    assert len(key) == 64, key
    machine.succeed("[ \"$(stat -c %U:%a /var/lib/akon-sync/server-setup)\" = akon-sync:600 ]")
    machine.succeed("systemctl start akon-sync")
    machine.wait_for_unit("akon-sync.service")
    machine.wait_for_open_port(8790)
    machine.succeed("[ \"$(curl -s -o /dev/null -w '%{http_code}' http://127.0.0.1:8790/v1/head)\" = 401 ]")
    machine.fail("curl -s --max-time 2 http://$(hostname -I | cut -d' ' -f1):8790/v1/head")

with subtest("an admin command run as root never breaks the service (gate B round 2, R2-M-1)"):
    machine.succeed("akon-sync account")
    machine.succeed("akon-sync check")
    for name in ["akon-sync-tools.lock", "akon-sync.lock"]:
        machine.succeed(f"[ \"$(stat -c %U /var/lib/akon-sync/{name})\" = akon-sync ]")
    raw = machine.succeed("grep -o '/nix/store/[^ ]*/bin/akon-sync' /etc/systemd/system/akon-sync.service | head -n 1").strip()
    refused = machine.fail(f"{raw} account 2>&1")
    assert "run it as" in refused, refused
    machine.fail("sudo -u nobody akon-sync account")
    machine.succeed("sudo -u akon-sync akon-sync check")

with subtest("the invite command runs as the service user, from root or from itself only"):
    code = machine.succeed("akon-sync-invite").strip()
    assert len(code) == 23, code
    machine.succeed("[ \"$(stat -c %U:%a /var/lib/akon-sync/sync.db)\" = akon-sync:600 ]")
    machine.succeed("sudo -u akon-sync akon-sync-invite")
    machine.fail("sudo -u nobody akon-sync-invite")

with subtest("the daily backup writes into /var/backup/akon-sync"):
    machine.succeed("systemctl start akon-sync-backup.service")
    machine.succeed("[ \"$(stat -c %U:%a /var/backup/akon-sync)\" = akon-sync:700 ]")
    machine.succeed("[ \"$(stat -c %a /var/backup/akon-sync/sync-*.db)\" = 600 ]")
    machine.succeed("systemctl list-timers akon-sync-backup.timer | grep -q akon-sync-backup")
    machine.succeed("sudo -u akon-sync akon-sync check")

with subtest("the hardening and the file limit are in force"):
    machine.succeed("[ \"$(systemctl show akon-sync -p LimitNOFILE --value)\" = 320 ]")
    machine.succeed("[ \"$(systemctl show akon-sync -p NoNewPrivileges --value)\" = yes ]")
