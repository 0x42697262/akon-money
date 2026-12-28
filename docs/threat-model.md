# Threat model: server model with end-to-end encrypted sync

- Status: for [ADR 0029](adr/0029-server-model-e2ee-op-log-sync.md); the protocol it refers to is
  [sync-protocol.md](sync-protocol.md) (draft v1). Nothing here is built yet: today the app is
  local-only and only the "now" controls exist.
- Phases: **P2** local (schema v8, ops, merge), **P3** crypto, **P4** server, **P5** Android
  (onboarding, background sync, devices, rotation), **SH** the self-hosted server (ADR 0031,
  `server/selfhost`). **Now** = already in place.
- Hosts: the same server rules run on Cloudflare (§5.3, §5.4) or on the owner's home server behind
  a Cloudflare Tunnel (§5.6, self-host first since ADR 0031); one is deployed at a time.
- Method: assets, actors, then STRIDE (spoofing, tampering, repudiation, information disclosure,
  denial of service, elevation of privilege) per component. Every mitigation names its phase.

## 1. System and trust boundaries

```
 Phone / tablet (trusted while unlocked and not stolen)          Untrusted
 ┌──────────────────────────────────────────────┐        ┌───────────────────────────────┐
 │ Kotlin UI ── :data ── UniFFI ── Rust core     │  TLS   │ Cloudflare Worker             │
 │                         ├ store (SQLite, plain)│ ─────▶ │  └ Durable Object per account │
 │                         └ sync + crypto        │        │     (log, snapshots, wraps,   │
 │ AndroidKeyStore: seals DK and device token     │        │      devices, quotas)         │
 └──────────────────────────────────────────────┘        └───────────────────────────────┘
        ▲ .db backups (plaintext) leave by hand          Cloudflare account, GitHub repo and CI
```

- The device is the only place content exists in plaintext (plus `.db` backups the owner exports).
- Everything right of the line is trusted for availability only, never for confidentiality or
  integrity of content. That includes the owner's own Cloudflare configuration.

## 2. Assets

| Asset | Where it lives | If disclosed | If changed or lost |
|---|---|---|---|
| **Expense data** (expenses, tags, settings, saved rates) | plaintext in each device's SQLite and in `.db` backups; ciphertext on the server | the owner's whole spending history | wrong totals; lost history |
| **Automatic backups** (join backups `akon-money-before-sign-in-<date>.db`, kept until the user exports or deletes them; re-join backups `akon-money-before-re-join-<date>.db`, the newest 3 within 90 days) | plaintext, in app-private storage; excluded from Android backup and device transfer (`docs/facts.md` F-32, F-33); deleted on uninstall | the owner's whole spending history, like any `.db` backup | lost on uninstall; the account and other devices still hold the data |
| **DK** (data key, one per key epoch) | sealed by AndroidKeyStore on each device; wrapped twice on the server; in memory during sync | every op and snapshot of that epoch decrypts | lost: the server copy is unreadable; devices keep local data |
| **Passphrase** | the owner's memory or password manager; in memory only while typed | with the server's data: DK | forgotten: use the recovery key |
| **Recovery key** | the printed sheet; in memory only while typed | with `W_r` from the server: DK; it also authorizes a passphrase reset | lost together with the passphrase: the server copy is unrecoverable |
| **Device tokens** | sealed on each device; SHA-256 on the server | read and append ciphertext, list devices, sign itself out, compact (no plaintext without DK; revoking others needs the passphrase) | revoked: re-join, keeping unpushed edits |
| **OPAQUE server setup secret** (`oprf_seed` and the server key pair) | a Worker secret; an offline copy with the owner | with the account records: offline passphrase guessing; impersonating the server to the app | lost: every passphrase login fails, and every device token, reauth and recovery token stops being accepted (their tags derive from the setup), so every device gets `401` and its re-join gets `LoginFailed`; each account comes back through recovery with the recovery key after an app update with the new pinned key; local data stays on every device |
| *Supporting:* Cloudflare credentials and API tokens, the release signing key, the pinned server key in the APK | the owner's accounts; the GitHub `release` environment (ADR 0022) | deploy a malicious server; sign a malicious app | outage; no updates |
| *Metadata* | the server and Cloudflare logs | when, how often, from which IP, how many ops and roughly how large | |

## 3. Actors

| Actor | Can | Cannot (by design) |
|---|---|---|
| **The host** (Cloudflare or AWS staff, a legal order, a host breach) | read and copy everything on the server; see IPs and timing | read content or keys; test passphrases without paying Argon2id per guess |
| **A network attacker** | observe and block traffic, try to impersonate the server | read or change anything inside TLS; pass OPAQUE without the pinned server key |
| **A thief of a phone or a backup** | an unlocked phone: everything the app shows, and sync until revoked; a locked phone: little (Android file-based encryption); a `.db` backup: all content, in plaintext | get DK out of a `.db` backup (keys are never in the database) |
| **The owner's own misconfiguration** | expose a public `*.workers.dev` URL, log request bodies, leak an API token, leave spending uncapped, lose the OPAQUE setup secret | expose content: everything that reaches the server is already encrypted |
| **A malicious server** (compromised code or operator acting against clients) | drop, reorder, replay or withhold ops; serve old snapshots; lie about the device list; guess passphrases offline from its own records | forge or alter an op without DK; make devices accept a gap, reorder or replay without a `SyncTamperSuspected` error (except a frozen or forked view, O-7) |
| *A malicious dependency* (supply chain) | run code in the build, the app or the Worker | sign a release (the key exists only in the sign job, ADR 0022) |
| **The owner's deploy path** (the laptop with `wrangler` and a Cloudflare API token) | deploy any Worker code: everything a malicious server can do, plus reading the OPAQUE setup secret | read content or forge ops (no DK on the server) |

## 4. What is protected and what is not

| Protected (confidentiality and integrity against everyone right of the boundary) | Not protected |
|---|---|
| amounts, currencies, notes, dates, tags, settings, rates, device names | that an account exists and its name (the server stores it; login does not reveal it) |
| which entity an op touches, and whether it is a create, edit or delete (every op is padded to at least 1,024 bytes) | timing, op counts, IP addresses, the number of devices |
| the order and completeness of each device's ops (detected, §10 of the protocol) | approximate sizes: fixed buckets of 1,024 · 2^k bytes; an expense with many tags or a long setting value lands in a larger bucket |
| the passphrase against online guessing (OPAQUE plus rate limits) | the passphrase against offline guessing after a server breach: only its strength protects it |
| content at rest on the server and in the host's backups | content in `.db` backups, which are plaintext by design |
| | content on an unlocked, stolen phone until the device is revoked and keys rotated |
| | availability: the server can refuse service; devices keep working offline |

## 5. STRIDE per component

### 5.1 Phone app (Kotlin, Android)

| | Threat | Mitigation | Phase |
|---|---|---|---|
| S | A fake server or phishing screen collects the passphrase | the passphrase goes only into OPAQUE, which never sends it; the pinned server key is checked before `export_key` is used | P3 |
| S | Another app reads the device token to act as this device | token sealed by AndroidKeyStore in `noBackupFilesDir`; app-private storage | P3, P5 |
| T | A tampered APK | release signing in a separate job, certificate pinned in `scripts/sign-apk.sh` | now |
| D | A device revoked while offline (rotation, recovery, sign-out-others) loses the edits it could not push | re-join of the same account keeps and re-stamps the outbox; only edits that lost to a newer change are dropped, and the user is told; an automatic backup first | P2, P5 |
| D | The sealed identity file is lost or unreadable (a key the OS invalidated, an unseal error), and the next open or sign-in drops unpushed edits | "identity unknown" keeps the register and outbox, keeps capturing, blocks only network sync, and a sign-in to the same account is a re-join; only a readable mismatch empties the sync tables | P2, P3 |
| D | A crash between the identity-file write and the database write, or edits made while a sign-in is pending, lose data | identity flows download into a stage and never move the live register; a `sync_pending_identity` row commits first, the identity file (fsynced) second, and one locked transaction applies the flow against the live tables as they are then; a pending row or former id means "resume"; an identity with an empty `sync_account` is "unknown"; only a database copied from another device outside the app is a destructive mismatch | P2 |
| D | Signing in on a phone that holds data wipes it | sign-in replaces local data only after a warning and an automatic `.db` backup, and stops if the backup fails | P5 |
| D | A device that joins replaces the account's recovery key, so the printed sheet stops working and a forgotten passphrase becomes unrecoverable | confirmation is account state on the server (`recovery_key_confirmed_version` next to `W_r`); a join or re-join never replaces the key; only recovery, "Replace the recovery key" and a rotation do; an unconfirmed key is handled by the device that generated it, others only show a notice | P3, P5 |
| R | The owner cannot tell which device made a change | each op carries its `device_id` and `device_seq` inside the authenticated header; the device list shows names | P2, P5 |
| I | DK, the passphrase or the recovery key end up in `app_state`, a log or a screenshot | never in `app_state` or any table; the debug log records error code names only; screenshots blocked on key screens | P3, P5, now (log rule) |
| I | Android cloud backup or device transfer copies the database | `allowBackup="false"`, data extraction rules exclude everything (`docs/facts.md` F-32, F-33) | now |
| T | A `.db` backup restored on another device clones the first device's sync identity | the identity (account, device id, token, DK) lives outside the database; every restore drops the candidate's `sync_*` tables; an identity check on open | P2, P3 |
| D | A restore of an old `.db` backup while signed in replaces the data on every device | a warning first; the restore is a row diff written as ordinary ops, upserts first; the restored states and tombstones are ordinary ops, so the other devices' own `.db` backups still hold the earlier data | P5 |
| I | A `.db` backup leaks content | stated in the UI: a backup is plaintext; keys are never in it | P5 |
| D | A stolen, unrevoked phone writes junk, deletes everything, or compacts the vandalized state | without the passphrase it cannot revoke other devices, rotate keys or delete the account (re-auth); removing it as "Lost or stolen" revokes it and rotates keys; undo by restoring a `.db` or automatic backup on another device (a local write wins everywhere), or a point-in-time restore and a server reset | P4, P5 |
| E | Malicious server data exploits a parser | all parsing and validation in Rust with no-panic lints; size limits before decoding | P2, P3 |

### 5.2 Rust core (`store`, `sync`, crypto, `ffi`)

| | Threat | Mitigation | Phase |
|---|---|---|---|
| S | Ops forged under another device's id | AEAD under DK binds every header field; the `OwnOps` check rejects forged own ops | P2, P3 |
| T | A server drops, reorders or replays ops | dense server seqs, per-device seq contiguity, head high-water mark (`SeqGap`, `DeviceSeq`, `Rollback`) | P2 |
| T | A server moves a ciphertext to another account, epoch or position | header as AAD; snapshot chunk AAD with index and count | P2, P3 |
| T | A plaintext downgrade (the Actual Budget gap) | no plaintext path: every body is decrypted, never trusted as plain | P3 |
| T | A device with DK stamps far-future HLCs (a thief, or a clock set to 2099), so its writes and deletes outrank everything | a local write or restore always bumps above the current winner; a fixed HLC ceiling; key rotation clamps future HLCs in the new snapshot | P2, P5 |
| T | A device with DK writes well-formed but invalid content | every device validates with the same rules and rejects it the same way (`sync_rejected`) | P2 |
| T | Divergence between devices | deterministic last-writer-wins by HLC; property-based convergence tests | P2 |
| I | Nonce reuse breaks the AEAD | XChaCha20-Poly1305 with 24-byte random nonces from the OS RNG, fresh per encryption | P3 |
| I | Secrets linger in memory | `zeroize` types; secrets never cross to Kotlin except as sealed blobs | P3 |
| I | A broken or backdoored primitive | only the four accepted crates (two without a stated audit), pinned, `cargo deny` advisories; RFC known-answer vectors | P3 |
| D | A huge or malformed op aborts the `.so` (panic = abort) | clippy no-panic and checked-arithmetic lints extended to `crates/sync`; size limits; fuzzing of the decoders | P2 |
| D | Ops a device cannot read block sync | deferral to `sync_pending`; snapshots carry ops a device could not apply in `held`, so compaction never drops them | P2 |
| E | A migration loses rows | additive v8 migration, pre-migration copy, row-for-row migration tests on v5–v7 fixtures | P2 |

### 5.3 Sync server (Worker and Durable Objects; the AWS fallback is documented, not built)

| | Threat | Mitigation | Phase |
|---|---|---|---|
| S | Account takeover by guessing the passphrase online | OPAQUE; `LOGIN_RATE` per account (in the account name's Durable Object, so unknown names are limited alike) and per IP (in the client address's Durable Object); one answer for a wrong passphrase and an unknown account | P4 |
| S | A thief with an unlocked phone guesses the passphrase online through re-auth, or through a revoked phone's `prior_device_token` login bucket (both outside the per-account `LOGIN_RATE`) | `REAUTH_RATE` per token plus a per-account slow-down after `REAUTH_FAILS_BEFORE_DELAY` failures, applied to both, never a lockout; the meter's floor of 10^10 guesses | P4 |
| D | Lockout: an attacker who knows the account name burns `LOGIN_RATE` or `RECOVERY_RATE` | signed-in devices need no login (tokens), and re-auth is limited per device token; devices that must log in again (a re-join after a rotation or recovery, or a reset) present their revoked or expired token and get its own bucket; only a fresh install's sign-in, or a device whose token a point-in-time restore forgot, waits on the account bucket; per-IP limits; the account name is not public | P4 |
| S | Account enumeration | dummy OPAQUE records and dummy recovery hashes for unknown accounts | P4 |
| S | A stolen device token | revocation from any other device (with the passphrase); rotation | P4, P5 |
| T | Appends out of order or twice | compare-and-set on the head; `UNIQUE(op_id)`; `device_seq` contiguity; single writer per account | P4 |
| T | A rollback (point-in-time restore, a restored server backup, a malicious host) serves an old head, an old snapshot, or an old key epoch whose DK a thief holds | high-water marks for epoch, head and snapshot per account, kept outside the database and across sign-in; an older epoch is refused before any wrap is used; a server reset is a passphrase-authorized rotation from a device, entered through a reset login so it works even when the restored server knows no current token; a fresh install trusts its first sign-in | P2, P3, P4 |
| S | A host serves a state from before a passphrase change and gets the owner to "reset" with the retired passphrase, which the host may have guessed offline | a reset always re-registers OPAQUE and builds `W_p` from the new `export_key`; `W_p` carries a passphrase generation, and below the device's generation mark the new passphrase must differ from the login one; every reset warns that the login passphrase may be an old one and needs a confirmation to keep it; a normal sign-in that sees an older `(epoch, W_p version)` pair reports `Rollback`, while a reset's newer epoch is accepted and adopted | P3, P4 |
| S | A login started with the old passphrase finishes after a passphrase change or a recovery | a new OPAQUE record ends every pending login and re-auth | P4 |
| T | Two devices compact at once and lose ops | snapshot compare-and-set on the previous snapshot id and `base_seq` | P4 |
| T | Ops written under an old key after a rotation | epoch fencing (`KeyEpochStale`) | P4 |
| R | No record of device changes | the server keeps revoked device rows with `revoked_at`; device adds and removals are visible in the device list | P4 |
| I | The server database leaks | it holds only ciphertext, wraps, OPAQUE records and token hashes; the passphrase policy and meter limit offline guessing | P3, P4 |
| I | Logs leak secrets or bodies | log event names, account and request ids and sizes only; never bodies, tokens, OPAQUE messages or wraps; Workers invocation logs off, since request metadata may carry the token headers, and no `wrangler tail` on the live Worker | P4 |
| D | Floods, oversized bodies, storage exhaustion | rate limits, batch and op size limits, padding classes, per-account quota, `MAX_DEVICES`; tokens and `login_id`s bound to their account under the server secret, so the Worker refuses made-up ones before any Durable Object; unknown names answered by the Worker; an account object only from a successful registration, emptied once its row is gone; names and addresses spread over a fixed set of 16 objects each; IPv6 clients counted by /64; a WAF rate-limiting rule at the edge | P4 |
| D | Open registration: an outsider creates accounts, each with `ACCOUNT_QUOTA_BYTES` | registration is server configuration with no open mode (ADR 0031): `invite` (the default) needs a one-time code minted by the owner's admin tool and stored only as a labelled SHA-256, `first-account` takes one account, `closed` none; code guesses count against `REGISTER_RATE` per IP (per /64 for IPv6) and a 100-bit code makes guessing hopeless; a request without a valid code learns nothing about which names exist; the WAF rule | P4, SH |
| S | A leaked or intercepted invite code is used by someone else | one-time and bound to the first account that redeems it, expires (`INVITE_TTL_DAYS`), `invite --revoke`; sent only over TLS in `x-akon-invite`, never logged; the owner sees who used it (`invite --list` shows the account id, `account` lists the accounts) and deletes that account at once with `akon-sync account --delete <id>` (its devices are signed out, its data dropped, its name freed, and the invites it redeemed revoked for good, so the leaked code cannot make another account) | SH |
| D | Total loss of server data | every device holds the full data; the server reset (protocol §14.5) re-seeds from a device and the other devices re-push what it lacks; 30-day point-in-time restore on Durable Objects; daily encrypted copies to R2 (protocol §11) | P4 |
| E | One account reads another's data | one Durable Object per account; the client names it in `x-akon-account`, the Worker checks that the token is bound to that account, and the object checks the token's hash against its own devices; contract tests for cross-account access | P4 |
| I | `login_id` reveals the account id behind a name to anyone who knows the name | accepted: the id is not a secret (every envelope carries it) and gives no access; a made-up token for it is refused by the Worker; unknown names get stable stand-in ids, so it tells nothing about existence | P4 |
| I | Timing tells a known name from an unknown one: the Worker answers unknown names itself, a real login reaches the account's object in `apac`, so from far away one `/login/start` differs by a round trip (tens to hundreds of ms), at up to `LOGIN_RATE` per name and per IP or /64 | **accepted for v1, pending the owner's confirmation** (phase 4 report, "Owner check"): `/register/start` already answers `AccountNameTaken` by design, the per-name and per-IP buckets limit probing, and the account name is not public. If not accepted: send the stand-in through one of the 16 name objects so both paths make one object round trip | P4 |
| S | A recovery token issued before a recovery-key replacement is used within its `REAUTH_TTL` (5 min) | a recovery-key replacement and every rotation end the recovery tokens of the old key (phase 4, gate B) | P4 |

### 5.4 Cloudflare account

| | Threat | Mitigation | Phase |
|---|---|---|---|
| S | Someone logs in as the owner | security-key 2FA; scoped API tokens with expiry; no global API key | P4 |
| T | A malicious Worker is deployed (a stolen token, a compromised laptop, a bad dependency) | impact: it reads the OPAQUE setup secret and every account record, so it can guess every passphrase offline; it sees `auth_r` during a recovery; it can revoke devices, roll back, fork, freeze or delete data. It cannot read content or forge ops. Mitigations: only the owner deploys, from a reviewed commit, with a scoped token on a security-key account and no deploy token in CI; devices detect drops, reorders and rollbacks; the passphrase policy limits offline guessing | P4 |
| D | Cloudflare account takeover deletes the Durable Objects and the R2 copies (same account) | every device holds the full data; a server reset cannot run (its reset login needs the deleted OPAQUE record), so the last resort applies: sign up a new account from the device with the most data and let the others join it (protocol §14.5); whether point-in-time restore survives a deleted namespace is unverified (protocol O-24) | P4 |
| T | A public `*.workers.dev` route or an exposed preview | `workers_dev = false` in the checked-in `wrangler.toml`; one custom route | P4 |
| I | Secrets leak (setup secret, tokens) | `wrangler secret` with `secrets.required`; the setup secret's offline copy in the owner's password manager; never in git or logs | P4 |
| I | Cloudflare logs show IPs and timing | accepted: metadata is not protected (§4) | — |
| D | A runaway bill or account suspension | Cloudflare has no hard spending cap: billing notifications, the server's own limits and the WAF rule keep an outsider's requests cheap and leave no storage behind them; the Free plan stops serving at its daily limits; the documented AWS fallback as the exit | P4 |
| E | An over-scoped CI token | no Cloudflare token in CI until the deploy ADR decides otherwise | P4 |

### 5.5 GitHub repository and CI

| | Threat | Mitigation | Phase |
|---|---|---|---|
| S | Someone pushes a release tag | `v*` tag ruleset; the `release` environment needs the owner's approval (ADR 0022) | now |
| T | A compromised action or dependency | actions pinned to commit SHAs; Gradle verification metadata; `cargo deny`; caches written only from `main` (ADR 0023) | now |
| T | A pull request runs with secrets | no `pull_request_target`; read-only token; no secrets in CI (ADR 0023) | now |
| T | The pinned server key or protocol constants changed in a sneaky commit | protocol constants are named constants with known-answer tests; the pinned OPAQUE server key is the Gradle property `akon.syncServerKey` (exactly 64 hex digits, parsed by `SyncConfiguration` under a known-answer test), which the release workflow takes from the repository variables `AKON_SYNC_SERVER_URL` and `AKON_SYNC_SERVER_KEY` (ADR 0031; public values, so variables, not secrets); a local `-P` or `~/.gradle/gradle.properties` value changes only that machine's builds (phase 5a round 2) | P3, P5, SH |
| T | Someone with admin rights on the repository points a release at another server (changes both variables) | variables need repository admin rights; every release still needs the owner's approval of the `release` environment and a protected `v*` tag; the app pins the key, so the other server is a separate service: no existing account signs in there and nothing of the owner's server is exposed; the owner checks both variables before approving a release (runbook step 4) | SH |
| R | Unreviewed changes to protocol rules | conventional commits, reviewed lanes, mutation testing on the merge and tamper checks | P2 |
| I | Secrets or real data committed | `keystore.properties` and `*.keystore` gitignored; synthetic fixtures only (ADR 0007); no server secrets in the repo | now, P4 |
| D | CI caches poisoned | caches saved only on `main`; `gh cache delete --all` after a suspected compromise | now |
| E | The build steals the signing key | the key exists only on the sign runner, which runs no build code (ADR 0022) | now |

### 5.6 Home server (self-host, ADR 0031)

The server phone runs a NixOS container; `akon-sync serve` listens on 127.0.0.1 behind a
token-based Cloudflare Tunnel. Everything in §5.3 holds; these rows are specific to the host.

| | Threat | Mitigation | Phase |
|---|---|---|---|
| I | **The server phone is stolen** (or its storage copied) | it holds what any host holds: ciphertext, wraps, OPAQUE records, token hashes, and the OPAQUE setup, which allows offline passphrase guessing (the passphrase policy is the defense) but no content; the owner rotates: a new setup and app build, then every account recovers and rotates keys (runbook "Lost or leaked setup"); the tunnel token on the phone lets the thief serve the hostname until the owner deletes the tunnel; devices detect rollbacks and forks | SH |
| D | **Power or Wi-Fi outages** on the home network | devices queue changes in their outbox and sync later; nothing is lost; `synchronous = FULL` and WAL keep every answered write across a power cut (a test kills the server during appends); the hourly housekeeping and the backup timer resume after a reboot (`Persistent=true`) | SH |
| D | **Losing the phone or its storage** with the backups on it | every device holds the full data; a server reset re-seeds a new server from the device with the newest data (protocol §14.5) once a new setup is deployed; the setup's two offline copies avoid the recovery step; backups on another disk when one exists (`backupDir`) | SH |
| S | **The home network and the phone itself**: another device on the LAN, or anything on the phone, reaches the port | the server binds 127.0.0.1 only, so the LAN cannot reach it; `IPAddressAllow=localhost` and `IPAddressDeny=any` where the host applies BPF (the target container does not). **On the phone the loopback is not a fence:** the container shares the phone's network namespace, so every Android app (while the framework runs), the Alpine host layer and every NixOS service there, the internet-facing file servers included, reach 127.0.0.1:8790 and may send any `cf-connecting-ip`, choosing their rate-limit bucket. They get no more than an internet client: every content rule, token and quota applies, and the connection bounds (head timeout, head buffer, write timeout, connection lifetime, connection cap, `LimitNOFILE`) keep them from holding the server's file descriptors, memory or connection places for good: a connection that never finishes a head, idles, never reads its answers (pipelining) or reads them too slowly is closed within the head timeout, the write timeout or its lifetime. One that keeps reopening idle connections can still fill the 256 places and the listen queue and delay the tunnel's requests while it keeps at it (one global cap, shared with the tunnel; accepted like the CPU flood below). A compromised app or file server on the phone can still flood the server's CPU within those bounds (accepted, as for any local service) | SH |
| T | **The tunnel**: Cloudflare terminates TLS and could read or change requests | accepted as on the Worker host: content is end-to-end encrypted and authenticated, and the pinned OPAQUE key defeats a substituted server; metadata is visible to Cloudflare (§4); no Access policy (the app cannot log in interactively), so the hostname is public and the registration mode, the rate limits and the request caps carry the load; an optional WAF rate-limiting rule at the edge | SH |
| D | Floods through the tunnel or from the phone exhaust it (CPU, disk, memory, file descriptors) | the shared rules' size, rate and quota limits; per connection, a head timeout that also closes idle kept-alive connections (`--header-timeout-s`, 20 s), a 64 KiB head buffer, a write timeout for a client that reads no answers (`--write-timeout-s`, 20 s) and a lifetime after which it finishes its request and closes (`--connection-lifetime-s`, 600 s); at most `--max-connections` (256) open at once, more waiting in the listen queue, with `LimitNOFILE` above it; per request, a body cap (a body over 2 MiB is read and dropped, never kept or parsed, up to 8 MiB so the client reads its `413`; one declared larger is answered at once), a request timeout and a concurrency cap (`503`) whose place is held until the request's database work ends. `MemoryMax` and `TasksMax` are set but not enforced in the target container (no delegated cgroup controller), so these bounds carry the load there; tests over HTTP pin each one. A WAF rate-limiting rule at the edge is a deploy step | SH |
| D | **An admin command run as root** (`sudo akon-sync …`) leaves files in the data directory the service cannot open, so backups and invites fail silently | every command that works in the data directory refuses unless it runs as the directory's owner (with a `sudo -u akon-sync` hint); the module's `akon-sync` and `akon-sync-invite` on the PATH switch to the service user when run as root and refuse anyone else; tmpfiles creates the data directory and both lock files for the service at boot; the VM test runs this case | SH |
| E | A bug in the server process is exploited | a dedicated system user with no capabilities, `NoNewPrivileges`, `ProtectSystem=strict` with only the data and backup directories writable, a system-call filter, `MemoryDenyWriteExecute`, `RestrictNamespaces`, `RestrictAddressFamilies`; memory-safe Rust with the no-panic and checked-arithmetic lints; the directives the container cannot apply are listed in the runbook | SH |
| I | Logs or backups leak secrets | logs carry only the method, route, status and duration; backups hold the database (no setup file, no plaintext), 0600 in a 0700 directory; a deleted account remains in backups until they rotate out (`backupKeep`) | SH |
| T | A malicious update of the server (a compromised dependency or commit) | the owner pins the flake input to a reviewed commit; `cargo deny` and pinned versions for axum, tokio and clap; impact as a malicious Worker in §5.4 (reads the setup and account records, no content) | SH |

## 6. Accepted risks

- **Metadata** (timing, sizes, IPs, op counts, device count) is visible to the host.
- **Offline guessing after a server breach** is possible; the passphrase policy, the blocklist and
  the meter (protocol §13) are the only defense. The minimum length is 12 by the owner's choice,
  below NIST SP 800-63B rev 4's 15 for a single-factor password, so the blocklist and the meter
  carry that much more weight. The meter refuses "Weak" (under 10^10 guesses) but accepts "Fair"
  with a warning, and "Fair" falls to a large offline fleet in hours to years. Two-secret mode,
  which would remove it, is off by the owner's choice.
- **A stolen unlocked device** keeps access until it is revoked and keys are rotated; data written
  before rotation stays readable to whoever copied DK.
- **A device removed as "No longer used"** does not trigger a rotation. If it was in fact
  compromised, whoever copied DK can read data written later, until a rotation, if they also get
  the server's ciphertext (a host breach or a malicious server; the revoked token no longer pulls).
- **A frozen or forked view** served by a malicious server is not detected in v1 (open O-7).
- **A fresh install trusts its first sign-in:** it has no high-water marks yet, so a rolled-back
  server is detected only by devices that saw the newer state.
- **A thief can compact a vandalized state** with the device token alone (compaction is routine).
  The undo is a `.db` or automatic backup restored on another device, or a point-in-time restore
  and a server reset.
- **Number-keyed settings** written by another device that used a tag number later lost in a
  collision point at the number's new owner (protocol §7.4; Hard constraint 2 keeps the format).
- **A mis-copied recovery key** is found only at recovery: confirmation types back the last group
  only (the owner's choice), so an error in another group is not caught at sign-up.
- **`.db` backups are plaintext** and are the owner's responsibility once exported.
- **Pre-1.0 `workers-rs`** and a proprietary Durable Objects API; the exit is the documented AWS
  fallback (not built) or self-hosted workerd.

## 7. Mitigations by phase

| Phase | Mitigations |
|---|---|
| Now | Android backup opt-out; error-code-only debug log; release signing split; pinned actions; synthetic fixtures; no secrets in CI |
| P2 | additive v8 migration and its tests; per-entity HLC bump and the HLC ceiling; identity flows that stage the account's state and never move the live register; the database as the identity commit point and the identity check on open (resume for an interrupted flow; a mismatch empties the sync tables, an unknown identity keeps them and blocks only network sync); restore as a row diff that drops the candidate's `sync_*`; re-join that keeps offline edits in their original HLC order; own-op tracking; per-device seqs and every tamper check; deterministic merge, tag merge and renumber ops, the rebase rule with its fallback, and convergence tests; shared validation with re-validation after updates; deferral and `held` snapshot entries; no-panic lints on `crates/sync`; fuzzing the decoders; oversized writes refused at capture; compaction allowed with unpushed rows |
| P3 | OPAQUE with Argon2id and the pinned server key on every flow; DK wraps with their own versions; recovery key with checksum; XChaCha20-Poly1305 with header AAD; the accepted, pinned crates and known-answer vectors; passphrase policy and meter; AndroidKeyStore sealing of the identity file; high-water marks outside the database; nothing secret in `app_state`; recovery-key confirmation as account state, never replaced by a join |
| P4 | per-account Durable Object; compare-and-set appends and snapshots; deduplication that survives compaction; epoch fencing; re-auth for privileged actions; rate limits (re-auth per device), size limits, fixed padding buckets, quotas; dummy records; redacted logs; Cloudflare account hardening and deploy rules; daily encrypted copies to R2; the server reset through a reset login that always re-registers OPAQUE; expiring unused device rows; deduplication with a per-device compaction watermark; a per-account slow-down for failed re-auths; a separate login bucket for re-joins and resets presenting their prior token |
| SH | the self-hosted server (ADR 0031): registration modes and one-time invites; loopback bind and the loopback-only trust of `cf-connecting-ip`; connection bounds (head timeout, head buffer, connection cap, `LimitNOFILE`), body cap, timeout and concurrency cap; `account --delete`; method-route-status-duration logs; `synchronous = FULL`; online, checked, rotated backups; a restore that changes nothing unless it keeps a checked undo copy, takes only an akon-sync database and runs next to no other tool; the OPAQUE setup written once, 0600, refused when others may read it; the hardened NixOS unit; the contract suite against the real binary over HTTP |
| P5 | revoke (with re-auth) and rotate in the UI; device list; screenshot blocking and typed confirmation of the recovery key's last group; the "a backup is plaintext" notice; restore and sign-in warnings; the re-join summary of kept offline edits; the rollback explanation and "Reset the server copy"; sync status and tamper errors shown through `errorMessage(code)`; join backups kept until the user exports or deletes them, with sizes shown; the deleted-account and empty-account prompts |
