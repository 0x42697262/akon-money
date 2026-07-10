//! Command-side (write) models: inputs deserialized from the UI.

use serde::Deserialize;

/// Input for creating/editing an expense.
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

/// Input for creating/editing a tag.
///
/// On create, `id: Some(n)` requests a specific id (seed-style tags use stable
/// low ids); `None` lets SQLite assign one. On update, `Some(n)` renumbers the
/// tag to `n` (expense links follow); `None` keeps the current id.
#[derive(Debug, Clone, Deserialize)]
pub struct NewTag {
    #[serde(default)]
    pub id: Option<i64>,
    pub name: String,
    pub color: String,
    pub category: String,
    #[serde(default)]
    pub is_transfer: bool,
}
