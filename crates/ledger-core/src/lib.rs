//! ledger-core — the pure expense/money domain.
//!
//! No I/O here: validation is deterministic and unit-testable. The Tauri app
//! reuses `Expense` (integer money, currency + note + tag validation) when
//! creating and editing transactions.

pub mod error;
pub mod expense;
pub mod iso4217;
