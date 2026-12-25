//! Materialization (§7.1, §7.4, §7.6): the tables `expenses`, `expense_tags`, `tags`, `app_state`
//! and `exchange_rates` as a function of the register. Called for the entities a pull, a snapshot
//! load or a join changed; never captured (these are not local edits).

use std::collections::{BTreeMap, BTreeSet};

use rusqlite::{params, Connection, OptionalExtension};
use serde_json::{Map, Value};
use sync::ids::{rate_id, setting_id};
use sync::kind::EntityKind;
use sync::payload::{state as field, Payload};
use sync::tags::{resolve, TagEntry, TagResolution};
use sync::Uuid;

use crate::error::StoreError;
use crate::sync::capture::{materialized_tags, tag_list};
use crate::sync::register;
use crate::sync::state::is_device_only;

/// The register rows a transaction replaced, as they were before it (first replacement only).
pub(crate) type Previous = BTreeMap<(EntityKind, Uuid), Option<Payload>>;

/// What a materialization did that the device must follow up on.
#[derive(Debug, Default)]
pub(crate) struct Followups {
    /// Materialized tag numbers that changed for tags this device wrote: `(from, to)` (§7.4).
    pub own_number_changes: Vec<(i64, i64)>,
}

fn text(state: &Map<String, Value>, name: &str) -> String {
    state.get(name).and_then(Value::as_str).unwrap_or_default().to_string()
}

fn integer(state: &Map<String, Value>, name: &str) -> i64 {
    state.get(name).and_then(Value::as_i64).unwrap_or_default()
}

fn id_text(id: Uuid) -> String {
    id.hyphenated().to_string()
}

/// Materializes every changed entity, tags first.
pub(crate) fn materialize(conn: &Connection, previous: &Previous, own: &[Uuid]) -> Result<Followups, StoreError> {
    let mut followups = Followups::default();
    if previous.keys().any(|(kind, _)| *kind == EntityKind::Tag) {
        followups.own_number_changes = materialize_tags(conn, previous, own)?;
    }
    let resolution = resolve(&register::live_tags(conn)?);
    for ((kind, id), before) in previous {
        let after = register::get(conn, *kind, *id)?;
        match kind {
            EntityKind::Setting => materialize_setting(conn, *id, before.as_ref(), after.as_ref())?,
            EntityKind::Rate => materialize_rate(conn, *id, before.as_ref(), after.as_ref())?,
            EntityKind::Expense => materialize_expense(conn, *id, after.as_ref(), &resolution)?,
            EntityKind::Tag => {}
        }
    }
    conn.execute("DELETE FROM sync_dirty", [])?;
    Ok(followups)
}

fn live_state(payload: Option<&Payload>) -> Option<&Map<String, Value>> {
    payload.and_then(|row| row.state.as_ref())
}

fn setting_key(conn: &Connection, id: Uuid, before: Option<&Payload>) -> Result<Option<String>, StoreError> {
    if let Some(key) = live_state(before).map(|state| text(state, field::KEY)) {
        return Ok(Some(key));
    }
    let mut statement = conn.prepare("SELECT key FROM app_state")?;
    let keys = statement.query_map([], |row| row.get::<_, String>(0))?.collect::<rusqlite::Result<Vec<_>>>()?;
    Ok(keys.into_iter().find(|key| setting_id(key) == id))
}

fn materialize_setting(
    conn: &Connection,
    id: Uuid,
    before: Option<&Payload>,
    after: Option<&Payload>,
) -> Result<(), StoreError> {
    match live_state(after) {
        Some(state) => {
            let key = text(state, field::KEY);
            if is_device_only(&key) {
                return Ok(());
            }
            conn.execute(
                "INSERT INTO app_state (key, version, value, updated_at) VALUES (?1, ?2, ?3, ?4)
                 ON CONFLICT(key) DO UPDATE SET version = excluded.version, value = excluded.value,
                     updated_at = excluded.updated_at",
                params![key, integer(state, field::VERSION), text(state, field::VALUE), text(state, field::UPDATED_AT)],
            )?;
        }
        None => {
            if let Some(key) = setting_key(conn, id, before)?.filter(|key| !is_device_only(key)) {
                conn.execute("DELETE FROM app_state WHERE key = ?1", [key])?;
            }
        }
    }
    Ok(())
}

fn rate_key(
    conn: &Connection,
    id: Uuid,
    before: Option<&Payload>,
) -> Result<Option<(String, String, String)>, StoreError> {
    if let Some(state) = live_state(before) {
        return Ok(Some((text(state, field::FROM_CODE), text(state, field::TO_CODE), text(state, field::RATE_DATE))));
    }
    let mut statement = conn.prepare("SELECT from_code, to_code, rate_date FROM exchange_rates")?;
    let rows = statement
        .query_map([], |row| Ok((row.get::<_, String>(0)?, row.get::<_, String>(1)?, row.get::<_, String>(2)?)))?
        .collect::<rusqlite::Result<Vec<_>>>()?;
    Ok(rows.into_iter().find(|(from, to, date)| rate_id(from, to, date) == id))
}

fn materialize_rate(
    conn: &Connection,
    id: Uuid,
    before: Option<&Payload>,
    after: Option<&Payload>,
) -> Result<(), StoreError> {
    match live_state(after) {
        Some(state) => {
            conn.execute(
                "INSERT INTO exchange_rates (from_code, to_code, rate_date, rate, source, fetched_at)
                 VALUES (?1, ?2, ?3, ?4, ?5, ?6)
                 ON CONFLICT(from_code, to_code, rate_date) DO UPDATE SET
                     rate = excluded.rate, source = excluded.source, fetched_at = excluded.fetched_at",
                params![
                    text(state, field::FROM_CODE),
                    text(state, field::TO_CODE),
                    text(state, field::RATE_DATE),
                    text(state, field::RATE),
                    text(state, field::SOURCE),
                    text(state, field::FETCHED_AT)
                ],
            )?;
        }
        None => {
            if let Some((from, to, date)) = rate_key(conn, id, before)? {
                conn.execute(
                    "DELETE FROM exchange_rates WHERE from_code = ?1 AND to_code = ?2 AND rate_date = ?3",
                    params![from, to, date],
                )?;
            }
        }
    }
    Ok(())
}

fn local_expense_id(conn: &Connection, id: Uuid) -> Result<Option<i64>, StoreError> {
    Ok(conn.query_row("SELECT id FROM expenses WHERE uuid = ?1", [id_text(id)], |row| row.get(0)).optional()?)
}

fn materialize_expense(
    conn: &Connection,
    id: Uuid,
    after: Option<&Payload>,
    resolution: &TagResolution,
) -> Result<(), StoreError> {
    let Some(state) = live_state(after) else {
        conn.execute("DELETE FROM expenses WHERE uuid = ?1", [id_text(id)])?;
        return Ok(());
    };
    let values = params![
        integer(state, field::AMOUNT_MINOR),
        text(state, field::CURRENCY_CODE),
        integer(state, field::CURRENCY_EXPONENT),
        text(state, field::NOTES),
        text(state, field::SPENT_AT),
        text(state, field::CREATED_AT),
        text(state, field::UPDATED_AT),
        integer(state, field::MAIN_AMOUNT_MINOR),
        text(state, field::MAIN_CURRENCY_CODE),
        text(state, field::EXCHANGE_RATE),
        text(state, field::RATE_SOURCE),
        text(state, field::RATE_DATE),
        id_text(id),
    ];
    let local_id = match local_expense_id(conn, id)? {
        Some(local_id) => {
            conn.execute(
                "UPDATE expenses SET amount_minor = ?1, currency_code = ?2, currency_exponent = ?3, notes = ?4,
                     spent_at = ?5, created_at = ?6, updated_at = ?7, main_amount_minor = ?8, main_currency_code = ?9,
                     exchange_rate = ?10, rate_source = ?11, rate_date = ?12
                 WHERE uuid = ?13",
                values,
            )?;
            local_id
        }
        None => {
            conn.execute(
                "INSERT INTO expenses (amount_minor, currency_code, currency_exponent, notes, spent_at, created_at,
                     updated_at, main_amount_minor, main_currency_code, exchange_rate, rate_source, rate_date, uuid)
                 VALUES (?1, ?2, ?3, ?4, ?5, ?6, ?7, ?8, ?9, ?10, ?11, ?12, ?13)",
                values,
            )?;
            conn.last_insert_rowid()
        }
    };
    relink(conn, local_id, &tag_list(state), resolution)
}

/// Rewrites the `expense_tags` rows of one expense from its register tag list (§7.4).
fn relink(conn: &Connection, local_id: i64, tags: &[String], resolution: &TagResolution) -> Result<(), StoreError> {
    conn.execute("DELETE FROM expense_tags WHERE expense_id = ?1", [local_id])?;
    for canonical in materialized_tags(tags, resolution) {
        let number = sync::ids::parse_canonical(&canonical).and_then(|id| resolution.numbers.get(&id).copied());
        if let Some(number) = number {
            conn.execute(
                "INSERT OR IGNORE INTO expense_tags (expense_id, tag_id) VALUES (?1, ?2)",
                params![local_id, number],
            )?;
        }
    }
    Ok(())
}

fn target(resolution: &TagResolution, tag: Uuid) -> Option<Uuid> {
    resolution.canonical.get(&tag).copied().filter(|canonical| resolution.numbers.contains_key(canonical))
}

fn shown_number(resolution: &TagResolution, tag: Uuid) -> Option<i64> {
    target(resolution, tag).and_then(|canonical| resolution.numbers.get(&canonical).copied())
}

/// Rewrites the `tags` table from the live register: deletes tags that are no longer materialized,
/// renumbers and renames through temporary values (deferred foreign keys, as
/// `write::tags::update` does), inserts new canonical tags, then relinks the expenses whose tags
/// now point elsewhere. Returns the number changes this device must follow in its settings.
fn materialize_tags(conn: &Connection, previous: &Previous, own: &[Uuid]) -> Result<Vec<(i64, i64)>, StoreError> {
    let live_after = register::live_tags(conn)?;
    let after = resolve(&live_after);
    let mut live_before: BTreeMap<Uuid, TagEntry> = live_after.iter().map(|tag| (tag.id, tag.clone())).collect();
    for ((kind, id), before) in previous {
        if *kind != EntityKind::Tag {
            continue;
        }
        match before.as_ref().and_then(register::tag_entry) {
            Some(entry) => live_before.insert(*id, entry),
            None => live_before.remove(id),
        };
    }
    let before = resolve(&live_before.values().cloned().collect::<Vec<_>>());
    let own_changes = own_number_changes(conn, previous, &before, &after, own)?;

    conn.execute_batch("PRAGMA defer_foreign_keys = ON;")?;
    let current: BTreeMap<Uuid, (i64, String)> = {
        let mut statement = conn.prepare("SELECT uuid, id, name FROM tags")?;
        let rows = statement
            .query_map([], |row| Ok((row.get::<_, String>(0)?, row.get::<_, i64>(1)?, row.get::<_, String>(2)?)))?;
        let mut current = BTreeMap::new();
        for row in rows {
            let (uuid, number, name) = row?;
            if let Some(uuid) = sync::ids::parse_canonical(&uuid) {
                current.insert(uuid, (number, name));
            }
        }
        current
    };
    for uuid in current.keys().filter(|uuid| !after.numbers.contains_key(uuid)) {
        conn.execute("DELETE FROM tags WHERE uuid = ?1", [id_text(*uuid)])?;
    }
    let mut desired: BTreeMap<Uuid, (i64, Map<String, Value>)> = BTreeMap::new();
    for (uuid, number) in &after.numbers {
        if let Some(state) = register::get(conn, EntityKind::Tag, *uuid)?.and_then(|row| row.state) {
            desired.insert(*uuid, (*number, state));
        }
    }
    let mut temporary: i64 = -1;
    let mut moved: BTreeMap<Uuid, i64> = BTreeMap::new();
    for (uuid, (number, state)) in &desired {
        let Some((old, name)) = current.get(uuid) else {
            continue;
        };
        if old == number && *name == text(state, field::NAME) {
            continue;
        }
        conn.execute(
            "UPDATE tags SET id = ?2, name = ?3 WHERE uuid = ?1",
            params![id_text(*uuid), temporary, format!("\u{0}{}", id_text(*uuid))],
        )?;
        conn.execute("UPDATE expense_tags SET tag_id = ?2 WHERE tag_id = ?1", params![old, temporary])?;
        moved.insert(*uuid, temporary);
        temporary = temporary.checked_sub(1).ok_or(StoreError::Corrupt)?;
    }
    for (uuid, (number, state)) in &desired {
        let values = params![
            id_text(*uuid),
            number,
            text(state, field::NAME),
            text(state, field::COLOR),
            text(state, field::CATEGORY),
            state.get(field::IS_TRANSFER).and_then(Value::as_bool).unwrap_or_default(),
            text(state, field::CREATED_AT),
            text(state, field::UPDATED_AT),
        ];
        if current.contains_key(uuid) {
            conn.execute(
                "UPDATE tags SET id = ?2, name = ?3, color = ?4, category = ?5, is_transfer = ?6, created_at = ?7,
                     updated_at = ?8
                 WHERE uuid = ?1",
                values,
            )?;
            if let Some(temporary) = moved.get(uuid) {
                conn.execute("UPDATE expense_tags SET tag_id = ?2 WHERE tag_id = ?1", params![temporary, number])?;
            }
        } else {
            conn.execute(
                "INSERT INTO tags (uuid, id, name, color, category, is_transfer, created_at, updated_at)
                 VALUES (?1, ?2, ?3, ?4, ?5, ?6, ?7, ?8)",
                values,
            )?;
        }
    }
    let mut retargeted: BTreeSet<Uuid> = BTreeSet::new();
    for tag in before.canonical.keys().chain(after.canonical.keys()) {
        if target(&before, *tag) != target(&after, *tag) {
            retargeted.insert(*tag);
        }
    }
    relink_referencing(conn, &retargeted, &after)?;
    Ok(own_changes)
}

fn own_number_changes(
    conn: &Connection,
    previous: &Previous,
    before: &TagResolution,
    after: &TagResolution,
    own: &[Uuid],
) -> Result<Vec<(i64, i64)>, StoreError> {
    let mut changes = Vec::new();
    for tag in before.canonical.keys() {
        let (Some(from), Some(to)) = (shown_number(before, *tag), shown_number(after, *tag)) else {
            continue;
        };
        if from == to || !before.numbers.contains_key(tag) {
            continue;
        }
        let author = match previous.get(&(EntityKind::Tag, *tag)) {
            Some(row) => row.as_ref().map(|row| row.hlc.device()),
            None => register::get(conn, EntityKind::Tag, *tag)?.map(|row| row.hlc.device()),
        };
        if author.is_some_and(|author| own.contains(&author)) && !changes.contains(&(from, to)) {
            changes.push((from, to));
        }
    }
    Ok(changes)
}

fn relink_referencing(conn: &Connection, tags: &BTreeSet<Uuid>, resolution: &TagResolution) -> Result<(), StoreError> {
    if tags.is_empty() {
        return Ok(());
    }
    let mut expenses: BTreeSet<String> = BTreeSet::new();
    let mut statement = conn.prepare(
        "SELECT DISTINCT e.id FROM sync_entity e, json_each(e.payload, '$.state.tags') j
         WHERE e.kind = 'expense' AND e.deleted = 0 AND j.value = ?1",
    )?;
    for tag in tags {
        for row in statement.query_map([id_text(*tag)], |row| row.get::<_, String>(0))? {
            expenses.insert(row?);
        }
    }
    for expense in expenses {
        let Some(id) = sync::ids::parse_canonical(&expense) else {
            continue;
        };
        let Some(state) = register::get(conn, EntityKind::Expense, id)?.and_then(|row| row.state) else {
            continue;
        };
        if let Some(local_id) = local_expense_id(conn, id)? {
            relink(conn, local_id, &tag_list(&state), resolution)?;
        }
    }
    Ok(())
}
