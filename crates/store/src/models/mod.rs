//! Data shapes exchanged with the UI (serde-serialized across Tauri), split
//! CQRS-style: [`write`] holds command inputs, [`read`] holds query outputs.
//!
//! Both sides are re-exported here so callers can keep the short
//! `models::Tag` / `models::NewExpense` paths.

pub mod read;
pub mod write;

pub use read::*;
pub use write::*;

/// The only currency this MVP supports (PHP).
pub const CURRENCY_EXPONENT: u32 = 2;
pub const CURRENCY_SYMBOL: &str = "₱";
pub const APP_STATE_ROW_VERSION: i64 = 1;
pub const DEFAULT_TAG_COLOR: &str = "#2B6FF0";
pub const DEFAULT_TAG_CATEGORY: &str = "Custom";
