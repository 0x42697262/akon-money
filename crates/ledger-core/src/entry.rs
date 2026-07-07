//! `LedgerEntry` and the hash-chain primitive.
//!
//! TODO(you):
//!   * `LedgerEntry` fields:
//!       - entry_id: Uuid  (v7, client-generated — this IS the idempotency key)
//!       - device_id
//!       - seq: i64
//!       - prev_hash, hash
//!       - a canonically-serialized payload (the Expense)
//!       - timestamp
//!   * a **canonical** serialization: fixed field order, no floats, identical
//!     bytes on every machine. This byte string is what you hash — if it isn't
//!     stable, verification breaks across devices.
//!   * hash = SHA-256( seq ‖ entry_id ‖ timestamp ‖ payload ‖ prev_hash ).
//!   * the genesis entry uses an all-zero `prev_hash`.
//!
//! Test: flipping any single byte of any hashed field must change `hash`.
