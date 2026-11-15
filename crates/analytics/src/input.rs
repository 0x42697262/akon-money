use serde::Deserialize;

#[derive(Debug, Clone, PartialEq, Eq, Deserialize)]
pub struct TagRef {
    pub id: i64,
    pub name: String,
    pub color: String,
    pub category: String,
    pub is_transfer: bool,
}

#[derive(Debug, Clone, PartialEq, Eq, Deserialize)]
pub struct Expense {
    pub id: i64,
    pub amount_minor: u64,
    pub currency_exponent: u32,
    pub spent_at: String,
    pub tags: Vec<TagRef>,
    #[serde(default)]
    pub main_amount_minor: Option<u64>,
    #[serde(default)]
    pub main_currency_exponent: Option<u32>,
}
