# Test fixtures

Synthetic data only (no real user data; D-24, see `docs/adr/0007-synthetic-fixtures-only.md`).
Everything here is generated and byte-reproducible; never edit these files by hand.

## Files

| File | What | Made by |
|---|---|---|
| `synthetic-v7.db` | Current-schema database: 2,169 expenses (2024-11-01 → 2026-11-14 local), 41 tags (seed + custom `Coffee` id 102), 6 `app_state` rows | `cargo run -p fixtures` |
| `synthetic-v6.db` | Same data at schema v6 (no multi-currency columns, no `exchange_rates`), for restore/upgrade tests | same |
| `synthetic-v5.db` | Same data at schema v5 (no `app_state`), for restore/upgrade tests | same |
| `synthetic-expenses.json` | `ExpenseRecord[]` exactly as the app loads them (`list_expenses`, sort oldest, all pages), one record per line | same |
| `synthetic-tags.json` | `Tag[]` as `list_tags` returns them | same |
| `goldens/*.json` | Outputs of the original TypeScript analytics engines over `synthetic-expenses.json` (frozen; the TS app was removed) | generated before e03f012 |

## What the dataset contains on purpose

- All three `spent_at` formats the app has written: UTC `…Z` with milliseconds (UI), `+08:00`
  offsets, and bare `YYYY-MM-DD` dates (CSV import).
- UTC timestamps whose UTC date differs from the Manila date (early mornings, midnight bills).
- Centavo amounts, untagged expenses, multi-tag expenses, transfer tags, and transfer tags mixed
  with spending tags.
- Monthly bills, weekly groceries with growth, a growing coffee habit, summer electricity, December
  spikes, three large gadget purchases, and two vacation gaps.

The rules live in `crates/fixtures/src/dataset.rs`; `crates/fixtures/tests/committed.rs` checks the
committed files against a fresh generation, checks every shape above is present, and checks this
README lists every committed file.

## Goldens

- Run in time zone `Asia/Manila` (the test sets `TZ` itself and asserts the offset).
- The engines read no clock; "now" is the latest expense, so outputs depend only on the data.
- Non-finite numbers are written as the strings `"Infinity"`, `"-Infinity"`, `"NaN"`.
- `extended-trailing`, `extended-linear` keep only `projection`, `scenarios`, `insights`;
  `extended-impulse-food-500` keeps only `impulse`, `insights`. Every other golden is the full
  return value.
- `crates/analytics/tests/goldens.rs` compares the Rust engines against these files. They are
  frozen reference outputs; change them only for an intended engine change, by hand, with a review.

## Regenerate

```sh
cargo run -p fixtures   # databases + JSON
```
