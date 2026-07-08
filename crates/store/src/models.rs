//! Shared data shapes exchanged with the UI (serde-serialized across Tauri).

use serde::{Deserialize, Serialize};

/// The only currency this MVP supports.
pub const CURRENCY_CODE: &str = "PHP";
pub const CURRENCY_NUMERIC: u16 = 608; // ISO 4217 numeric for PHP
pub const CURRENCY_EXPONENT: u32 = 2;
pub const CURRENCY_SYMBOL: &str = "₱";

/// A tag, as shown in the UI.
#[derive(Debug, Clone, Serialize)]
pub struct Tag {
    pub id: i64,
    pub name: String,
    pub color: String,
    pub category: String,
    /// When true this tag marks a transfer (e.g. Savings) — money moved to
    /// yourself, not consumed — so tagged transactions are excluded from
    /// spending metrics.
    pub is_transfer: bool,
}

/// Input for creating/editing an expense (from the UI).
#[derive(Debug, Clone, Deserialize)]
pub struct NewExpense {
    pub amount_minor: u64,
    #[serde(default)]
    pub notes: String,
    /// RFC 3339 timestamp, e.g. "2026-07-07T12:00:00+08:00".
    pub spent_at: String,
    #[serde(default)]
    pub tag_ids: Vec<i64>,
}

/// A stored expense plus its tags and a rendered peso string, for the UI.
#[derive(Debug, Clone, Serialize)]
pub struct ExpenseRecord {
    pub id: i64,
    pub amount_minor: u64,
    pub currency_code: String,
    pub currency_exponent: u32,
    pub notes: String,
    pub spent_at: String,
    pub created_at: String,
    pub updated_at: String,
    pub tags: Vec<Tag>,
    /// e.g. "₱123.45" — rendered server-side so every surface agrees.
    pub amount_display: String,
}

/// Sort order for the history list.
#[derive(Debug, Clone, Copy, Deserialize)]
#[serde(rename_all = "snake_case")]
pub enum Sort {
    Newest,
    Oldest,
    HighestAmount,
    LowestAmount,
}

/// Query for the history list: search, filters, sort, pagination.
#[derive(Debug, Clone, Deserialize)]
pub struct ExpenseQuery {
    #[serde(default)]
    pub search: Option<String>,
    #[serde(default)]
    pub tag_ids: Vec<i64>,
    #[serde(default)]
    pub from: Option<String>,
    #[serde(default)]
    pub to: Option<String>,
    pub sort: Sort,
    pub page: u32,
    pub page_size: u32,
}

/// A page of results plus the total count (for pagination controls).
#[derive(Debug, Clone, Serialize)]
pub struct Page<T> {
    pub items: Vec<T>,
    pub total: u32,
    pub page: u32,
    pub page_size: u32,
}
