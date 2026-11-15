# AGENTS.md — akon-money

Guidance for coding agents (and new contributors) working in this repo.

## What this is

A **local-only, PHP-currency (₱) Android expense tracker** built with Tauri 2 +
Vue 3 + Quasar on the frontend and Rust + SQLite (rusqlite, bundled) on the
backend. There is no server, no sync, no auth — all data lives in one SQLite
file on the device. The app is in daily use on the owner's phone: **existing
on-device data must always survive your changes** (see Hard constraints).

## Architecture

The codebase is organized **CQRS-style** on both sides of the IPC boundary.

### Rust workspace

```
crates/store/            persistence + domain logic (fully unit-testable, no GUI deps)
├── db.rs                schema, sequential idempotent migrations (user_version), seed tags
├── error.rs             StoreError (thiserror): Validation | NotFound | Db
├── models/write.rs      command inputs:  NewExpense, NewTag
├── models/read.rs       query outputs:   ExpenseRecord, Tag, Page, ExpenseQuery, DbStats, Csv*, AppStateEntry
├── write/               mutations — take &mut Connection, run in a Transaction
│   ├── expenses.rs      create/update/delete (+ validation: amount≠0, note ≤ 64 chars)
│   ├── tags.rs          create/update/delete via NewTag (optional id = custom-id/renumber)
│   ├── app_state.rs     put (upsert one localStorage mirror row)
│   ├── csv_import.rs    parser + import_rows (all-or-nothing, one transaction)
│   └── backup.rs        restore_from_file (validate, migrate, backup-API copy)
└── read/                queries — take &Connection, never mutate
    ├── expenses.rs      get / list (paged, clamp 200) / all
    ├── tags.rs          list / most_used / for_expense / get
    ├── app_state.rs     list / get (localStorage mirror rows)
    ├── csv_export.rs    column-configurable CSV, csv_bytes (BOM-prefixed)
    └── backup.rs        db stats, import-file validation, snapshot_to_file

crates/fixtures/         dev tool: deterministic synthetic dataset → tests/fixtures/ (DBs v5/v6, JSON)

src-tauri/               the Tauri shell
├── lib.rs               module decls + run() (plugins, setup, invoke_handler)
├── state.rs             AppState { db_path, conn: Mutex<Connection>, log: DebugLog }
├── error.rs             AppError — serde-tagged {kind, message}, what every command rejects with
├── logging.rs           DebugLog: opt-in trace file; traced()/traced_detail() wrap every command
├── commands/            write side: expenses, tags, backup (imports/exports), log
└── queries/             read side:  expenses, tags, backup (stats/previews/validation), log
```

Conventions:
- Store functions drop the noun (module carries it: `read::tags::most_used`);
  Tauri command names spell it out (`most_used_tags`).
- Every command returns `Result<T, AppError>`; `From<StoreError>` + `?` — never
  `.map_err(|e| e.to_string())`.
- Commands are synchronous; everything serializes on the one
  `Mutex<Connection>`. Restore and snapshot live in `store::write::backup` /
  `store::read::backup` (validate → migrate candidate → SQLite backup copy);
  the Tauri layer only owns file placement (temp paths, content URIs).
- Tracing args are **lazy closures** (`|| format!(...)`) so they cost nothing
  when debug logging is off.

### Frontend (src/)

```
src/
├── lib/                 pure modules — no Vue state
│   ├── api.ts           typed invoke() wrappers (snake_case fields = serde structs)
│   ├── app-state.ts     writeStoredItem / mirrorAllToAppState: localStorage → DB app_state mirror
│   ├── errors.ts        AppError type + errorMessage(e) — use for EVERY caught IPC error
│   ├── format.ts        money/pct/dates/bytes + pesoToMinor/minorToInput — never re-implement in pages
│   ├── stats.ts         numeric + calendar primitives (leaf module)
│   ├── analytics.ts     Dashboard/Insight engine (analyze()) — imports stats only
│   ├── extended-metrics.ts  Metrics engine (extendedMetrics()) — imports stats + analytics
│   ├── chart-options.ts shared Chart.js option objects + hoverPointer/heatStyle
│   └── __tests__/       vitest (node env, pure engines only)
├── stores/              Pinia SETUP stores (closure state keeps in-flight promises non-reactive)
│   ├── expenses.ts      SWR full-history cache (localStorage akon-money:expenses:v2, 60s fresh, dedupe)
│   ├── history-filter.ts    History filters/scroll/drill state (survives route changes)
│   ├── categories.ts    user-managed tag categories
│   └── settings.ts      boolean prefs ("1"/"0" storage format — historical, keep it)
├── composables/         useLocalStorageRef (persisted ref; JSON or custom codec), useConfirmDelete
├── components/          ExpenseItem, TagPicker (tag ids), ChipPicker (generic strings),
│                        FilterBar (tap-to-filter bar chart), StatRow, RankRow, DateRangeField, ...
└── pages/
    ├── Dashboard.vue / History.vue / HistoryMonth.vue / AddExpense.vue / Tags.vue /
    │   Settings.vue / SmartInsights.vue
    ├── metrics/         MetricsPage.vue shell + one component per tab (8, incl. Compare)
    └── insight/         InsightPage.vue shell + one component per kind (9) + TxnListCard
```

Conventions:
- Shell pages own route parsing, the single engine pass, and persisted options;
  tab/section components receive `report`/`clipped` via props (`toRef(props, "report")`)
  and page-persisted state via `defineModel`.
- Money is **integer minor units** end-to-end; `amount_display` is rendered by
  the backend. Each expense keeps its own currency and an exact main-currency
  amount computed by `store::expression::convert`; analytics read the main amount.
  Main currency = `app_state` key `akon-money:main-currency:v1` (default PHP). Frontend major-unit math goes through `format.amountOf`.
- localStorage persistence goes through `useLocalStorageRef` (or `writeStoredItem`
  for one-off writes) — don't hand-roll load/watch pairs or call `setItem`
  directly. Both mirror every `akon-money*` key except the expense cache into
  the DB `app_state` table (exact string), so backups carry them; `main.ts`
  copies all keys once at start. localStorage stays the source of truth.

## Hard constraints (user data on a real device)

1. **SQLite schema**: currently `SCHEMA_VERSION = 7` (v6 = `app_state`; v7 = multi-currency: `main_amount_minor`, `main_currency_code`, `exchange_rate`, `rate_source`, `rate_date`, table `exchange_rates`). Only ever ADD forward,
   idempotent migrations in `crates/store/src/db.rs`; never edit or reorder
   applied ones.
2. **localStorage keys** (and their on-disk formats) must stay byte-compatible.
   The naming is historically inconsistent (`akon-money.foo` vs
   `akon-money:foo:v1`) — do not "clean it up"; renaming a key silently wipes
   the user's saved state.
3. **Route paths** (`/metrics/:kind`, `/insight/:kind`, `/history/:month`, …)
   feed `App.vue`'s `isForm` (hides the tab bar) and `routeViewKey` (keeps
   /metrics mounted across kinds). Don't change path shapes casually.

## Build, test, verify

```sh
# Rust (works in the nix devshell; direnv loads it)
cargo test --workspace   # 174 tests
cargo check --workspace             # includes src-tauri (needs the webkit devshell)

# Frontend
pnpm test        # vitest, 163 tests (engines, stores, composables, analytics goldens)
pnpm build       # vue-tsc on app code (no Node types) + on tests (tsconfig.test.json) + vite build
pnpm tauri dev   # desktop smoke test
pnpm tauri android dev   # Android (user usually runs this; emulator via flake's emu-start/emu-view)

# Kotlin app (apps/android; run inside `nix develop`)
cd apps/android && ./gradlew verify            # spotless/ktlint, detekt (MagicNumber), Konsist rules, unit tests, lint
cd apps/android && ./gradlew :core:ffi:connectedDebugAndroidTest   # Rust core on the emulator
crates/ffi/jvm-smoke/run.sh                    # UniFFI bindings on the host JVM (local only)

# Fixtures (synthetic data only; see tests/fixtures/README.md)
cargo run -p fixtures   # regenerate tests/fixtures/synthetic-* (byte-reproducible)
pnpm goldens            # regenerate tests/fixtures/goldens/ — only for an intended engine change
```

Every change should leave all four green. Engines (`analytics`,
`extended-metrics`, `stats`) are pure — test math there, not in components.

Greppable gates that should stay empty:
- `grep -rn "Result<.*, String>" src-tauri/src/` (commands use AppError; only logging tests may match)
- `grep -rn "String(e)\|String(err)" src/pages src/components` (use `errorMessage`)
- `grep -rn "ledger_core\|opener" src src-tauri crates` (deleted crate/plugin)

## Releases / CI

GitLab CI + semantic-release (`.releaserc.json`): conventional commits drive
versioning (`fix:` = patch, `feat:` = minor; `refactor:`/`chore:` = no
release). The release build produces an Android arm64 APK via
`scripts/release-build.sh`. The workspace has ONE root `Cargo.lock`
(`src-tauri/Cargo.lock` must not come back).
