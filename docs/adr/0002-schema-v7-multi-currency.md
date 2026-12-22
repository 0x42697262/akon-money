# 0002. Schema v7: multi-currency with an exact main-currency amount

- Status: accepted
- Recorded from: `446d1e9`, `d69b568`, `60aa564`, `a3fed19` (2026-11-15)

## Context

Up to schema v6 every expense had one amount (`amount_minor`, `currency_code`,
`currency_exponent`, with `currency_code` defaulting to PHP). Schema v7 (`d69b568`) added
multi-currency entry during the Kotlin rewrite. Reason for the exact shape chosen: not recorded
beyond what the code and `AGENTS.md` state.

## Decision

- Money is integer minor units end to end; never floats (`crates/store/src/db.rs` module doc).
- `MIGRATION_V7` (`crates/store/src/db.rs`) adds to `expenses`: `main_amount_minor`,
  `main_currency_code`, `exchange_rate` (TEXT), `rate_source` (TEXT) and `rate_date` (TEXT), and
  backfills existing rows as same-currency (`main_amount_minor = amount_minor`,
  `exchange_rate = '1'`, `rate_source = 'same'`).
- Each expense keeps its own currency and an exact main-currency amount; analytics read the main
  amount (`AGENTS.md`).
- `rate_source` is one of `same`, `ecb`, `ecb_provisional`, `manual`
  (`crates/store/src/models/write.rs`, `RateSource`).
- A new `exchange_rates` table caches rates, keyed by `(from_code, to_code, rate_date)`.
- The currency table and the arithmetic evaluator live in Rust (`crates/store/src/currency.rs`,
  `crates/store/src/expression.rs`).
- Migrations only ever move forward: never edit or reorder an applied one, only add new ones
  (`AGENTS.md`, "Hard constraints" 1).

## Consequences

- Changing the main currency rebases every stored main amount (Currency settings show the switch
  progress, `0311fd1`).
- Fixtures exist at v5, v6 and v7 (`tests/fixtures/`), and restores of v5 and v6 backups must keep
  working.
- A database whose `user_version` is newer than `SCHEMA_VERSION` is refused
  (`crates/store/src/db.rs`, `migrate`), so an older app cannot open or restore a newer database.
  See `docs/rollback.md`.
