# 0031. Self-host first, on a home server behind Cloudflare Tunnel

- Status: accepted (built in the self-host lane, not deployed)
- Amends: [0029](0029-server-model-e2ee-op-log-sync.md) §5 ("one host at a time, Cloudflare
  first") and [0030](0030-sync-server-on-cloudflare.md) (the Worker gains the registration role)
- Recorded from: the owner's self-host plan (`docs/planning/sync/selfhost-plan.md`, gitignored)
  and its two decisions: registration by one-time invite codes, in the host-neutral rules so the
  Worker gets them too; and a public hostname of the owner's choosing (never written in this
  repository; the docs use `sync.example.com`)
- Detailed in: [`server/selfhost/README.md`](../../server/selfhost/README.md) (the runbook),
  [`docs/sync-protocol.md`](../sync-protocol.md) §15 "Registration", §16, §17, §19.3, §21 L15, and
  [`docs/threat-model.md`](../threat-model.md) §5.6

## Context

ADR 0029 chose Cloudflare Workers first and kept every server rule host-neutral so that a move is
an adapter swap. The owner already runs a home server: a NixOS container (aarch64) on a phone,
reachable only through a token-based Cloudflare Tunnel, with its services on 127.0.0.1. Running
the sync server there costs nothing, needs no Cloudflare Workers account or deploy token, and keeps
every byte on hardware the owner holds. The Worker stays in the repository as the documented
alternative ("next time").

A self-hosted server is reachable by anyone who learns its URL, so it must not accept sign-ups
from strangers. The protocol had no registration control: on the Worker anyone could sign up,
which ADR 0029 accepted as the product.

## Decision

- **Self-host first.** `server/selfhost` is a new binary, `akon-sync`, in its own Cargo workspace
  (like the Worker's, so axum, tokio and clap stay out of the app's lock file). `akon-sync serve`
  is a thin adapter over `crates/sync-server`, the rules the Worker runs: axum and tokio on
  127.0.0.1 (port 8790 by default), one SQLite file (`/var/lib/akon-sync/sync.db`, WAL,
  `synchronous = FULL`) holding every role under its own table prefix (`SqlStore::open_scoped`),
  one connection behind one lock, each role call one `BEGIN IMMEDIATE` transaction. An account has
  tables only from a successful `register/finish` until its row is gone, as on Cloudflare. The
  server never needs its public hostname.
- **The host adds only what a host must:** the client address (`cf-connecting-ip` only from a
  loopback peer, the tunnel's; otherwise the peer itself; IPv6 by /64 in the shared rules), the
  connection bounds axum does not set (through hyper's own HTTP/1 server: a head timeout that
  also closes idle kept-alive connections, a 64 KiB head buffer, a write timeout for a client that
  reads no answers, a connection lifetime, a cap on open connections), a body cap (a body over
  the limit is read and dropped up to 8 MiB, never kept or parsed, so the client reads its `413`),
  a request timeout, a concurrency cap that holds a request's place until its database work ends,
  and one log line per request with the method, the route, the status and the duration.
- **Admin tools in the same binary:** `setup` (the OPAQUE setup, 0600, written once and never
  replaced; prints the key the app pins), `public-key`, `invite` (mint, `--list`, `--revoke`),
  `backup <dir>` (SQLite's online backup, checked, flushed, renamed, rotated to `--keep`),
  `restore` (refused while `serve` or another tool runs, or while another process has the
  database open; takes only an akon-sync database; keeps checked undo copies of the replaced one),
  `check` (`PRAGMA integrity_check`) and `account` (lists the accounts; `--delete` removes one,
  and revokes the invites it redeemed, for an account made with a leaked invite). Every command
  that works in the data directory runs only as its owner, the service user, so no file there
  ever becomes root's; the module's wrappers switch to that user. The Worker's daily copy to R2
  becomes the local backup timer; housekeeping runs hourly in `serve`.
- **Registration is server configuration,** a typed `RegistrationMode` parsed once at each host's
  configuration boundary: `invite` (the default), `first-account` or `closed`. There is no open
  mode; only the in-process test host may skip the check, through a cargo feature no host
  enables. Invites and the first-account slot live in a new single-writer role in
  `crates/sync-server` (one object, `invites`), which checks and redeems a slot in one transaction,
  hands it back when the account is not created, and frees one whose account never appeared after
  `REAUTH_TTL`. Codes are 20 Crockford base32 characters (100 bits), stored only as a labelled
  SHA-256, sent in `x-akon-invite`, minted only by the admin tool. New wire codes `InviteInvalid`
  and `RegistrationClosed` (403) reach the app as `SyncInviteInvalid` and
  `SyncRegistrationClosed`; the app's invite field is always shown and optional.
- **Every setting is an option with a safe default:** the listen address, port, data and backup
  directories, backup retention and calendar, invite expiry, the four protocol limits, the
  concurrency cap and the timeout, as command-line options and as options of
  `nixosModules.akon-sync`, whose `registration` is a `types.enum` of the same three values; a test
  keeps the module and the binary in step. The app gets its server URL and pinned key only from
  the Gradle properties `akon.syncServerUrl` and `akon.syncServerKey`, which the release workflow
  fills from the repository variables `AKON_SYNC_SERVER_URL` and `AKON_SYNC_SERVER_KEY` (public
  values, never secrets). A script test fails if the owner's real hostname appears anywhere in the
  repository.
- **Nix:** `packages.<system>.akon-sync` (a minimal toolchain from the devshell's rust-overlay pin;
  tests run in `scripts/check.sh`, not in the package build) and `nixosModules.akon-sync`: a
  dedicated system user, `StateDirectory` 0700, `ConditionPathExists` on the setup file, a backup
  service and timer, and the systemd hardening below.
- **Hardening, checked against the target container (read-only):** `NoNewPrivileges`, an empty
  `CapabilityBoundingSet`, `ProtectSystem=strict`, `ProtectHome`, `PrivateTmp`, `PrivateDevices`,
  `ProtectKernel*`, `ProtectControlGroups`, `ProtectClock`, `ProtectHostname`,
  `ProtectProc=invisible`, `ProcSubset=pid`, `RestrictNamespaces`, `RestrictRealtime`,
  `RestrictSUIDSGID`, `RemoveIPC`, `LockPersonality`, `MemoryDenyWriteExecute`,
  `SystemCallFilter=@system-service`, `RestrictAddressFamilies`, `IPAddressAllow=localhost`,
  `IPAddressDeny=any`, `MemoryMax`, `TasksMax`, `UMask=0077`. `PrivateUsers` and `DynamicUser`
  are left out (no unit on the target uses user namespaces, and a static user keeps the admin
  tools simple). The container delegates no cgroup controller, so `MemoryMax` and `TasksMax` are
  accepted but not enforced there; neither is the BPF IP filter (`IPIngressBytes` reads
  `[no data]` for every unit there, `cloudflared-tunnel` included, though all have
  `IPAccounting=yes`), so the loopback bind is the network fence on that host. `disabledHardening` drops a directive a host proves it cannot apply.
- **The contract suite runs against the real binary:** `scripts/tests/selfhost-contract.sh` starts
  `akon-sync serve` and runs the suite's `everywhere` cases (those that need neither a clock nor a
  particular registration mode) over HTTP with the app's real client code, invites minted by
  `akon-sync invite`; the registration cases and the cases that move the clock run in process.
  `server/selfhost/tests` add, over HTTP: the registration modes, the client-address trust, the
  connection and request bounds, a backup and restore round trip, a kill during appends, account
  deletion and the log. The module is evaluated as the target container uses it
  (`scripts/tests/selfhost-module.sh`), and `checks.x86_64-linux.akon-sync-vm` runs the runbook's
  first deploy in a VM.

## Consequences

- One host at a time still holds for deployments: the owner deploys the self-hosted server; the
  Worker is built and tested but not deployed. Moving to it later is the adapter swap ADR 0029
  planned (with a server reset, since the databases differ).
- The Worker cannot mint invites yet: until an owner-only path exists there, it supports only
  `first-account` and `closed`, and its manual `wrangler dev` suite needs that path (or a
  `first-account` Worker per run) before it runs again.
- The home server's availability is the owner's: a power or Wi-Fi outage pauses sync, devices
  queue their changes, nothing is lost. A stolen server phone leaks only ciphertext, token hashes,
  OPAQUE records and the OPAQUE setup, the same as a Cloudflare breach (threat model §5.6).
- Backups on the same phone protect against a broken database, not against losing the phone;
  every device still holds the full data, and the runbook keeps the setup secret offline.
- A restored backup is a server rollback: devices detect it and the owner runs a server reset from
  the device with the newest data (protocol §14.5).
