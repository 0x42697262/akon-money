# Test fixtures

Synthetic data only (no real user data; D-24, see `docs/adr/0007-synthetic-fixtures-only.md`).
Everything here is generated and byte-reproducible; never edit these files by hand. The generator
replaces a database only when its logical content (schema, `user_version` and rows) changes, so the
older-schema files keep the bytes they had when their schema was current.

## Files

| File | What | Made by |
|---|---|---|
| `synthetic-v8.db` | Current-schema database: 2,169 expenses (2024-11-01 → 2026-11-14 local), 41 tags (seed + custom `Coffee` id 102), 6 `app_state` rows; entity UUIDs from a seeded generator (fixtures only), empty `sync_*` tables | `cargo run -p fixtures` |
| `synthetic-v7.db` | Same data at schema v7 (no entity UUIDs, no `sync_*` tables), for restore/upgrade tests | same |
| `synthetic-v6.db` | Same data at schema v6 (no multi-currency columns, no `exchange_rates`), for restore/upgrade tests | same |
| `synthetic-v5.db` | Same data at schema v5 (no `app_state`), for restore/upgrade tests | same |
| `synthetic-expenses.json` | `ExpenseRecord[]` exactly as the app loads them (`list_expenses`, sort oldest, all pages), one record per line | same |
| `synthetic-tags.json` | `Tag[]` as `list_tags` returns them | same |
| `sync/vectors.json` | Frozen sync crypto vectors (`docs/sync-protocol.md` §19.2): every key label, `W_p` and `W_r`, the recovery key form and checksum, an envelope, the payload JSON of each kind, the snapshot chunk AAD and Argon2id at the protocol's parameters; checked against Python's `hmac`/`hashlib` when made | generated once with `AKON_WRITE_SYNC_VECTORS=1 cargo test -p sync --test vectors` (frozen; the test never overwrites it) |
| `goldens/*.json` | Outputs of the original TypeScript analytics engines over `synthetic-expenses.json` (frozen; the TS app was removed) | generated before e03f012 |
| `goldens/pending-rebase/` | `input.json` (six expenses and a main currency setting) and `analyze.json`, the pending-rebase count and the two baseline sums computed by hand (`docs/sync-protocol.md` §7.5, §19.1 C10) | written by hand in sync phase 5a |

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
- Money fields are compared exactly: the engine's integer minor value must equal the golden's
  decimal value rounded half away from zero at exponent 2 (`analytics::money`). Ratios keep a
  1e-9 relative check.

### Changes since the TypeScript originals

When the engines moved to exact integer sums (owner decision, `feat/money-in-rust`), 6 values that
held float artifacts changed; every other byte is the original.
`crates/analytics/tests/golden_changes.rs` compares each golden with commit `c6f357c` and allows
only these changes.

| File | Path | Old | New | Reason |
|---|---|---|---|---|
| `analyze-all` | `daily[34].avg_per_tx` (2024-12-06) | 570.8449999999999 | 570.845 | exact half: 342507 / 6 = 57084.5 minor → 57085 |
| `analyze-all` | `daily[182].avg_per_tx` (2025-05-09) | 81.41499999999999 | 81.415 | exact half: 16283 / 2 = 8141.5 → 8142 |
| `analyze-all` | `dailyPoints[603].avg30` (2026-06-27) | 2940.2549999999997 | 2940.255 | exact half: 8820765 / 30 = 294025.5 → 294026 |
| `analyze-all` | `dailyPoints[696].avg30` (2026-09-28) | 1586.8349999999998 | 1586.835 | exact half: 4760505 / 30 = 158683.5 → 158684 |
| `analyze-2025` | `daily[122].avg_per_tx` (2025-05-09) | 81.41499999999999 | 81.415 | exact half, as above |
| `analyze-last-90-days` | `dailyPoints[42].avg30` (2026-09-28) | 1586.8349999999998 | 1586.835 | exact half, as above |

Each golden now holds the exact average, and the one rounding rule rounds it away from zero.
Growth rows are ordered by their exact growth, so "Subscriptions" and "Savings" (both exactly
−100/13 %) keep the original order: input order, the order their tag first appears.

## Regenerate

```sh
cargo run -p fixtures   # databases + JSON
```
