//! Command-side (write) models: inputs deserialized from the UI.

use serde::Deserialize;

/// Input for creating/editing an expense.
#[derive(Debug, Clone, Default, Deserialize)]
pub struct NewExpense {
    pub amount_minor: u64,
    #[serde(default)]
    pub notes: String,
    /// RFC 3339 timestamp, e.g. "2026-07-07T12:00:00+08:00".
    pub spent_at: String,
    #[serde(default)]
    pub tag_ids: Vec<i64>,
    #[serde(default)]
    pub currency_code: Option<String>,
    #[serde(default)]
    pub rate: Option<RateInput>,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Deserialize, serde::Serialize)]
#[serde(rename_all = "snake_case")]
pub enum RateSource {
    Same,
    Ecb,
    EcbProvisional,
    Manual,
}

impl RateSource {
    pub fn as_str(self) -> &'static str {
        match self {
            RateSource::Same => "same",
            RateSource::Ecb => "ecb",
            RateSource::EcbProvisional => "ecb_provisional",
            RateSource::Manual => "manual",
        }
    }

    pub fn parse(text: &str) -> Option<Self> {
        [RateSource::Same, RateSource::Ecb, RateSource::EcbProvisional, RateSource::Manual]
            .into_iter()
            .find(|source| source.as_str() == text)
    }
}

#[derive(Debug, Clone, PartialEq, Eq, Deserialize)]
pub struct RateInput {
    pub rate: String,
    pub source: RateSource,
    pub date: String,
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
