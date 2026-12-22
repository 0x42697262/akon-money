# 0007. Synthetic, byte-reproducible fixtures only (D-24)

- Status: accepted
- Recorded from: `9e0622f`, `6f5d4e5`, `60aa564` (2026-11-14 to 2026-11-15), `tests/fixtures/README.md`

## Context

The Rust port of the analytics engines needed realistic data to compare against the TypeScript
engines, and the store needed old-schema databases for restore and upgrade tests.

## Decision

- D-24: test data is synthetic only, never real user data (cited in `tests/fixtures/README.md`).
- `crates/fixtures` generates every fixture except the frozen goldens deterministically
  (`cargo run -p fixtures`): databases at schema v5, v6 and v7 plus JSON exports. Generated files
  are never edited by hand.
- `crates/fixtures/tests/committed.rs` checks the committed files against a fresh generation.
- The TypeScript engine outputs were frozen as goldens before the TypeScript app was removed
  (`6f5d4e5`, `e03f012`); they change only for an intended engine change, by hand, with a review.

## Consequences

- Fixtures can be shared, committed and loaded by instrumented tests (for example `BackupFlowTest`,
  `DataLayerTest`) without privacy risk.
- The dataset must keep covering the shapes real devices hold (all three `spent_at` formats, UTC
  dates that differ from the Manila date, transfers); the shape list lives in
  `tests/fixtures/README.md`.
