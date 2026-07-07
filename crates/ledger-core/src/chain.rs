//! Chain verification and append — the OCC and idempotency primitives.
//!
//! TODO(you):
//!   * `verify_chain(entries) -> Result<(), ChainError>`:
//!       recompute each entry's hash, check every prev_hash links to the prior
//!       entry's hash. This must catch BOTH tampering (a changed field) and
//!       reordering (entries swapped).
//!   * `Chain::append(expected_seq, entry_id, ..)`:
//!       - reject a wrong `expected_seq`  → OCC conflict
//!       - reject a duplicate `entry_id`  → idempotency (a no-op re-submit)
//!
//! These two checks are the heart of the sync protocol: in M3 they become the
//! Postgres `UNIQUE(user_id, seq)` and `UNIQUE(entry_id)` constraints, so the
//! server enforces exactly what this pure code does.
//!
//! Tests to write first: a tamper flip fails verify_chain; a reorder fails it;
//! a duplicate entry_id append is rejected; a wrong expected_seq is rejected.
