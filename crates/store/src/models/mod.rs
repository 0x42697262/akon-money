//! Data shapes the `ffi` crate exchanges with the app, split
//! CQRS-style: [`write`] holds command inputs, [`read`] holds query outputs.
//!
//! Both sides are re-exported here so callers can keep the short
//! `models::Tag` / `models::NewExpense` paths.

pub mod read;
pub mod write;

pub use read::*;
pub use write::*;

/// Exponent used when a stored currency code is unknown and for CSV rows without a currency.
pub const CURRENCY_EXPONENT: u32 = 2;
/// Symbol used when a stored currency code is unknown.
pub const CURRENCY_SYMBOL: &str = "₱";
pub const APP_STATE_ROW_VERSION: i64 = 1;
pub const DEFAULT_TAG_COLOR: &str = "#2B6FF0";
pub const DEFAULT_TAG_CATEGORY: &str = "Custom";
