//! The tags and categories a brand-new database starts with (ADR 0033). [`crate::db::open`] writes
//! them once, in the same transaction that creates the schema; an existing database never gets them.
//! Ids go up in tens per category, like the legacy seed's, so each category keeps room to grow.

use chrono::{DateTime, Utc};
use rusqlite::{params, Connection};

use crate::error::StoreError;
use crate::models::APP_STATE_ROW_VERSION;

/// One starter tag; a transfer is not counted as spending.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub struct StarterTag {
    pub id: i64,
    pub name: &'static str,
    pub category: &'static str,
    pub color: &'static str,
    pub is_transfer: bool,
}

pub const FOOD: &str = "Food";
pub const TRANSPORT: &str = "Transport";
pub const HOUSING_AND_BILLS: &str = "Housing & Bills";
pub const SHOPPING: &str = "Shopping";
pub const HEALTH: &str = "Health";
pub const FUN: &str = "Fun";
pub const OTHER: &str = "Other";
pub const TRANSFERS: &str = "Transfers";

/// The category order of a new database, as the app's category list shows it.
pub const DEFAULT_CATEGORIES: [&str; 8] = [FOOD, TRANSPORT, HOUSING_AND_BILLS, SHOPPING, HEALTH, FUN, OTHER, TRANSFERS];

/// The setting that holds the category order (a JSON array of names, ADR 0003).
pub const CATEGORIES_KEY: &str = "akon-money.categories";

const ORANGE: &str = "#FF9500";
const BLUE: &str = "#2B6FF0";
const TEAL: &str = "#30B0C7";
const PURPLE: &str = "#AF52DE";
const RED: &str = "#FF3B30";
const PINK: &str = "#FF2D55";
const GRAY: &str = "#8E8E93";
const INDIGO: &str = "#5856D6";

const fn spending(id: i64, name: &'static str, category: &'static str, color: &'static str) -> StarterTag {
    StarterTag { id, name, category, color, is_transfer: false }
}

const fn transfer(id: i64, name: &'static str) -> StarterTag {
    StarterTag { id, name, category: TRANSFERS, color: INDIGO, is_transfer: true }
}

pub const DEFAULT_TAGS: [StarterTag; 30] = [
    spending(0, "Groceries", FOOD, ORANGE),
    spending(1, "Dining Out", FOOD, ORANGE),
    spending(2, "Coffee & Snacks", FOOD, ORANGE),
    spending(3, "Food Delivery", FOOD, ORANGE),
    spending(10, "Public Transit", TRANSPORT, BLUE),
    spending(11, "Taxi & Ride-hailing", TRANSPORT, BLUE),
    spending(12, "Fuel", TRANSPORT, BLUE),
    spending(13, "Parking & Tolls", TRANSPORT, BLUE),
    spending(20, "Rent", HOUSING_AND_BILLS, TEAL),
    spending(21, "Electricity", HOUSING_AND_BILLS, TEAL),
    spending(22, "Water", HOUSING_AND_BILLS, TEAL),
    spending(23, "Internet", HOUSING_AND_BILLS, TEAL),
    spending(24, "Phone", HOUSING_AND_BILLS, TEAL),
    spending(30, "Clothes", SHOPPING, PURPLE),
    spending(31, "Electronics", SHOPPING, PURPLE),
    spending(32, "Household", SHOPPING, PURPLE),
    spending(33, "Gifts", SHOPPING, PURPLE),
    spending(40, "Medicine", HEALTH, RED),
    spending(41, "Doctor", HEALTH, RED),
    spending(42, "Personal Care", HEALTH, RED),
    spending(50, "Entertainment", FUN, PINK),
    spending(51, "Subscriptions", FUN, PINK),
    spending(52, "Travel", FUN, PINK),
    spending(60, "Education", OTHER, GRAY),
    spending(61, "Fees", OTHER, GRAY),
    spending(62, "Miscellaneous", OTHER, GRAY),
    transfer(70, "Savings"),
    transfer(71, "Investments"),
    transfer(72, "Card Payment"),
    transfer(73, "Loan Payment"),
];

/// The exact value of [`CATEGORIES_KEY`] a new database starts with.
pub fn default_categories_value() -> Result<String, StoreError> {
    serde_json::to_string(&DEFAULT_CATEGORIES).map_err(|_| StoreError::Corrupt)
}

/// Writes the default tags and the category order into a database that has no tag and no setting.
pub(crate) fn install(conn: &Connection, now: DateTime<Utc>) -> Result<(), StoreError> {
    let now = now.to_rfc3339();
    for tag in DEFAULT_TAGS {
        conn.execute(
            "INSERT INTO tags (id, name, color, category, is_transfer, created_at, updated_at)
             VALUES (?1, ?2, ?3, ?4, ?5, ?6, ?6)",
            params![tag.id, tag.name, tag.color, tag.category, tag.is_transfer, now],
        )?;
    }
    conn.execute(
        "INSERT INTO app_state (key, version, value, updated_at) VALUES (?1, ?2, ?3, ?4)",
        params![CATEGORIES_KEY, APP_STATE_ROW_VERSION, default_categories_value()?, now],
    )?;
    Ok(())
}

/// Whether the tags are exactly [`DEFAULT_TAGS`]: same ids, names, colors, categories and transfer flags.
pub(crate) fn tags_are_defaults(tags: &[SeedRow]) -> bool {
    tags.len() == DEFAULT_TAGS.len()
        && tags.iter().zip(DEFAULT_TAGS.iter()).all(|(tag, default)| {
            tag.id == default.id
                && tag.name == default.name
                && tag.color == default.color
                && tag.category == default.category
                && tag.is_transfer == default.is_transfer
        })
}

/// The fields of a tag that decide whether it is still a starter tag.
#[derive(Clone, Debug, PartialEq, Eq)]
pub(crate) struct SeedRow {
    pub id: i64,
    pub name: String,
    pub color: String,
    pub category: String,
    pub is_transfer: bool,
}

/// Every tag's [`SeedRow`], by id.
pub(crate) fn seed_rows(conn: &Connection) -> Result<Vec<SeedRow>, StoreError> {
    let mut statement = conn.prepare("SELECT id, name, color, category, is_transfer FROM tags ORDER BY id")?;
    let rows = statement
        .query_map([], |row| {
            Ok(SeedRow {
                id: row.get(0)?,
                name: row.get(1)?,
                color: row.get(2)?,
                category: row.get(3)?,
                is_transfer: row.get::<_, i64>(4)? != 0,
            })
        })?
        .collect::<rusqlite::Result<Vec<_>>>()?;
    Ok(rows)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn every_default_tag_is_in_a_listed_category_with_a_unique_id_and_name() {
        let mut ids: Vec<i64> = DEFAULT_TAGS.iter().map(|tag| tag.id).collect();
        let mut names: Vec<&str> = DEFAULT_TAGS.iter().map(|tag| tag.name).collect();
        ids.dedup();
        names.sort_unstable();
        names.dedup();
        assert_eq!(ids.len(), DEFAULT_TAGS.len());
        assert_eq!(names.len(), DEFAULT_TAGS.len());
        assert!(DEFAULT_TAGS.windows(2).all(|pair| pair[0].id < pair[1].id));
        assert!(DEFAULT_TAGS.iter().all(|tag| DEFAULT_CATEGORIES.contains(&tag.category)));
        assert!(DEFAULT_TAGS.iter().all(|tag| tag.is_transfer == (tag.category == TRANSFERS)));
    }

    #[test]
    fn the_category_value_is_the_compact_json_array_the_app_writes() {
        assert_eq!(
            default_categories_value().unwrap(),
            r#"["Food","Transport","Housing & Bills","Shopping","Health","Fun","Other","Transfers"]"#
        );
    }
}
