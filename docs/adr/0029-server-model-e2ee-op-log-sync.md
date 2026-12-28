# 0029. Server model with end-to-end encrypted op-log sync

- Status: accepted; §5 amended by [0031](0031-self-host-first.md) (self-host first, the Worker
  as the documented alternative)
- Supersedes in part: [0005](0005-frankfurter-rate-source.md) (once sync is on, the rate fetch is
  no longer the only network traffic, and encrypted expense data leaves the device)
- Amends: [0003](0003-app-state-byte-compatible-keys.md) (`app_state` settings also sync; keys and
  key wraps never go in `app_state`)
- Recorded from: the owner's decisions of 2026-12-24 and 2026-12-25 in
  `docs/planning/sync/proposal.md` §1–5, §8 and §9 (A1–C3), the owner's final decision on the
  minimum passphrase length (12, 2026-12-25), the round-3 design review of this lane (rollback,
  re-join, restore and HLC fixes in `docs/sync-protocol.md`), and the research behind it in the same
  folder (`research-signal.md`, `research-etebase-actual.md`, `research-hosting.md`; gitignored,
  local only, every claim there cited to a pinned commit or vendor page)
- Detailed in: [`docs/sync-protocol.md`](../sync-protocol.md) (draft v1, with the test plan and
  the passphrase policy), [`docs/threat-model.md`](../threat-model.md) and
  [`docs/sync-app-state.md`](../sync-app-state.md) (which `app_state` keys sync)

## Context

Akon Money is local-only: one SQLite file on one phone, no server, no account. The only copy of
the data is the device plus whatever `.db` backups the owner exports by hand. The owner wants the
same data on several of their own devices (a phone and a tablet) without trusting anyone with it:

- a server model with user accounts;
- end-to-end encryption, where neither the host nor the owner's own server configuration is
  trusted;
- incremental sync of small operations, following *Designing Data-Intensive Applications*, not
  whole-database uploads;
- one account per person, with several devices;
- no shared spaces and no multi-user, ever;
- no PIN.

`docs/engineering-guidelines.md` §8 says "the server is authoritative". With end-to-end encryption
the server cannot read an amount, so that rule needs a restatement for this project.

## Decision

### 1. Our own small protocol

- Build a small sync protocol instead of adopting an existing one. It borrows:
  - from Signal: the key hierarchy (one random data key wrapped by each secret), the
    passphrase and recovery-key wraps, per-device credentials, and a server that enforces the
    shape of the data, never its meaning;
  - from Etebase: a server-assigned sequence number as the pull cursor;
  - from Actual Budget: hybrid logical clock (HLC) ordering, deferral of ops a device cannot
    apply yet, and additive-only schema changes.
- The protocol rules live in a host-neutral Rust crate, `crates/sync`, tested natively. The
  server is a thin adapter over it (`server/`).

### 2. Sync model

- **An op is a state-based upsert:** the full new state of one entity (an expense, a tag, a
  setting, a saved exchange rate) or a tombstone, keyed by a UUID. Replaying an op is idempotent;
  the merge is a rule per entity.
- **Local capture is a transactional outbox:** the domain write and its op are saved in the same
  SQLite transaction (guidelines §7.1).
- **The server keeps an append-only log per account.** Each op's plaintext header holds the
  account, the op id, the device id, the per-device seq, the key epoch, the format version and the
  size; the body is AEAD-encrypted with that header as associated data. The server-assigned seq is
  stored next to the envelope, not in it (it does not exist when the client encrypts).
  - An append carries a compare-and-set on the head seq; a duplicate op id is ignored and
    answered with its original seq.
  - A pull asks for the ops "after seq N".
- **Conflicts:** last writer wins per entity, ordered by HLC with the device id as the tiebreak.
  The rule is deterministic, so every device converges. Per-field merging (Actual) was not chosen:
  a single person rarely edits one expense on two devices at once, and an expense's amount,
  currency and main-currency amount must change together. A local write is always stamped above
  the entity's current winner, so a device with a wrong clock can never make a later edit lose.
- **Compaction:** a client writes an encrypted snapshot with a compare-and-set; the server then
  drops the ops at or below it. A new device loads the snapshot plus the tail.
- **Schema evolution:** ops carry a format version; a device defers ops it does not understand
  yet, and sync-visible schema changes stay additive only (the same rule as Hard constraint 1).
- **Tamper detection:** per-device seqs inside the authenticated header let clients detect a
  server that drops, reorders or replays ops.

### 3. Accounts and keys

- **DK**, a random 256-bit data key, encrypts everything. The server stores it wrapped twice:
  - by the passphrase, through the OPAQUE `export_key` (RFC 9807, crate `opaque-ke`), whose key
    stretching is Argon2id on the phone (m = 64 MiB, t = 3, p = 4, RFC 9106's second recommended
    setting);
  - by a printed recovery key: 32 random bytes in Crockford base32 with a checksum.
- **Login is OPAQUE.** The passphrase never leaves the phone, and the server cannot test guesses
  online beyond its rate limit. The app pins the server's OPAQUE public key. An unknown account
  gets a dummy record, so the server does not reveal which accounts exist.
- **Operations:**
  - change the passphrase: a new wrap; no data is re-encrypted; other devices stay signed in,
    with an optional "Also sign out other devices";
  - forgot the passphrase: unwrap DK with the recovery key, then set a new passphrase;
  - lost device or suspected leak ("rotate keys"): a new DK, key epoch + 1, a new snapshot, new
    wraps and a new recovery key; the other devices are signed out and re-join with the
    passphrase, keeping the edits they could not push.
- **Devices:** each device has its own random token, stored hashed on the server; unlinking a device
  revokes its token. Removing a device does not rotate keys by default; rotation runs automatically
  when the reason given is "Lost or stolen" (decided 2026-12-25). Revoking another device, like
  every privileged action, needs a fresh passphrase re-auth. A device is added by passphrase
  sign-in. Linking by QR code from an existing device (an ephemeral key plus a single-use token
  valid for 10 minutes) is deferred to a later phase (decided 2026-12-25); its design is sketched in
  `docs/sync-protocol.md` §14.8.
- **On the phone:** DK, the device token and the device's sync identity (account id, device id)
  are sealed with an AndroidKeyStore key and stored outside the database, with the rollback
  high-water marks next to them. Keys and wraps never go into `app_state`, because `.db` backups
  carry that table, and a backup never clones a device's identity.
- **Signing in again to the same account** (after a revocation, a rotation or a recovery) keeps
  the edits the device could not push; only signing in to a different account replaces local data
  (decided 2026-12-25).
- **Server reset** (pending owner check, `docs/sync-protocol.md` §20 R-7): after a
  point-in-time restore or any rollback, devices stop with a rollback
  error, and the owner re-seeds the server from the device with the most data through a key
  rotation; the other devices re-join.

### 4. Server authority (guidelines §8, restated for end-to-end encryption)

> The server is authoritative for order (seq), identity (account and device auth), the device
> list, the key epoch, quotas and limits. Clients are authoritative for content, which every
> device validates and applies with the same deterministic Rust rules.

Logically impossible for the server, and therefore not attempted:

- content rules (amounts, currencies, dates, tags) and analytics;
- stopping a stolen device from writing well-formed ops before it is revoked;
- hiding metadata (timing, op counts, padded sizes, IP addresses).

### 5. Hosting

- **First: Cloudflare Workers with one SQLite-backed Durable Object per account.** The
  per-account single writer gives strict order; there is no OS, firewall or public bucket to
  misconfigure; 30-day point-in-time restore is built in. Estimated cost: $0 at 1 user, about
  $6/month at 1,000 users. The OPAQUE server side costs about 1 ms of CPU (measured natively;
  the WebAssembly figure is unverified).
- **Fallback: AWS, ECS or EC2,** as a second adapter over the same `crates/sync` (an axum binary
  over SQLite). The owner chose AWS over the Hetzner VM the research recommended as the fallback.
- **One host at a time.** Phase 4 builds and deploys only the Cloudflare adapter. The AWS fallback
  is **documented, not built** (decided 2026-12-25): it exists as this section and the research,
  and would be built only if the project had to leave Cloudflare (or `workers-rs` blocked
  something), replacing the Cloudflare deployment instead of running next to it. Hetzner is
  not an option. Keeping every rule in `crates/sync`, with one contract test suite (protocol
  §19.5), is what keeps that switch an adapter swap.
- Risks accepted: `workers-rs` is pre-1.0 and the Durable Objects API is proprietary. The exit
  path is the fallback adapter or self-hosted workerd; the sync rules never depend on the host.

### 6. Passphrase policy

The owner chooses the passphrase; the app shows a strength meter. The rules follow NIST
SP 800-63B rev 4: no composition rules, no forced rotation, at least 64 characters allowed, any
Unicode (normalized to NFC) and spaces, an offline blocklist check on the phone, and an entropy
estimate (zxcvbn-style) as the meter. The meter blocks passphrases below "Fair" (an estimate under
10^10 guesses) and warns on "Fair" (decided 2026-12-25).

- **Minimum length: 12 code points**, one named constant (`PASSPHRASE_MIN_CODE_POINTS = 12`),
  decided by the owner on 2026-12-25 as final.
- This is below NIST SP 800-63B rev 4, which requires at least 15 characters for a password used
  as a single factor, as this passphrase is. The owner chose 12 knowingly.
- Because of that, and because a server breach allows offline guessing at Argon2id cost with no
  rate limit, the blocklist and the strength meter carry more weight than in NIST's setting,
  which assumes online guessing throttled by the server. Length alone says little about strength.

Full policy: `docs/sync-protocol.md` §13.

### 7. What syncs

Every synced entity (expenses with their tags, tags, saved exchange rates) and every `app_state`
setting except three device-only keys, chosen by the owner on 2026-12-25:
`akon-money:home-last-page:v1`, `akon-money:history-last-page:v1` and
`akon-money:dynamic-color:v1`. The theme syncs. `docs/sync-app-state.md` lists every key.

### 8. Testing and crypto

- Test-first, as in `AGENTS.md`, plus property-based convergence tests, RFC known-answer vectors
  for the crypto, fault injection (a server that drops, reorders or replays ops) and reviewer
  mutation tests.
- Only these crypto crates, and no hand-rolled primitives: `opaque-ke` 4.x, and RustCrypto
  `chacha20poly1305`, `argon2` and `hkdf` (with `sha2`). `chacha20poly1305` has an NCC Group audit;
  `opaque-ke` was audited by NCC Group in 2021 on an older version; `argon2` and `hkdf` state no
  audit. The owner accepted all four (2026-12-25) on condition that each is pinned to an exact
  version, checked with `cargo deny`, and pinned by RFC known-answer vectors.

### 9. Phases

Each phase is its own lane, review and minor release:

1. this ADR, `AGENTS.md`, the threat model, the protocol draft and an onboarding mockup;
2. local: schema v8 (UUIDs, outbox, HLC), the op format, the merge and its convergence tests;
   no network;
3. crypto: DK wraps, the recovery key, the OPAQUE client, AndroidKeyStore;
4. server: `crates/sync` server rules plus the Workers adapter;
5. Android: onboarding, sync status, background sync, the device list and revoke, key rotation.

Until phase 5 ships, the app stays local-only. QR device linking comes in a later phase, after
v1.

## Alternatives rejected

- **Etebase:** a versioned document store, not an op log; no recovery key, no device revocation
  and no key rotation; the released crate (0.6.5) links libsodium and, by default, OpenSSL; one
  main maintainer, and the server had no commits for 29 months before December 2026.
- **Supabase:** its value is Postgres with row-level security and its own password auth, which
  both work on plaintext and on a server-verified password. With the host untrusted, it reduces
  to a blob store with more policy surface to misconfigure. No separate Supabase research was
  done; the reason is the owner's trust decision.
- **Whole-database encrypted backups as sync:** every change uploads the whole file; two devices
  that both changed something cannot merge, so the last upload silently drops the other's edits.
  The owner chose incremental op sync.
- **A PIN:** a short PIN is safe only behind an enclave that limits guesses (Signal's SVR); with
  the database of a plain server, a 6-digit PIN falls in minutes offline.
- **Shared spaces or multi-user:** ruled out by the owner. One person's devices all legitimately
  hold DK, so no group key agreement, per-member keys or membership hiding are needed.
- **AWS Fargate as the primary host:** $50–100/month at idle (load balancer, IPv4 and NAT
  charges) to serve about 2 requests per second, and the most parts to misconfigure (VPC, ALB,
  ECR, IAM roles).
- **Also considered:** SRP-6a (no independent audit of the Rust crate) and Bitwarden-style auth
  hashes (precomputation is possible) instead of OPAQUE; a generated 6-word passphrase (the owner
  chose a self-chosen one with a meter); 1Password-style two-secret mode (off: every new device
  would also need the printed key); a Hetzner VM on NixOS as the fallback host (the research's
  pick; the owner chose AWS instead).

## Consequences

- The app gains an account, a server and a second network peer. `README.md` keeps describing the
  shipped local-only app until sync ships; `AGENTS.md` describes the plan.
- The server learns metadata: which account syncs when, from which IP, how many ops and roughly
  how large (bodies are padded). It never learns amounts, notes, tags or settings.
- A server breach exposes the passphrase wraps to offline guessing at Argon2id cost; the
  passphrase policy and the meter are the defense (`docs/threat-model.md`). With a 12-character
  minimum, below NIST rev 4's 15, the blocklist and the meter are what keep short passphrases
  strong.
- Losing both the passphrase and the recovery key makes the server copy unrecoverable by design.
  Every device still holds the full data locally, and `.db` backups stay the last line of
  defense.
- Schema v8 adds UUIDs, HLCs, the outbox and sync tables, by an additive migration that keeps
  every row; restores of v5–v7 backups keep working. A `.db` restore while signed in is one big
  local edit that replaces the data on every signed-in device, after a warning (decided
  2026-12-25); it is computed as a diff of logical rows, never a page copy. A device's sync
  identity lives outside the database, so a backup never clones it.
- `app_state` keys and values stay byte-compatible. Tag numbers become synced data, the same on
  every device (the UUID is the identity), so values that hold tag numbers sync unchanged; expense
  ids stay local. Tags with the same name are the same tag: offline duplicates merge
  deterministically on every device (decided 2026-12-25).
- Phase 4 adds a deploy path for the server, which gets its own ADR (secrets, the OPAQUE server
  setup backup, `workers_dev = false`, spending limits).
