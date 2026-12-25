//! Local capture (§8): every store write that changes a synced entity writes, in its own
//! transaction, the new register row and one outbox row per changed entity, stamped by §3 rule 1.
//!
//! The v8 triggers record which entities a write touched in `sync_dirty` (only while
//! `sync_account` has a row); [`flush`] turns them into ops before the write commits. An entity whose
//! table row already equals its register row is not captured, so restoring unchanged data writes
//! nothing.

use std::collections::BTreeSet;

use chrono::{DateTime, Utc};
use rusqlite::{params, Connection};
use serde_json::{Map, Value};
use sync::error::SyncError;
use sync::hlc::stamp_local;
use sync::ids::setting_id;
use sync::kind::EntityKind;
use sync::padding::bucket_for;
use sync::payload::{state as field, Payload};
use sync::tag_settings::{rewrite, TAG_NUMBER_KEYS};
use sync::tags::{resolve, TagResolution};
use sync::Uuid;

use crate::error::StoreError;
use crate::sync::account::{self, Account};
use crate::sync::state::{self, is_device_only, EntityState};
use crate::sync::{millis, register};

/// Rounds of capture one write may need: its own changes, then the tag-number settings that follow
/// a renumbered tag, then nothing.
const MAX_FLUSH_ROUNDS: usize = 4;

pub(crate) fn current_states(conn: &Connection) -> Result<Vec<EntityState>, StoreError> {
    state::all(conn)
}

/// Refuses a payload whose padded body would exceed `MAX_OP_PLAINTEXT_BYTES` (§8).
pub(crate) fn check_size(payload: &Payload) -> Result<(), StoreError> {
    match bucket_for(payload.to_json().len()) {
        Some(_) => Ok(()),
        None => Err(StoreError::Sync(SyncError::ValueTooLarge { kind: payload.kind })),
    }
}

/// Runs `write` inside a savepoint and captures what it changed, so a write on a borrowed
/// connection (inside or outside a caller's transaction) commits its ops with it.
pub(crate) fn in_savepoint<T>(
    conn: &Connection,
    now: DateTime<Utc>,
    write: impl FnOnce(&Connection) -> Result<T, StoreError>,
) -> Result<T, StoreError> {
    conn.execute_batch("SAVEPOINT capture")?;
    let result = write(conn).and_then(|value| flush(conn, now).map(|()| value));
    match result {
        Ok(value) => {
            conn.execute_batch("RELEASE capture")?;
            Ok(value)
        }
        Err(error) => {
            conn.execute_batch("ROLLBACK TO capture; RELEASE capture")?;
            Err(error)
        }
    }
}

#[derive(Default)]
struct Dirty {
    expenses: BTreeSet<Uuid>,
    tags: BTreeSet<Uuid>,
    settings: BTreeSet<String>,
    rates: BTreeSet<(String, String, String)>,
}

impl Dirty {
    fn is_empty(&self) -> bool {
        self.expenses.is_empty() && self.tags.is_empty() && self.settings.is_empty() && self.rates.is_empty()
    }
}

fn take_dirty(conn: &Connection) -> Result<Dirty, StoreError> {
    let mut dirty = Dirty::default();
    let mut statement = conn.prepare("SELECT kind, key FROM sync_dirty ORDER BY kind, key")?;
    let rows = statement.query_map([], |row| Ok((row.get::<_, String>(0)?, row.get::<_, String>(1)?)))?;
    for row in rows {
        let (kind, key) = row?;
        match EntityKind::parse(&kind) {
            Some(EntityKind::Expense) => {
                dirty.expenses.insert(sync::ids::parse_canonical(&key).ok_or(StoreError::Corrupt)?);
            }
            Some(EntityKind::Tag) => {
                dirty.tags.insert(sync::ids::parse_canonical(&key).ok_or(StoreError::Corrupt)?);
            }
            Some(EntityKind::Setting) => {
                dirty.settings.insert(key);
            }
            Some(EntityKind::Rate) => {
                let (from, to, date): (String, String, String) =
                    serde_json::from_str(&key).map_err(|_| StoreError::Corrupt)?;
                dirty.rates.insert((from, to, date));
            }
            None => return Err(StoreError::Corrupt),
        }
    }
    conn.execute("DELETE FROM sync_dirty", [])?;
    Ok(dirty)
}

/// Captures every entity the current transaction changed (see the module docs).
pub(crate) fn flush(conn: &Connection, now: DateTime<Utc>) -> Result<(), StoreError> {
    for _ in 0..MAX_FLUSH_ROUNDS {
        let dirty = take_dirty(conn)?;
        if dirty.is_empty() {
            return Ok(());
        }
        let Some(mut account) = account::load(conn)? else {
            return Ok(());
        };
        let own = account::own_ids(conn, &account)?;
        let renumbered = capture_tags(conn, &mut account, &dirty.tags, now)?;
        for key in &dirty.settings {
            if !is_device_only(key) {
                let current = state::setting(conn, key)?;
                capture_simple(conn, &mut account, EntityKind::Setting, setting_id(key), current, now)?;
            }
        }
        for (from, to, date) in &dirty.rates {
            let current = state::rate(conn, from, to, date)?;
            let id = sync::ids::rate_id(from, to, date);
            capture_simple(conn, &mut account, EntityKind::Rate, id, current, now)?;
        }
        let resolution = resolve(&register::live_tags(conn)?);
        for id in &dirty.expenses {
            capture_expense(conn, &mut account, *id, &resolution, now)?;
        }
        account::save(conn, &account)?;
        for (from, to) in renumbered {
            follow_renumber(conn, &own, from, to, now)?;
        }
    }
    Err(StoreError::Corrupt)
}

/// Writes one local op: stamps it above the entity's winner, checks its size, then the register
/// row and the outbox row.
pub(crate) fn write_op(
    conn: &Connection,
    account: &mut Account,
    kind: EntityKind,
    id: Uuid,
    state: Option<Map<String, Value>>,
    now: DateTime<Utc>,
) -> Result<Payload, StoreError> {
    let winner = register::get(conn, kind, id)?.map(|row| row.hlc);
    let stamp = stamp_local(&account.hlc_last, millis(now), winner.as_ref())?;
    let payload = Payload { kind, id, hlc: stamp.op, state };
    check_size(&payload)?;
    account.hlc_last = stamp.last;
    register::put(conn, &payload)?;
    append_outbox(conn, account, &payload, now)?;
    Ok(payload)
}

/// Appends `payload` to the outbox with the next `device_seq` and a fresh `op_id`.
pub(crate) fn append_outbox(
    conn: &Connection,
    account: &mut Account,
    payload: &Payload,
    now: DateTime<Utc>,
) -> Result<(), StoreError> {
    let device_seq = i64::try_from(account.next_device_seq).map_err(|_| StoreError::Corrupt)?;
    conn.execute(
        &format!(
            "INSERT INTO sync_outbox (device_seq, op_id, kind, entity_id, hlc, payload, created_at)
             VALUES (?1, {}, ?2, ?3, ?4, ?5, ?6)",
            crate::db::UUID4_SQL
        ),
        params![
            device_seq,
            payload.kind.as_str(),
            payload.id.hyphenated().to_string(),
            payload.hlc.text(),
            payload.to_json(),
            now.to_rfc3339()
        ],
    )?;
    account.next_device_seq = account.next_device_seq.checked_add(1).ok_or(StoreError::Corrupt)?;
    Ok(())
}

fn overlay(current: Option<&Payload>, table: &Map<String, Value>) -> Map<String, Value> {
    let mut merged = current.and_then(|row| row.state.clone()).unwrap_or_default();
    for (field, value) in table {
        merged.insert(field.clone(), value.clone());
    }
    merged
}

fn same_fields(current: &Map<String, Value>, table: &Map<String, Value>, skip: &[&str]) -> bool {
    table
        .iter()
        .filter(|(field, _)| !skip.contains(&field.as_str()))
        .all(|(field, value)| current.get(field) == Some(value))
}

fn live(payload: Option<Payload>) -> Option<Payload> {
    payload.filter(|row| !row.is_tombstone())
}

fn capture_simple(
    conn: &Connection,
    account: &mut Account,
    kind: EntityKind,
    id: Uuid,
    table: Option<EntityState>,
    now: DateTime<Utc>,
) -> Result<(), StoreError> {
    let current = live(register::get(conn, kind, id)?);
    match (table, current) {
        (Some(table), current) => {
            if current
                .as_ref()
                .and_then(|row| row.state.as_ref())
                .is_some_and(|state| same_fields(state, &table.state, &[]))
            {
                return Ok(());
            }
            let merged = overlay(current.as_ref(), &table.state);
            write_op(conn, account, kind, id, Some(merged), now)?;
        }
        (None, Some(_)) => {
            write_op(conn, account, kind, id, None, now)?;
        }
        (None, None) => {}
    }
    Ok(())
}

/// The canonical, materialized tags an expense's `tags` list stands for (§7.4).
pub(crate) fn materialized_tags(tags: &[String], resolution: &TagResolution) -> BTreeSet<String> {
    tags.iter()
        .filter_map(|tag| sync::ids::parse_canonical(tag))
        .filter_map(|tag| resolution.canonical.get(&tag).copied())
        .filter(|canonical| resolution.numbers.contains_key(canonical))
        .map(|canonical| canonical.hyphenated().to_string())
        .collect()
}

pub(crate) fn tag_list(state: &Map<String, Value>) -> Vec<String> {
    state
        .get(field::TAGS)
        .and_then(Value::as_array)
        .map(|tags| tags.iter().filter_map(Value::as_str).map(str::to_string).collect())
        .unwrap_or_default()
}

fn capture_expense(
    conn: &Connection,
    account: &mut Account,
    id: Uuid,
    resolution: &TagResolution,
    now: DateTime<Utc>,
) -> Result<(), StoreError> {
    let current = live(register::get(conn, EntityKind::Expense, id)?);
    let Some((_, table)) = state::expense(conn, id)? else {
        if current.is_some() {
            write_op(conn, account, EntityKind::Expense, id, None, now)?;
        }
        return Ok(());
    };
    let table_tags: BTreeSet<String> = tag_list(&table.state).into_iter().collect();
    let kept_tags = current
        .as_ref()
        .and_then(|row| row.state.as_ref())
        .map(tag_list)
        .filter(|tags| materialized_tags(tags, resolution) == table_tags);
    if let (Some(row), Some(_)) = (&current, &kept_tags) {
        if row.state.as_ref().is_some_and(|state| same_fields(state, &table.state, &[field::TAGS])) {
            return Ok(());
        }
    }
    let mut merged = overlay(current.as_ref(), &table.state);
    if let Some(tags) = kept_tags {
        merged.insert(field::TAGS.into(), Value::from(tags));
    }
    write_op(conn, account, EntityKind::Expense, id, Some(merged), now)?;
    Ok(())
}

/// Captures dirty tags. A delete or rename of a canonical tag is applied to its live aliases too
/// (R-3). Returns the materialized number changes, for the tag-number settings.
fn capture_tags(
    conn: &Connection,
    account: &mut Account,
    dirty: &BTreeSet<Uuid>,
    now: DateTime<Utc>,
) -> Result<Vec<(i64, i64)>, StoreError> {
    let resolution = resolve(&register::live_tags(conn)?);
    let mut renumbered = Vec::new();
    for id in dirty {
        let current = live(register::get(conn, EntityKind::Tag, *id)?);
        let aliases = if resolution.is_canonical(*id) { resolution.aliases_of(*id) } else { Vec::new() };
        let Some(table) = state::tag(conn, *id)? else {
            if current.is_some() {
                write_op(conn, account, EntityKind::Tag, *id, None, now)?;
                for alias in aliases {
                    write_op(conn, account, EntityKind::Tag, alias, None, now)?;
                }
            }
            continue;
        };
        let new_number = table.state.get(field::NUMBER).and_then(Value::as_i64);
        let shown_number = resolution.numbers.get(id).copied();
        let unchanged = current
            .as_ref()
            .and_then(|row| row.state.as_ref())
            .is_some_and(|state| same_fields(state, &table.state, &[field::NUMBER]) && shown_number == new_number);
        if unchanged {
            continue;
        }
        let merged = overlay(current.as_ref(), &table.state);
        let old_name = current.as_ref().and_then(|row| row.text(field::NAME)).map(str::to_string);
        let new_name = table.state.get(field::NAME).and_then(Value::as_str).map(str::to_string);
        write_op(conn, account, EntityKind::Tag, *id, Some(merged), now)?;
        if old_name.is_some() && old_name != new_name {
            for alias in aliases {
                rename_alias(conn, account, alias, &table.state, now)?;
            }
        }
        if let (Some(from), Some(to)) = (shown_number, new_number) {
            if from != to {
                renumbered.push((from, to));
            }
        }
    }
    Ok(renumbered)
}

fn rename_alias(
    conn: &Connection,
    account: &mut Account,
    alias: Uuid,
    canonical: &Map<String, Value>,
    now: DateTime<Utc>,
) -> Result<(), StoreError> {
    let Some(row) = live(register::get(conn, EntityKind::Tag, alias)?) else {
        return Ok(());
    };
    let mut state = row.state.unwrap_or_default();
    for field_name in [field::NAME, field::UPDATED_AT] {
        if let Some(value) = canonical.get(field_name) {
            state.insert(field_name.into(), value.clone());
        }
    }
    write_op(conn, account, EntityKind::Tag, alias, Some(state), now)?;
    Ok(())
}

/// Rewrites tag number `from` to `to` in the tag-number settings this device last wrote itself
/// (its current or a former id), as local edits (§7.4).
pub(crate) fn follow_renumber(
    conn: &Connection,
    own: &[Uuid],
    from: i64,
    to: i64,
    now: DateTime<Utc>,
) -> Result<usize, StoreError> {
    let mut rewritten = 0usize;
    for key in TAG_NUMBER_KEYS {
        let Some(row) = live(register::get(conn, EntityKind::Setting, setting_id(key))?) else {
            continue;
        };
        if !own.contains(&row.hlc.device()) {
            continue;
        }
        let Some(current) = state::setting(conn, key)? else {
            continue;
        };
        let value = current.state.get(field::VALUE).and_then(Value::as_str).unwrap_or_default();
        if let Some(updated) = rewrite(key, value, from, to) {
            conn.execute(
                "UPDATE app_state SET value = ?2, updated_at = ?3 WHERE key = ?1",
                params![key, updated, now.to_rfc3339()],
            )?;
            rewritten = rewritten.saturating_add(1);
        }
    }
    Ok(rewritten)
}
