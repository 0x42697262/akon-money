//! Entity states read from the materialized tables (§4: field names follow the v7 columns, values
//! are exactly what the store holds).

use std::collections::HashMap;

use rusqlite::types::ValueRef;
use rusqlite::{params, Connection, OptionalExtension, Row};
use serde_json::{Map, Value};
use sync::constants::DEVICE_ONLY_KEYS;
use sync::hlc::Hlc;
use sync::ids::{parse_canonical, rate_id, setting_id};
use sync::kind::EntityKind;
use sync::payload::{state, Payload};
use sync::Uuid;

use crate::error::StoreError;

/// The current state of one entity, before it is stamped.
#[derive(Debug, Clone, PartialEq)]
pub(crate) struct EntityState {
    pub kind: EntityKind,
    pub id: Uuid,
    pub state: Map<String, Value>,
}

impl EntityState {
    pub(crate) fn into_payload(self, hlc: Hlc) -> Payload {
        Payload::upsert(self.kind, self.id, hlc, self.state)
    }
}

/// A stored value as the exact text the store holds.
pub(crate) fn text_at(row: &Row, index: usize) -> rusqlite::Result<String> {
    Ok(match row.get_ref(index)? {
        ValueRef::Text(bytes) | ValueRef::Blob(bytes) => String::from_utf8_lossy(bytes).into_owned(),
        ValueRef::Integer(value) => value.to_string(),
        ValueRef::Real(value) => value.to_string(),
        ValueRef::Null => String::new(),
    })
}

pub(crate) fn is_device_only(key: &str) -> bool {
    DEVICE_ONLY_KEYS.contains(&key)
}

const EXPENSE_COLUMNS: &str =
    "uuid, amount_minor, currency_code, currency_exponent, main_amount_minor, main_currency_code,
    exchange_rate, rate_source, rate_date, notes, spent_at, created_at, updated_at, id";

fn expense_from_row(row: &Row, tags: Vec<String>) -> rusqlite::Result<(String, i64, Map<String, Value>)> {
    let mut state = Map::new();
    state.insert(state::AMOUNT_MINOR.into(), Value::from(row.get::<_, i64>(1)?));
    state.insert(state::CURRENCY_CODE.into(), Value::from(text_at(row, 2)?));
    state.insert(state::CURRENCY_EXPONENT.into(), Value::from(row.get::<_, i64>(3)?));
    state.insert(state::MAIN_AMOUNT_MINOR.into(), Value::from(row.get::<_, i64>(4)?));
    state.insert(state::MAIN_CURRENCY_CODE.into(), Value::from(text_at(row, 5)?));
    state.insert(state::EXCHANGE_RATE.into(), Value::from(text_at(row, 6)?));
    state.insert(state::RATE_SOURCE.into(), Value::from(text_at(row, 7)?));
    state.insert(state::RATE_DATE.into(), Value::from(text_at(row, 8)?));
    state.insert(state::NOTES.into(), Value::from(text_at(row, 9)?));
    state.insert(state::SPENT_AT.into(), Value::from(text_at(row, 10)?));
    state.insert(state::CREATED_AT.into(), Value::from(text_at(row, 11)?));
    state.insert(state::UPDATED_AT.into(), Value::from(text_at(row, 12)?));
    state.insert(state::TAGS.into(), Value::from(tags));
    Ok((text_at(row, 0)?, row.get(13)?, state))
}

fn uuid_of(text: &str) -> Result<Uuid, StoreError> {
    parse_canonical(text).ok_or(StoreError::Corrupt)
}

/// The materialized tag ids (canonical tag UUIDs, sorted) of expense `local_id`.
pub(crate) fn expense_tag_ids(conn: &Connection, local_id: i64) -> Result<Vec<String>, StoreError> {
    let mut statement = conn.prepare(
        "SELECT t.uuid FROM expense_tags l JOIN tags t ON t.id = l.tag_id WHERE l.expense_id = ?1 ORDER BY t.uuid",
    )?;
    let rows = statement.query_map([local_id], |row| row.get::<_, String>(0))?;
    Ok(rows.collect::<rusqlite::Result<_>>()?)
}

/// The state of the expense with entity id `id`, with its local id.
pub(crate) fn expense(conn: &Connection, id: Uuid) -> Result<Option<(i64, EntityState)>, StoreError> {
    let row = conn
        .query_row(
            &format!("SELECT {EXPENSE_COLUMNS} FROM expenses WHERE uuid = ?1"),
            [id.hyphenated().to_string()],
            |row| expense_from_row(row, Vec::new()),
        )
        .optional()?;
    let Some((_, local_id, mut state)) = row else {
        return Ok(None);
    };
    state.insert(state::TAGS.into(), Value::from(expense_tag_ids(conn, local_id)?));
    Ok(Some((local_id, EntityState { kind: EntityKind::Expense, id, state })))
}

const TAG_COLUMNS: &str = "uuid, id, name, color, category, is_transfer, created_at, updated_at";

fn tag_from_row(row: &Row) -> rusqlite::Result<(String, Map<String, Value>)> {
    let mut state = Map::new();
    state.insert(state::NUMBER.into(), Value::from(row.get::<_, i64>(1)?));
    state.insert(state::NAME.into(), Value::from(text_at(row, 2)?));
    state.insert(state::COLOR.into(), Value::from(text_at(row, 3)?));
    state.insert(state::CATEGORY.into(), Value::from(text_at(row, 4)?));
    state.insert(state::IS_TRANSFER.into(), Value::Bool(row.get::<_, i64>(5)? != 0));
    state.insert(state::CREATED_AT.into(), Value::from(text_at(row, 6)?));
    state.insert(state::UPDATED_AT.into(), Value::from(text_at(row, 7)?));
    Ok((text_at(row, 0)?, state))
}

/// The state of the materialized tag with entity id `id`.
pub(crate) fn tag(conn: &Connection, id: Uuid) -> Result<Option<EntityState>, StoreError> {
    let row = conn
        .query_row(
            &format!("SELECT {TAG_COLUMNS} FROM tags WHERE uuid = ?1"),
            [id.hyphenated().to_string()],
            tag_from_row,
        )
        .optional()?;
    Ok(row.map(|(_, state)| EntityState { kind: EntityKind::Tag, id, state }))
}

fn setting_from_row(row: &Row) -> rusqlite::Result<Map<String, Value>> {
    let mut state = Map::new();
    state.insert(state::KEY.into(), Value::from(text_at(row, 0)?));
    state.insert(state::VERSION.into(), Value::from(row.get::<_, i64>(1)?));
    state.insert(state::VALUE.into(), Value::from(text_at(row, 2)?));
    state.insert(state::UPDATED_AT.into(), Value::from(text_at(row, 3)?));
    Ok(state)
}

/// The state of setting `key`.
pub(crate) fn setting(conn: &Connection, key: &str) -> Result<Option<EntityState>, StoreError> {
    let row = conn
        .query_row("SELECT key, version, value, updated_at FROM app_state WHERE key = ?1", [key], setting_from_row)
        .optional()?;
    Ok(row.map(|state| EntityState { kind: EntityKind::Setting, id: setting_id(key), state }))
}

fn rate_from_row(row: &Row) -> rusqlite::Result<Map<String, Value>> {
    let mut state = Map::new();
    state.insert(state::FROM_CODE.into(), Value::from(text_at(row, 0)?));
    state.insert(state::TO_CODE.into(), Value::from(text_at(row, 1)?));
    state.insert(state::RATE_DATE.into(), Value::from(text_at(row, 2)?));
    state.insert(state::RATE.into(), Value::from(text_at(row, 3)?));
    state.insert(state::SOURCE.into(), Value::from(text_at(row, 4)?));
    state.insert(state::FETCHED_AT.into(), Value::from(text_at(row, 5)?));
    Ok(state)
}

/// The state of the saved rate `(from, to, date)`.
pub(crate) fn rate(conn: &Connection, from: &str, to: &str, date: &str) -> Result<Option<EntityState>, StoreError> {
    let row = conn
        .query_row(
            "SELECT from_code, to_code, rate_date, rate, source, fetched_at FROM exchange_rates
             WHERE from_code = ?1 AND to_code = ?2 AND rate_date = ?3",
            params![from, to, date],
            rate_from_row,
        )
        .optional()?;
    Ok(row.map(|state| EntityState { kind: EntityKind::Rate, id: rate_id(from, to, date), state }))
}

/// Every synced entity in the tables: tags, saved rates, settings (device-only keys left out) and
/// expenses, in that order.
pub(crate) fn all(conn: &Connection) -> Result<Vec<EntityState>, StoreError> {
    let mut states = Vec::new();
    let mut statement = conn.prepare(&format!("SELECT {TAG_COLUMNS} FROM tags ORDER BY uuid"))?;
    for row in statement.query_map([], tag_from_row)? {
        let (id, state) = row?;
        states.push(EntityState { kind: EntityKind::Tag, id: uuid_of(&id)?, state });
    }
    let mut statement = conn.prepare(
        "SELECT from_code, to_code, rate_date, rate, source, fetched_at FROM exchange_rates ORDER BY 1, 2, 3",
    )?;
    for row in statement.query_map([], rate_from_row)? {
        let state = row?;
        let text = |field: &str| state.get(field).and_then(Value::as_str).unwrap_or_default().to_string();
        let id = rate_id(&text(state::FROM_CODE), &text(state::TO_CODE), &text(state::RATE_DATE));
        states.push(EntityState { kind: EntityKind::Rate, id, state });
    }
    let mut statement = conn.prepare("SELECT key, version, value, updated_at FROM app_state ORDER BY key")?;
    for row in statement.query_map([], setting_from_row)? {
        let state = row?;
        let key = state.get(state::KEY).and_then(Value::as_str).unwrap_or_default().to_string();
        if !is_device_only(&key) {
            states.push(EntityState { kind: EntityKind::Setting, id: setting_id(&key), state });
        }
    }
    let mut links: HashMap<i64, Vec<String>> = HashMap::new();
    let mut statement =
        conn.prepare("SELECT l.expense_id, t.uuid FROM expense_tags l JOIN tags t ON t.id = l.tag_id ORDER BY t.uuid")?;
    for row in statement.query_map([], |row| Ok((row.get::<_, i64>(0)?, row.get::<_, String>(1)?)))? {
        let (expense_id, tag) = row?;
        links.entry(expense_id).or_default().push(tag);
    }
    let mut statement = conn.prepare(&format!("SELECT {EXPENSE_COLUMNS} FROM expenses ORDER BY id"))?;
    let rows = statement.query_map([], |row| {
        let local_id: i64 = row.get(13)?;
        expense_from_row(row, links.get(&local_id).cloned().unwrap_or_default())
    })?;
    for row in rows {
        let (id, _, state) = row?;
        states.push(EntityState { kind: EntityKind::Expense, id: uuid_of(&id)?, state });
    }
    Ok(states)
}
