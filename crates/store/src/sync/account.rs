//! This device's sync state (`sync_account`, §8) and the local part of sign-up (§14.2 step 5).

use chrono::{DateTime, Utc};
use rusqlite::{params, Connection, OptionalExtension, TransactionBehavior};
use sync::hlc::{stamp_local, Hlc};
use sync::Uuid;

use crate::error::StoreError;
use crate::sync::{capture, millis, register};

/// The `sync_account` row. Holds no secrets.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct Account {
    pub account_id: Uuid,
    pub device_id: Uuid,
    pub key_epoch: u32,
    pub hlc_last: Hlc,
    pub next_device_seq: u64,
    pub pulled_seq: u64,
    pub snapshot_id: Option<String>,
    pub snapshot_base_seq: u64,
}

fn uuid_of(text: &str) -> Result<Uuid, StoreError> {
    sync::ids::parse_canonical(text).ok_or(StoreError::Corrupt)
}

fn count_of(value: i64) -> u64 {
    u64::try_from(value).unwrap_or_default()
}

fn stored_count(value: u64) -> i64 {
    i64::try_from(value).unwrap_or(i64::MAX)
}

/// The account row, or `None` before sign-up and after sign-out.
pub fn load(conn: &Connection) -> Result<Option<Account>, StoreError> {
    let row = conn
        .query_row(
            "SELECT account_id, device_id, key_epoch, hlc_last, next_device_seq, pulled_seq, snapshot_id,
                    snapshot_base_seq
             FROM sync_account",
            [],
            |row| {
                Ok((
                    row.get::<_, String>(0)?,
                    row.get::<_, String>(1)?,
                    row.get::<_, i64>(2)?,
                    row.get::<_, String>(3)?,
                    row.get::<_, i64>(4)?,
                    row.get::<_, i64>(5)?,
                    row.get::<_, Option<String>>(6)?,
                    row.get::<_, i64>(7)?,
                ))
            },
        )
        .optional()?;
    let Some((account, device, epoch, hlc, next_seq, pulled, snapshot_id, base)) = row else {
        return Ok(None);
    };
    Ok(Some(Account {
        account_id: uuid_of(&account)?,
        device_id: uuid_of(&device)?,
        key_epoch: u32::try_from(epoch).unwrap_or_default(),
        hlc_last: Hlc::parse(&hlc).ok_or(StoreError::Corrupt)?,
        next_device_seq: count_of(next_seq),
        pulled_seq: count_of(pulled),
        snapshot_id,
        snapshot_base_seq: count_of(base),
    }))
}

/// Writes the account row back.
pub(crate) fn save(conn: &Connection, account: &Account) -> Result<(), StoreError> {
    conn.execute(
        "UPDATE sync_account SET account_id = ?1, device_id = ?2, key_epoch = ?3, hlc_last = ?4,
             next_device_seq = ?5, pulled_seq = ?6, snapshot_id = ?7, snapshot_base_seq = ?8",
        params![
            account.account_id.hyphenated().to_string(),
            account.device_id.hyphenated().to_string(),
            account.key_epoch,
            account.hlc_last.text(),
            stored_count(account.next_device_seq),
            stored_count(account.pulled_seq),
            account.snapshot_id,
            stored_count(account.snapshot_base_seq),
        ],
    )?;
    Ok(())
}

/// Sets the database head mark to `head_seq`: the mark belongs to `sync_account.key_epoch`, so every
/// change of epoch (a rotation, a reset, a re-join into a new epoch) restarts it at that epoch's head
/// in the same transaction (§14.7; gate B round 1, H1).
pub(crate) fn restart_head_mark(conn: &Connection, head_seq: u64) -> Result<(), StoreError> {
    conn.execute("UPDATE sync_account SET head_high_water = ?1", [stored_count(head_seq)])?;
    Ok(())
}

/// Raises the database head mark to at least `head_seq` (a pulled page's head, an acknowledged seq).
pub(crate) fn raise_head_mark(conn: &Connection, head_seq: u64) -> Result<(), StoreError> {
    conn.execute("UPDATE sync_account SET head_high_water = max(head_high_water, ?1)", [stored_count(head_seq)])?;
    Ok(())
}

/// This device's current and former ids, for the "own writes" rules (§7.4, §7.5).
pub fn own_ids(conn: &Connection, account: &Account) -> Result<Vec<Uuid>, StoreError> {
    let mut statement = conn.prepare("SELECT device_id FROM sync_former_ids")?;
    let former = statement.query_map([], |row| row.get::<_, String>(0))?.collect::<rusqlite::Result<Vec<_>>>()?;
    let mut ids = vec![account.device_id];
    for text in former {
        ids.push(uuid_of(&text)?);
    }
    Ok(ids)
}

/// The local part of sign-up (§14.2 step 5): creates `sync_account` and fills the register with
/// one row per expense, tag, saved rate and synced setting, each stamped by §3 rule 1. Nothing goes
/// to the outbox; the first snapshot carries the state.
pub fn sign_up(conn: &mut Connection, account_id: Uuid, device_id: Uuid, now: DateTime<Utc>) -> Result<(), StoreError> {
    let tx = conn.transaction_with_behavior(TransactionBehavior::Immediate)?;
    tx.execute(
        "INSERT INTO sync_account (singleton, account_id, device_id, hlc_last) VALUES (1, ?1, ?2, ?3)",
        params![account_id.hyphenated().to_string(), device_id.hyphenated().to_string(), Hlc::zero(device_id).text()],
    )?;
    let mut account = load(&tx)?.ok_or(StoreError::Corrupt)?;
    let now_ms = millis(now);
    for state in capture::current_states(&tx)? {
        let stamp = stamp_local(&account.hlc_last, now_ms, None)?;
        account.hlc_last = stamp.last;
        let payload = state.into_payload(stamp.op);
        capture::check_size(&payload)?;
        register::put(&tx, &payload)?;
    }
    save(&tx, &account)?;
    tx.execute("DELETE FROM sync_pending_identity", [])?;
    tx.commit()?;
    Ok(())
}

/// Whether this database holds data a join would replace (§14.3): an expense, a saved rate or a
/// synced setting, or tags other than an untouched starter set (a custom, renamed, recolored, moved
/// or deleted tag). A fresh install's starter tags, its default category order (ADR 0033) and
/// device-only settings do not count.
pub fn holds_data(conn: &Connection) -> Result<bool, StoreError> {
    let rows: i64 =
        conn.query_row("SELECT (SELECT COUNT(*) FROM expenses) + (SELECT COUNT(*) FROM exchange_rates)", [], |row| {
            row.get(0)
        })?;
    if rows > 0 || !crate::db::tags_are_seed(conn)? {
        return Ok(true);
    }
    let default_categories = crate::starter::default_categories_value()?;
    let mut statement = conn.prepare("SELECT key, value FROM app_state")?;
    let rows = statement
        .query_map([], |row| Ok((row.get::<_, String>(0)?, row.get::<_, String>(1)?)))?
        .collect::<rusqlite::Result<Vec<_>>>()?;
    Ok(rows.iter().any(|(key, value)| {
        !crate::sync::state::is_device_only(key)
            && !(key == crate::starter::CATEGORIES_KEY && *value == default_categories)
    }))
}

/// Every entity whose payload would be too large to sync (§8, §21 L13), with the setting key when it
/// is a setting, so the app can name it before a sign-up.
pub fn oversized(conn: &Connection) -> Result<Vec<(sync::kind::EntityKind, Option<String>)>, StoreError> {
    let stamp = Hlc::zero(Uuid::nil());
    let mut found = Vec::new();
    for state in capture::current_states(conn)? {
        let key = state.state.get(sync::payload::state::KEY).and_then(|value| value.as_str()).map(str::to_string);
        let kind = state.kind;
        if capture::check_size(&state.into_payload(stamp)).is_err() {
            found.push((kind, key.filter(|_| kind == sync::kind::EntityKind::Setting)));
        }
    }
    Ok(found)
}
