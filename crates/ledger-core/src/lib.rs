//! ledger-core — pure domain logic for akon-money's tamper-evident ledger.
//!
//! No I/O lives here. The *same* validation and hashing run in the Axum backend
//! (M3) and inside the Tauri app (M4), so the rules can't drift between server
//! and client. Everything is deterministic and unit-testable.
//!
//! Build order (strict TDD — write the failing test first, then the code):
//!   1. `error`   — the ValidationError / ChainError types
//!   2. `expense` — the Expense value type + smart constructor (validation)
//!   3. `entry`   — LedgerEntry + canonical serialization + SHA-256 hashing
//!   4. `chain`   — verify_chain + Chain::append (OCC + idempotency)
//!
//! Each module file below carries a per-file TODO(you) with the exact rules.
//! Nothing here is implemented yet — that's your part.

pub mod error;
pub mod expense;
pub mod iso4217;
pub mod entry;
pub mod chain;
