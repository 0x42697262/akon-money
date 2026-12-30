# AGENTS.md — akon-money

Guidance for coding agents (and new contributors) working in this repo.

## What this is

**Akon Money**: a multi-currency (main currency PHP by default) Android expense tracker. Native
Kotlin + Jetpack Compose UI (Mihon-style) on top of a Rust core (SQLite via rusqlite, exposed
through UniFFI). The app is in daily use on the owner's phone: **existing on-device data must
always survive your changes** (see Hard constraints).

**Sync is optional and off until the user signs in:** without it, all data lives in one SQLite file
on the device, and a build without a sync server (`akon.syncServerUrl`, `akon.syncServerKey`)
says "Sync isn't available in this build" and never contacts one. **The server model** (ADR 0029,
[`docs/adr/0029-server-model-e2ee-op-log-sync.md`](docs/adr/0029-server-model-e2ee-op-log-sync.md)):
one account per person, end-to-end encrypted op-log sync between that person's devices, a server
that never reads content, no shared spaces and no PIN. It shipped in phases (local ops and merge,
crypto, server, Android data layer, Android screens); deploying the server stays the owner's step. The design is in `docs/sync-protocol.md` (draft v1),
`docs/threat-model.md` and `docs/sync-app-state.md`; the owner's sync planning notes are in
`docs/planning/sync/` (gitignored, local only).

The previous Tauri + Vue app was removed (commit e03f012); git history keeps it. Planning notes live
in `docs/planning/kotlin-rewrite/` (gitignored, local only): decisions D-xx, assumptions A-xx,
mockups, task list.

## Layout

```
crates/
├── store/           persistence + domain rules (SQLite schema v8, migrations, CRUD, CSV, backup, currency),
│                    and the store side of sync (register, outbox, capture, apply, snapshots, restore diff)
├── analytics/       pure report engines (analyze, overview, month pace, drill-downs, inflation, momentum, impulse, scenarios)
├── zone/            device-zone local date of a stored spent_at (IANA zones, bundled tz database)
├── receipt/         receipt import (ADR 0032): OCR lines → rows in minor units (the M0 parser rules), row notes,
│                    the note tokens the store's tag history and duplicate check use; local eval: examples/eval.rs
├── ffi/             UniFFI facade: Store object + records, FfiError { code, detail }; no rules of its own
│   └── jvm-smoke/   local-only JVM check of the generated Kotlin bindings (run.sh)
├── uniffi-bindgen/  the bindgen binary (kept out of the Android .so)
├── sync/            host-neutral sync rules: HLC, ids, op payloads and padding, validation, last writer wins,
│                    tag aliases and renumbers, snapshots, the re-join rule; crypto (XChaCha20-Poly1305
│                    envelopes and snapshot chunks, DK and its wraps, the recovery key, the OPAQUE client),
│                    the passphrase policy and blocklist (data/), rollback marks, the identity file format
│                    and the account client flows; the endpoints' wire format and the sans-IO transport
│                    seam (wire, transport); no I/O
├── sync-server/     host-neutral server rules (ADR 0030): account, name and address roles over storage
│                    traits (in memory, SQLite), the gateway, OPAQUE server, the daily copy; no I/O, no clock;
│                    the §19.3 contract suite (tests/); never in the .so
└── fixtures/        deterministic synthetic dataset → tests/fixtures/ (DBs v5/v6/v7/v8 + JSON)

apps/android/        Gradle root (Kotlin 2.4, AGP 9.5, Compose, Voyager, minSdk 26)
├── core/ffi         generated bindings + libakon_ffi.so built by cargo-ndk from Gradle
├── domain           pure Kotlin models, repository interfaces, small pure rules
├── data             repositories over the Rust Store, Frankfurter rates, SAF files, debug log, preferences
├── ui/core          theme (Mihon presets), components, settings DSL, icons, format helpers, Route keys, TestTags
├── ui/feature/*     home, editor, history, insights, tags, settings, backup, more, sync — one module each
├── konsist          architecture/code-rule tests
└── app              shell (Voyager tabs), AppContainer wiring, MainActivity

server/
├── selfhost/        the deployed host (ADR 0031): `akon-sync` (axum + tokio) over sync-server, every role in
│                    one SQLite file; admin tools (setup, invite, backup, restore, check); module.nix is
│                    `nixosModules.akon-sync`; its own Cargo workspace; README.md is the owner's runbook
└── cloudflare/      the documented alternative (ADR 0030): routing Worker + SQLite Durable Objects over
                     sync-server, private R2 daily copy; its own Cargo workspace, wasm32 only; not deployed

tests/fixtures/      synthetic data + analytics goldens (judges for crates/analytics)
scripts/             check.sh (all gates), release-android.sh (release APK; the sync server URL and key from
                     AKON_SYNC_SERVER_URL/KEY), sign-apk.sh (the only signer), ci-passed.sh (release reuses CI),
                     check-apk-classes.sh (release class guard: classes and members R8 must keep by
                     name, from apk-required-classes.txt and apk-required-onnxruntime.txt, which
                     onnxruntime-jni-names.sh generates; ADR 0032), material-symbols-font.sh
```

Sync so far (ADR 0029): `crates/sync` holds the phase-2 local rules, the phase-3 crypto and the
phase-4 wire format and transport seam; `crates/sync-server` and `server/cloudflare` (ADR 0030) are
the phase-4 server, and `server/selfhost` (ADR 0031) the self-hosted host the owner deploys first;
both are built and tested but never deployed by an agent. Phase 5a is the Android data
layer (`SyncRepository`, background sync, the keystore sealer); phase 5b is `:ui:feature:sync` (the
sync screens: onboarding, the recovery key page, devices, key operations, the error states), the
More row, the About notices and the Backup screen's automatic backups. Sync screens keep typed
secrets in view-model `TextFieldState`s and `CharArray`s, wiped after each call and when the
screen goes, never in `SavedStateHandle`, and block screenshots while a secret is shown.

One host at a time. Since ADR 0031 the owner self-hosts first (`server/selfhost` on a home server
behind Cloudflare Tunnel); the Worker is the documented alternative, and the AWS fallback of
ADR 0029 is not built. The sync rules never depend on the host: switching hosts is an adapter swap.
Registration is server configuration (`invite`, the default; `first-account`; `closed`), a typed
`RegistrationMode` parsed once at each host's configuration boundary; there is no open mode. The
owner's real hostname never appears in the repository (docs use `sync.example.com`; a script test
checks): the app gets its server only from `akon.syncServerUrl` and `akon.syncServerKey`. Schema v8 (UUIDs, HLC, outbox, sync tables) lands in
`crates/store` as a forward migration.

## Architecture rules

- Feature modules depend only on `:ui:core` and `:domain`; never on each other, `:data` or
  `:core:ffi`. They navigate through Route keys in `:ui:core`. Only `:data` imports
  `com.wineff.akonmoney.ffi.*`. Konsist enforces this.
- Screen pattern (Mihon): `XScreen` (stateful) + `XContent` (stateless, previewable) + `XViewModel`
  exposing `StateFlow<XState>`; one-shot events via a Channel; dialogs as a sealed state field;
  drafts and selections in `SavedStateHandle`.
- All money math (conversion, rounding, rebase, arithmetic expressions) lives in Rust. Kotlin only
  formats. Money is integer minor units end-to-end; each expense keeps its own currency and an exact
  main-currency amount; analytics read the main amount. Report records cross the FFI with money as
  `i64` `*_minor` fields, rounded once in Rust by `analytics::money` (half away from zero); ratios
  stay `f64`. Feature modules hold no `RoundingMode`, BigDecimal arithmetic or new money sums
  (Konsist).
- Errors: every failure the user can see is a variant of the closed Rust `ErrorCode` with the values
  its message needs; it crosses the FFI as `FfiError { code, detail }` and reaches Kotlin as
  `DomainError.code`. `detail` (the code's English text) leaves out amounts but may echo a CSV cell value
  (an unknown currency or rate source), so it is never logged or shown, and neither is the code's
  `toString()`; the debug log records only the code's name. Screens
  show errors only through `errorMessage(code)` in `:ui:core` (strings in its `strings.xml`), never
  `.message` (Konsist); the debug log records the code, not the text. Rust builds no user-facing
  sentences: analytics insights and scenario presets are codes with values too.
- Rust store functions drop the noun (`read::tags::most_used`); every write runs in a transaction.
- The `.so` aborts on any panic. Non-test code in `store`, `zone`, `analytics`, `receipt` and `ffi` must not
  index, slice, `panic!`, `unreachable!`, `todo!`, `unimplemented!`, `unwrap` or `expect`
  (clippy, through a `cfg_attr(not(test), ...)` block in each `lib.rs`); `store`, `zone`, `receipt` and
  `ffi` also use checked or saturating arithmetic (`arithmetic_side_effects`).
- Settings and other UI state persist as exact strings in the DB `app_state` table (keys like
  `akon-money.categories`, `akon-money:<name>:v1`), so backups carry them. With sync, every key
  syncs as its exact string, except the device-only `akon-money:home-last-page:v1`,
  `akon-money:history-last-page:v1` and `akon-money:dynamic-color:v1` (`docs/sync-app-state.md`).

Sync rules (ADR 0029; apply as soon as sync code lands):

- Server authority, restating guidelines §8 for end-to-end encryption: **the server is
  authoritative for order, identity, the device list, the key epoch, quotas and limits; clients are
  authoritative for content, validated by the same deterministic Rust rules on every device.** The
  server checks shape (auth, seq, size, epoch, format version), never meaning; never add a content
  rule to the server or a second copy of one in Kotlin.
- Keys and wraps never go in `app_state` or any other table: DK, the recovery key, the passphrase,
  the OPAQUE `export_key`, key wraps and device tokens stay out of the database, because `.db`
  backups carry all of it. DK, the device token and the sync identity (account id, device id) are
  sealed with AndroidKeyStore in a file under `noBackupFilesDir`, so a backup never clones a
  device's identity; every restore drops the candidate's `sync_*` tables, and a signed-in restore
  is a diff of logical rows, never a page copy.
- A local write is stamped above the entity's current winner (the per-entity HLC bump); privileged
  sync actions (revoking another device, rotation, passphrase change) need a fresh OPAQUE re-auth.
- Only the crypto crates ADR 0029 accepts (`opaque-ke` 4.x; RustCrypto `chacha20poly1305`,
  `argon2`, `hkdf` with `sha2`), each pinned to an exact version, checked with `cargo deny` and
  pinned by RFC known-answer vectors; no hand-rolled primitives. A new crypto crate needs an ADR.
  All crypto and sync rules live in Rust (`crates/sync`); Kotlin passes bytes and shows codes.
- Every synced write saves its op in the same transaction (the outbox). Merge is last writer wins
  per entity by HLC with the device id as the tiebreak. Sync-visible schema changes are additive;
  anything else raises the op `format_version`.
- `crates/sync` follows the same no-panic and checked-arithmetic clippy rules as `store` and `ffi`
  (it runs in the `.so` and in the Worker, where a panic aborts too).
- Sync tests: property-based convergence, RFC known-answer vectors, a malicious-server fake that
  drops, reorders and replays ops, and row-for-row migration tests (`docs/sync-protocol.md` §19).

## Hard constraints (user data on a real device)

1. **SQLite schema** is `SCHEMA_VERSION = 8` (v6 = `app_state`; v7 = multi-currency columns +
   `exchange_rates`; v8 = entity UUIDs on `expenses` and `tags`, the `sync_*` tables and the capture
   triggers, which record nothing until a `sync_account` row exists). Only ever ADD forward,
   idempotent migrations in `crates/store/src/db.rs`; never edit or reorder applied ones. Backups
   from v5/v6/v7 must keep restoring. Each step runs in
   one transaction with its own `user_version` bump, and `db::open` first copies an older database
   to `<db>.pre-v<old version>.bak` (newest copy only; no copy, no migration).
2. **app_state keys and value formats** must stay byte-compatible (the old app wrote some of them;
   the naming is historically inconsistent — `akon-money.foo` vs `akon-money:foo:v1` — do not "clean
   it up"; renaming a key silently wipes saved state).
3. **App identity**: applicationId `com.wineff.akonmoney`, release key `CN=akon-money` (SHA-256
   `63ffb080…`). Debug/preview builds use the `.next` suffix and the debug key. Never commit
   `apps/android/keystore.properties` or `*.keystore` (gitignored).

## Code rules

- No explanatory comments in Kotlin; the only allowed comment is the two-line Mihon attribution
  header on files adapted from Mihon. No magic numbers (named constants / `*Constants` objects). UI
  strings in `strings.xml`, test tags in `TestTags`. No wildcard imports. American English.
- Dependencies only via `apps/android/gradle/libs.versions.toml`: newest stable released ≥ 7 days
  earlier, no JitPack.
- Tests first: a new test must be seen failing for the right reason before the fix. Never delete,
  skip or loosen existing tests to make code pass.
- Commits: conventional style (`chore(...)`, `test:`, `docs:`), one logical change each, docs in
  their own commit. No attribution lines. Do not push unless asked.

## Engineering guidelines

Also follow [`docs/engineering-guidelines.md`](docs/engineering-guidelines.md) (the owner's
stack-agnostic rules) and run its section 17 checklist before calling a task done. This file wins
where they differ: e.g. no comments at all in Kotlin (not even KDoc), the schema and app_state
constraints above, and §8 ("the server is authoritative"), which the sync rules above restate for
end-to-end encryption.

## Build, test, verify

Run everything inside the Nix devshell (`nix develop`, or direnv).

```sh
scripts/check.sh                             # fmt, clippy, tests, cargo-deny, script tests, gradle verify
cargo fmt --all                              # format Rust (rustfmt.toml: max_width 120, small heuristics Max)
cargo test --workspace                       # Rust: store, analytics, ffi, fixtures
cargo clippy --workspace --all-targets       # must be warning-free; rules in Cargo.toml + clippy.toml
cargo deny check advisories licenses         # Rust advisories and licenses (deny.toml)
crates/ffi/jvm-smoke/run.sh                  # UniFFI bindings on the host JVM (local only)
cargo test -p sync-server                    # the §19.3 server contract suite (in memory and SQLite)
(cd server/cloudflare && worker-build --release)   # the Worker bundle; local run and deploy: server/cloudflare/README.md
cargo test --manifest-path server/selfhost/Cargo.toml   # the self-hosted server: options, admin tools, backups, crash, IP trust
scripts/tests/selfhost-contract.sh           # the clock-free §19.3 suite against a real `akon-sync serve` over HTTP
nix build .#akon-sync                        # the self-hosted server package (nixosModules.akon-sync uses it)

cd apps/android
./gradlew verify                             # ktlint, detekt, Konsist, unit + Roborazzi tests, lint
./gradlew :app:assembleDebug                 # x86_64 by default (gradle.properties akon.abis)
./gradlew :core:ffi:connectedDebugAndroidTest :data:connectedDebugAndroidTest :app:connectedDebugAndroidTest
./gradlew -Pakon.abis=arm64-v8a :app:assemblePreview   # release-optimized .next build for the phone

scripts/release-android.sh 0.4.1             # runs scripts/check.sh, unsigned arm64 build, scripts/sign-apk.sh → dist/ + tag v0.4.1 (refuses the debug key; --skip-checks, --no-tag, --unsigned)
scripts/sign-apk.sh UNSIGNED.apk OUT.apk     # zipalign + apksigner with apps/android/keystore.properties, then verify the release certificate
cargo run -p fixtures                        # regenerate tests/fixtures/synthetic-* (byte-reproducible)
```

`scripts/check.sh` runs `cargo fmt --all --check` (fails on any unformatted code), clippy,
the Rust tests, cargo-deny, the same fmt, clippy (`wasm32-unknown-unknown`) and cargo-deny checks on
the Worker's own workspace (`server/cloudflare`), fmt, clippy, tests and cargo-deny on the
self-hosted server's workspace (`server/selfhost`), `scripts/tests/*.sh` (among them the contract
suite against the real `akon-sync` over HTTP and the hostname guard) and `./gradlew verify` under
`flock /tmp/akon-gradle.lock` (override with `AKON_GRADLE_LOCK`). `cargo deny` fetches the advisory
database over the network, so `scripts/check.sh` fails offline; an offline release needs
`scripts/release-android.sh X.Y.Z --skip-checks` (it prints a warning and still tags). Gradle checks
every dependency against `apps/android/gradle/verification-metadata.xml`; after a dependency change,
regenerate it from an empty Gradle cache, the way CI resolves (a warm cache skips some BOM and
parent POM files and CI then fails):
`GRADLE_USER_HOME=$(mktemp -d) ./gradlew --write-verification-metadata sha256 help verify :app:assembleDebug :app:assembleRelease`
and review the diff.

Robolectric runs offline (ADR 0027): the root `build.gradle.kts` resolves
`org.robolectric:android-all-instrumented` (version `robolectric-android-all` in
`libs.versions.toml`, for `@Config(sdk = [35])`) through Gradle, so it is verified and cached, and
gives every Android test task `robolectric.offline=true` and `robolectric.dependency.dir`. A test on
another SDK level, or a Robolectric upgrade, needs the matching version from that release's
`DefaultSdkProvider` and a regenerated `verification-metadata.xml`.

Emulator helpers from the devshell: `avd-create`, `emu-start`, `emu-view`. Disk on the dev machine
is tight: build only the ABIs you need and delete scratch outputs.

## CI

`.github/workflows/ci.yml` (ADR 0023) runs `scripts/check.sh` in `nix develop .#release` on every
push to `main` and every pull request (never `pull_request_target`), with a read-only token, no
environment and no secrets. It restores the Nix store (`nix-community/cache-nix-action`), Gradle and
Cargo caches and saves them only on a push to `main`, because a tag run can restore only caches from
its own ref or `main`. The release `build` job restores the same caches and never saves; the `sign`
job has no cache step. `scripts/tests/ci-workflow.sh` and `scripts/tests/release-workflow.sh` check
this; keep the restore steps identical in both workflows. After a suspected dependency compromise,
run `gh cache delete --all` before the next tag (restored build outputs and the Nix store are used
as they are).

## Releases

Built by GitHub Actions on a version tag (`.github/workflows/release.yml`, ADR 0022). Versions continue the old app's 0.3.x line; versionCode = major·10⁶ + minor·10³ +
patch (0.4.1 = 4001), so a release installs over the previous one with the same key. 0.4.1 is the
first Kotlin release (0.4.0 was never shipped). Each new report or feature ships as the next minor
(Momentum 0.5.0, Impulse 0.6.0, Scenarios 0.7.0); fixes ship as patches (0.5.1).

1. Commit everything on `main`.
2. The owner pushes `main`, waits for its CI run to pass (green check), then tags and pushes the tag:
   `git tag -a vX.Y.Z -m "akon-money X.Y.Z"` and `git push origin vX.Y.Z`. Pushing both together
   (`git push origin main vX.Y.Z`) also works, but the release then runs `scripts/check.sh` itself
   (ADR 0028). Agents never push or create release tags.
3. The workflow has two jobs on separate runners. `build` has no secrets (no environment,
   `contents: read`, `actions: read`): `scripts/ci-passed.sh` (ADR 0028) looks for a `ci.yml` push run
   on `main` for the tagged commit (never waiting; failed or timed out fails the release),
   then it runs `scripts/release-android.sh X.Y.Z --no-tag --unsigned` in `nix develop .#release`
   (with the repository variables `AKON_SYNC_SERVER_URL` and `AKON_SYNC_SERVER_KEY`, public values,
   passed to Gradle as `akon.syncServerUrl` and `akon.syncServerKey`; unset, sync is not available)
   (`scripts/check.sh`, skipped with `--skip-checks` only when that run already passed; then the
   unsigned build) and uploads only the unsigned APK as the artifact `unsigned-apk` for 1 day (it is
   not secret). `sign` (environment
   `release`, which needs the owner's approval) runs no build code: it downloads the artifact, builds
   the `.#sign` devshell before the key exists, writes the key, signs and verifies with
   `scripts/sign-apk.sh` in `nix develop .#sign` (only the release key is accepted), removes
   the key, then publishes a GitHub release with the APK and its `.sha256`. The signing key lives
   only in the `release` environment's secrets and is on disk only in the sign job. Allowed actions:
   `actions/checkout`, `cachix/install-nix-action`, `actions/upload-artifact`,
   `actions/download-artifact`, `actions/cache/restore`, `actions/cache/save`,
   `nix-community/cache-nix-action/restore` and `nix-community/cache-nix-action/save`, each pinned
   to a full commit SHA; the repository's Actions allowlist gives each subdirectory action its own
   entry, e.g. `actions/cache/restore@55cc8345863c7cc4c66a329aec7e433d2d1c52a9`.

A local `scripts/release-android.sh X.Y.Z` runs the same path: it builds unsigned, signs through
`scripts/sign-apk.sh` with `apps/android/keystore.properties`, writes `dist/` and tags HEAD (refuses
a dirty tree, an existing tag or a missing keystore; `--no-tag` for a dry build). `--unsigned` stops
after `dist/akon-money-X.Y.Z-android-arm64-unsigned.apk`, needs no keystore and never tags.
`scripts/sign-apk.sh` is the only place a release is signed. The release build never sees the key;
locally Gradle still loads `keystore.properties` while `check.sh` runs; in CI the key is only ever on
the sign runner.

Before installing over the old Tauri app, export a `.db` backup from it and restore it afterwards.
