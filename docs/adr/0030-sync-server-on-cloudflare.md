# 0030. The sync server: host-neutral rules in `crates/sync-server`, a thin Cloudflare adapter

- Status: accepted (built in phase 4, not deployed); amended by [0031](0031-self-host-first.md)
  (self-host first; the Worker gains the registration role and the `REGISTRATION` var)
- Implements: [0029](0029-server-model-e2ee-op-log-sync.md) §4–§5 (the server and its host)
- Recorded from: the phase 4 brief, `docs/sync-protocol.md` §9–§19, the hosting research
  (`docs/planning/sync/research-hosting.md`, gitignored) and what the phase 4 build found
- Detailed in: [`server/cloudflare/README.md`](../../server/cloudflare/README.md) (build, local run,
  deploy steps, rollback, the proposed deploy job) and the "Phase 4" notes in
  [`docs/sync-protocol.md`](../sync-protocol.md)

## Context

ADR 0029 chose Cloudflare Workers with one SQLite-backed Durable Object per account, and required
that the sync rules never depend on the host, so that a move to the documented AWS fallback is an
adapter swap. The server must enforce order, identity, the device list, the key epoch, quotas and
limits exactly, never read content, and run the same rules in tests and in production.

## Decision

- **All server rules live in `crates/sync-server`**, pure Rust with no I/O and no clock (the time
  comes in with each call). It has the same no-panic and checked-arithmetic lints as `store` and
  `ffi`, and the same pinned crypto crates as `crates/sync` (`opaque-ke` 4.0.1, `sha2`, `subtle`).
  It is never linked into the Android `.so`.
- **Three roles, each a single writer over its own storage trait:**
  - the account (OPAQUE, devices and tokens, re-auth, the log, snapshots, epochs, recovery,
    quotas, deletion, the daily copy);
  - the account name (which account holds it, and the per-account `LOGIN_RATE` and
    `RECOVERY_RATE` buckets, so an unknown name is limited exactly like a known one);
  - the client address (the per-IP buckets, IPv6 by its /64).
  The name and address roles are each a fixed set of 16 objects (`ROLE_SHARDS`) that names and
  addresses are spread over by hash.
  A stateless gateway parses requests, checks sizes and shapes and calls the roles through a
  `Host` trait. Each role call is one transaction.
- **Two storages, one contract suite:** an in-memory storage and a SQLite storage written to the
  Durable Object SQL API's limits (no `BEGIN`, no `SAVEPOINT`, no `PRAGMA user_version`; the
  schema version is a table; tables are created with `IF NOT EXISTS` and only ever added to). The
  §19.3 suite runs against both natively, with the app's real client code (`crates/sync`,
  `crates/store`) on several simulated devices. The clock-free cases also run against the Worker
  under `wrangler dev`.
- **Routing:** every request that carries a device, reauth or recovery token names its account in
  `x-akon-account`; a login by name is routed through the name's role; a `login_id` starts with the
  account id it routes back to; an unknown name gets a stable stand-in account id derived from the
  server secret.
- **No object for an unauthenticated request** (phase 4 gate A, M1): tokens and `login_id`s carry
  a tag (HKDF over the server secret) that binds them to their account, so the Worker refuses a
  made-up one before it calls any object; logins and recoveries for unknown names are answered by
  the Worker itself; an account object gets a database only from a successful `register/finish`
  and is emptied (`deleteAll`) once its account row is gone.
- **The Cloudflare adapter (`server/cloudflare`) has no rules:** a routing Worker and three
  SQLite-backed Durable Object classes (`AccountObject` per registered account, `NameObject` and
  `AddressObject` as the fixed sets above), created with the `apac` location hint, each role call in one `transactionSync`. The account's alarm runs
  housekeeping and the daily copy to the private R2 bucket `akon-sync-backups`.
- **Its own Cargo workspace,** excluded from the root one, with its own lock file and `deny.toml`,
  so `workers-rs` and `wasm-bindgen` stay out of the app's dependency tree. `scripts/check.sh` runs
  `cargo fmt`, clippy for `wasm32-unknown-unknown` with `-D warnings`, and `cargo deny` on it.
  The `deny.toml` adds one server-only license exception: `matchit` (BSD-3-Clause), the router of
  `workers-rs`, which never ships in the APK.
- **Pins:** `worker` 0.8.7 exactly (pre-1.0; a bump is its own reviewed commit), with
  `wasm-bindgen` 0.2.130 exactly. Not 0.9.0: it calls the runtime's `tracing.getActiveSpan` on
  every request, which the workerd bundled with the Nix `wrangler` (4.93.0, 2026-05-18) lacks, so
  `wrangler dev` could not run it.
- **Every tool comes from Nix** (`flake.nix`): the `wasm32-unknown-unknown` target, `worker-build`
  0.8.7 and a `wasm-bindgen` CLI 0.2.130 built from crates.io sources, `wasm-opt`, `esbuild` and
  `wrangler`. The shell hook points `worker-build` at them, so a build downloads nothing.
- **Safe defaults in `wrangler.toml`:** `workers_dev = false`, `preview_urls = false`, the custom
  domain left commented until the owner adds it, the only secret `OPAQUE_SERVER_SETUP` declared
  under `secrets.required` and set with `wrangler secret put`, a private R2 bucket, and Workers
  invocation logs off, because request metadata may carry the token headers; the Worker logs one
  redacted line per request.
- **Agents never deploy, log in or create cloud resources.** The owner deploys by hand following
  the README. A GitHub Actions deploy job is proposed there under ADR 0022's rules, not added.

## Consequences

- The AWS fallback implements the same `Host` and SQL storage traits with `rusqlite` (already the
  native storage of the tests) and must pass the same suite before it replaces Cloudflare.
- Cases that move the clock (TTLs, rate windows, the daily copy alarm) run only natively;
  `wrangler dev` has no clock to move.
- A data restore (Durable Object point-in-time restore or a daily R2 copy) has no tool yet; either
  is a server rollback that ends in a server reset (§14.5). Retention of the R2 copies is an owner
  decision (O-23).
- The OPAQUE setup is the one secret whose loss forces every account through recovery and an app
  release with a new pinned key (and, since token tags derive from it, every device re-joins); the
  owner keeps two offline copies.
- Cloudflare has no hard spending cap; the README adds a WAF rate-limiting rule at the edge, and
  the emergency kill switch is detaching the custom domain (a deploy without `routes` leaves it
  attached).
- A `workers-rs` 0.9 upgrade waits for a Nix `wrangler` whose workerd has the tracing API.
