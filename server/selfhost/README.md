# akon-sync: the self-hosted sync server (runbook)

`akon-sync serve` answers the Akon Money sync protocol (`docs/sync-protocol.md` §15) with the
same host-neutral rules as the Cloudflare Worker (`crates/sync-server`), on 127.0.0.1 behind a
tunnel or reverse proxy, with every role in one SQLite file. The other subcommands are the owner's
admin tools. Decision record: [ADR 0031](../../docs/adr/0031-self-host-first.md).

The server never sees content: it stores ciphertext, wraps, OPAQUE records and token hashes
(threat model §5.3, §5.6). It never needs its public hostname. In this runbook
`sync.example.com` stands for your hostname (RFC 2606 reserves `example.com` for documentation);
never commit the real one (`scripts/tests/no-owner-hostname.sh` fails if it appears).

## Commands

| Command | What it does |
|---|---|
| `akon-sync serve` | Answers HTTP. Refuses to start without the setup file, with a setup file others may read, with an unknown option value, or while another `serve` or a `restore` holds the data directory. |
| `akon-sync setup` | Writes the OPAQUE server setup to `<data-dir>/server-setup` (0600) once and prints the public key the app pins. Never replaces an existing one. |
| `akon-sync public-key` | Prints the key of the existing setup again. |
| `akon-sync invite [--days N]` | Mints a one-time invite code (printed on stdout; its expiry on stderr). `--list` shows every invite and the first-account slot without their codes; `--revoke CODE` deletes one. |
| `akon-sync backup DIR [--keep N]` | Writes a consistent copy of the live database into `DIR` (online backup, integrity-checked, flushed, renamed into place, 0600) and keeps the newest `N`. Safe while `serve` runs. |
| `akon-sync restore FILE` | Replaces the database with a checked backup. Refused while `serve` runs; the replaced database is kept as `sync.db.before-restore`. |
| `akon-sync check [--file FILE]` | SQLite's integrity check on the database (or a backup) and the number of accounts; exit 1 on a problem. |

Every command takes `--data-dir` (default `/var/lib/akon-sync`). `akon-sync <command> --help`
lists the options.

## Settings

Every setting is an option with a safe default; the NixOS module offers the same ones
(`services.akon-sync.*`, `module.nix`).

| `serve` option | Module option | Default |
|---|---|---|
| `--data-dir` | `dataDir` | `/var/lib/akon-sync` |
| `--listen` | `listenAddress` | `127.0.0.1` (keep it on the loopback) |
| `--port` | `port` | `8790` |
| `--registration` | `registration` | `invite` (`invite`, `first-account` or `closed`; there is no open mode) |
| `--account-quota-bytes`, `--max-ops-per-day`, `--max-devices`, `--max-snapshot-bytes` | `limits.*` | the protocol constants (§17) |
| `--max-concurrent-requests` | `maxConcurrentRequests` | 32 (more get `503` and `retry-after`) |
| `--request-timeout-s` | `requestTimeoutSeconds` | 30 |
| `invite --days` | `inviteDays` (for `akon-sync-invite`) | 7 (1 to 30) |
| `backup --keep` | `backupKeep` | 14 |
| | `backupDir`, `backupCalendar` | off, `daily` |
| | `allowedAddresses`, `memoryMax`, `tasksMax`, `disabledHardening` | `[ "localhost" ]`, `512M`, 64, none |

**Registration** (protocol §15 "Registration"): `invite` needs a code from `akon-sync invite` for
each sign-up; `first-account` takes the first sign-up only (a deleted account frees the slot; it
counts only sign-ups made in that mode); `closed` takes none. Existing accounts never depend on
the mode. The app shows an optional invite field; an empty field sends no code.

**Client addresses:** the rate limits count `cf-connecting-ip` only when the request comes from a
loopback peer (the tunnel on the same host); anything else counts the peer itself, so a client
that reaches the port directly cannot pick its bucket.

**Logs:** one line per request on stderr (the journal): `method=… route=… status=… ms=…`. No body,
header value, token, account id or invite is ever logged.

## Deploy on NixOS (the owner's steps; agents never deploy)

1. In the host's flake, add this repository as an input pinned to a reviewed commit, import
   `akon-money.nixosModules.akon-sync`, and enable it:

   ```nix
   services.akon-sync = {
     enable = true;
     # registration = "invite";            # the default
     backupDir = "/srv/backups/akon-sync";  # example path; another disk than dataDir if you have one
   };
   ```

   The module creates the `akon-sync` system user, `/var/lib/akon-sync` (0700), the hardened
   `akon-sync.service` (it waits for the setup file), and with `backupDir` a daily
   `akon-sync-backup.timer`. Rebuild the host.
2. Generate the server setup once, as the service user:

   ```sh
   sudo -u akon-sync akon-sync setup
   sudo systemctl start akon-sync
   ```

   It prints the public key (64 hex digits). **Copy `/var/lib/akon-sync/server-setup` to two
   offline places** (a password manager and a USB stick). Losing it locks every account out
   (below).
3. Tunnel: in the Cloudflare dashboard, Zero Trust → Networks → Tunnels → your tunnel → Public
   hostname: `sync.example.com` (your hostname) → `http://127.0.0.1:8790`. No Access policy (the
   app cannot do an interactive login). Optional: a WAF rate-limiting rule on that hostname.
4. App build: set the GitHub repository variables `AKON_SYNC_SERVER_URL`
   (`https://sync.example.com`, your hostname) and `AKON_SYNC_SERVER_KEY` (the printed key). They
   are public values (variables, not secrets); the release workflow passes them to Gradle as
   `akon.syncServerUrl` and `akon.syncServerKey`. Tag a release (`AGENTS.md`, Releases).
5. Invite yourself: `sudo -u akon-sync akon-sync-invite` (or `akon-sync invite`) prints a code for
   the app's sign-up screen.
6. Phone: export a `.db` backup, install the release, sign up with the code, and run the sync rows
   of `docs/verification.md` ("Sync and account" and "Self-hosted server").

### Deploy checks

- `systemctl status akon-sync` is active; the journal shows `akon-sync: listening on
  127.0.0.1:8790 (registration: invite)`.
- `curl -s http://127.0.0.1:8790/v1/head` answers `{"code":"Unauthenticated"}` with `401`.
- `systemctl show akon-sync -p IPIngressBytes` shows a number after a request: the BPF firewall
  (`IPAddressAllow`/`IPAddressDeny`) is in force. `[no data]` means the host cannot apply it:
  record that, and rely on the loopback bind.
- `systemd-analyze security akon-sync` for the overall exposure score.
- `sudo -u akon-sync akon-sync check` prints `ok`.

## Hardening on the target host

Checked read-only on the target container (systemd 262, Android GKI kernel 5.15,
`systemd-detect-virt`: `systemd-nspawn`) against units that already run there with the same
directives. Details and evidence: the self-host lane report.

| Directive | On the target |
|---|---|
| `ProtectSystem=strict`, `ProtectHome`, `PrivateTmp`, `PrivateDevices`, `ProtectKernelTunables`, `ProtectKernelModules`, `ProtectKernelLogs`, `ProtectControlGroups`, `ProtectClock`, `ProtectHostname`, `ProtectProc=invisible`, `ProcSubset=pid` | supported: mount namespaces work (`systemd-logind` and `nscd` run in their own); `logrotate.service` runs hourly with all of them, `Result=success` |
| `NoNewPrivileges`, `CapabilityBoundingSet=`, `RemoveIPC`, `UMask`, `StateDirectory` | supported (no kernel feature needed; used by `nscd`, `logrotate`, `systemd-logind`) |
| `SystemCallFilter=@system-service`, `SystemCallArchitectures`, `RestrictNamespaces`, `RestrictRealtime`, `RestrictSUIDSGID`, `LockPersonality`, `MemoryDenyWriteExecute`, `RestrictAddressFamilies` | supported: seccomp filters stack (`systemd-logind` has 25 filters, a login shell 4) |
| `IPAddressAllow=localhost`, `IPAddressDeny=any` | accepted, **not enforced**: the BPF IP filter is not attached there. Every unit has `IPAccounting=yes`, yet `IPIngressBytes` reads `[no data]` even for `cloudflared-tunnel`, which carries traffic all day. The loopback bind is the network fence there; the directives stay for hosts that apply them |
| `MemoryMax`, `TasksMax` | accepted, **not enforced**: the container delegates no cgroup controller (empty `cgroup.controllers`; the journal says `Failed to read pids.max … No data available`) |
| `PrivateUsers`, `DynamicUser`, `PrivateNetwork` | left out: no unit there uses user namespaces; `PrivateNetwork` is refused there ("proceeding without"); the server needs the network and a static user |
| `LoadCredential` | not used: the setup is a 0600 file in the state directory |

A directive that fails on another host goes into `disabledHardening`, with the reason.

## Backups and restore

- The timer runs `akon-sync backup <backupDir> --keep <backupKeep>` daily. A copy is consistent
  (SQLite's online backup includes the write-ahead log), checked with `integrity_check`, 0600.
- Backups hold what the server holds (ciphertext, wraps, OPAQUE records, token hashes), not the
  setup file: keep the setup's offline copies separately. A deleted account stays in older backups
  until they rotate out (`backupKeep` days).
- Restore (a server rollback):

  ```sh
  sudo systemctl stop akon-sync
  sudo -u akon-sync akon-sync check --file /srv/backups/akon-sync/sync-<time>.db
  sudo -u akon-sync akon-sync restore /srv/backups/akon-sync/sync-<time>.db
  sudo systemctl start akon-sync
  ```

  Devices that synced after the backup notice the rollback; on the device with the newest data,
  run **Reset the server copy** (protocol §14.5); the others re-join and re-push.

## Updates

Bump the pinned commit in the host's flake and rebuild. The server's tables are created with
`IF NOT EXISTS` and only ever added to; take a backup first (`systemctl start akon-sync-backup`).
A downgrade is a restore of the backup taken before the update.

## Lost or leaked setup

- **Lost** `server-setup` with no offline copy: every device token and login fails. Generate a new
  setup (`setup` refuses while the old file exists: move it away by hand), build the app with the
  new key, and every account goes through recovery with its recovery key; devices re-join.
- **Leaked** (a stolen server phone, a copied backup with the setup): the holder can guess
  passphrases offline (the passphrase policy is the defense) but cannot read content. Rotate:
  a new setup and app build as above, then every account recovers and rotates keys.

## Tests

`cargo test --manifest-path server/selfhost/Cargo.toml` (in `scripts/check.sh`): the options, the
client-address trust, the admin tools, backup and restore, a kill during appends, the
registration modes through the binary, the log, and the module's options against the binary.
`scripts/tests/selfhost-contract.sh` (also in `scripts/check.sh`) runs every clock-free §19.3
case of `crates/sync-server` against a real `akon-sync serve` over HTTP.
