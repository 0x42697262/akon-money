//! A `.db` restore while signed in (§14.7, A4/R-2): a diff of logical rows through the normal
//! capture path, never a page copy, so the live register, `sync_account` and outbox stay intact and
//! the restored state wins on every device.

use std::collections::{BTreeMap, BTreeSet};

use chrono::{DateTime, Utc};
use rusqlite::{params, Connection, OptionalExtension, Row, TransactionBehavior};

use crate::error::{ErrorCode, StoreError};
use crate::sync::state::text_at;
use crate::sync::{account, capture};

struct CandidateTag {
    uuid: String,
    number: i64,
    name: String,
    color: String,
    category: String,
    is_transfer: i64,
    created_at: String,
    updated_at: String,
}

struct CandidateExpense {
    id: i64,
    uuid: String,
    amount_minor: i64,
    currency_code: String,
    currency_exponent: i64,
    notes: String,
    spent_at: String,
    created_at: String,
    updated_at: String,
    main_amount_minor: i64,
    main_currency_code: String,
    exchange_rate: String,
    rate_source: String,
    rate_date: String,
    tags: Vec<i64>,
}

fn tag_row(row: &Row) -> rusqlite::Result<CandidateTag> {
    Ok(CandidateTag {
        uuid: text_at(row, 0)?,
        number: row.get(1)?,
        name: text_at(row, 2)?,
        color: text_at(row, 3)?,
        category: text_at(row, 4)?,
        is_transfer: row.get(5)?,
        created_at: text_at(row, 6)?,
        updated_at: text_at(row, 7)?,
    })
}

fn expense_row(row: &Row) -> rusqlite::Result<CandidateExpense> {
    Ok(CandidateExpense {
        id: row.get(0)?,
        uuid: text_at(row, 1)?,
        amount_minor: row.get(2)?,
        currency_code: text_at(row, 3)?,
        currency_exponent: row.get(4)?,
        notes: text_at(row, 5)?,
        spent_at: text_at(row, 6)?,
        created_at: text_at(row, 7)?,
        updated_at: text_at(row, 8)?,
        main_amount_minor: row.get(9)?,
        main_currency_code: text_at(row, 10)?,
        exchange_rate: text_at(row, 11)?,
        rate_source: text_at(row, 12)?,
        rate_date: text_at(row, 13)?,
        tags: Vec::new(),
    })
}

fn candidate_tags(candidate: &Connection) -> Result<Vec<CandidateTag>, StoreError> {
    let mut statement = candidate
        .prepare("SELECT uuid, id, name, color, category, is_transfer, created_at, updated_at FROM tags ORDER BY id")?;
    let rows = statement.query_map([], tag_row)?;
    Ok(rows.collect::<rusqlite::Result<_>>()?)
}

fn candidate_expenses(candidate: &Connection) -> Result<Vec<CandidateExpense>, StoreError> {
    let mut links: BTreeMap<i64, Vec<i64>> = BTreeMap::new();
    let mut statement = candidate.prepare("SELECT expense_id, tag_id FROM expense_tags ORDER BY expense_id, tag_id")?;
    for row in statement.query_map([], |row| Ok((row.get::<_, i64>(0)?, row.get::<_, i64>(1)?)))? {
        let (expense, tag) = row?;
        links.entry(expense).or_default().push(tag);
    }
    let mut statement = candidate.prepare(
        "SELECT id, uuid, amount_minor, currency_code, currency_exponent, notes, spent_at, created_at, updated_at,
                main_amount_minor, main_currency_code, exchange_rate, rate_source, rate_date
         FROM expenses ORDER BY id",
    )?;
    let mut expenses = Vec::new();
    for row in statement.query_map([], expense_row)? {
        let mut expense = row?;
        expense.tags = links.remove(&expense.id).unwrap_or_default();
        expenses.push(expense);
    }
    Ok(expenses)
}

type Setting = (String, i64, String, String);
type Rate = (String, String, String, String, String, String);

fn candidate_settings(candidate: &Connection) -> Result<Vec<Setting>, StoreError> {
    let mut statement = candidate.prepare("SELECT key, version, value, updated_at FROM app_state ORDER BY key")?;
    let rows =
        statement.query_map([], |row| Ok((text_at(row, 0)?, row.get(1)?, text_at(row, 2)?, text_at(row, 3)?)))?;
    Ok(rows.collect::<rusqlite::Result<_>>()?)
}

fn candidate_rates(candidate: &Connection) -> Result<Vec<Rate>, StoreError> {
    let mut statement = candidate.prepare(
        "SELECT from_code, to_code, rate_date, rate, source, fetched_at FROM exchange_rates ORDER BY 1, 2, 3",
    )?;
    let rows = statement.query_map([], |row| {
        Ok((text_at(row, 0)?, text_at(row, 1)?, text_at(row, 2)?, text_at(row, 3)?, text_at(row, 4)?, text_at(row, 5)?))
    })?;
    Ok(rows.collect::<rusqlite::Result<_>>()?)
}

fn strings(conn: &Connection, sql: &str) -> Result<Vec<String>, StoreError> {
    let mut statement = conn.prepare(sql)?;
    let rows = statement.query_map([], |row| row.get::<_, String>(0))?;
    Ok(rows.collect::<rusqlite::Result<_>>()?)
}

/// Restores `candidate` (validated, migrated and repaired) into the signed-in `live` database as
/// one local edit (§14.7 steps 3–6). Rows are matched by entity UUID when the candidate is a v8
/// file of this account, otherwise by natural key (tag name, setting key, rate key, local expense
/// id). Capture writes an op only for rows that differ, upserts before tombstones; a bump that
/// reaches the local limit fails the whole restore (`SyncClockPoisoned`). A candidate tag with a
/// negative number is refused (`TagIdNegative`): a tag number syncs as `i64 >= 0` (§4). Live tags
/// with negative numbers (an old database) are parked below every number in play, so they never
/// collide.
pub(crate) fn restore_as_diff(
    live: &mut Connection,
    candidate: &Connection,
    now: DateTime<Utc>,
) -> Result<(), StoreError> {
    let candidate_account: Option<String> =
        candidate.query_row("SELECT account_id FROM sync_account", [], |row| row.get(0)).optional()?;
    let tags = candidate_tags(candidate)?;
    if tags.iter().any(|tag| tag.number < 0) {
        return Err(StoreError::Validation(ErrorCode::TagIdNegative));
    }
    let expenses = candidate_expenses(candidate)?;
    let settings = candidate_settings(candidate)?;
    let rates = candidate_rates(candidate)?;

    let tx = live.transaction_with_behavior(TransactionBehavior::Immediate)?;
    let account = account::load(&tx)?.ok_or(StoreError::Corrupt)?;
    let by_uuid = candidate_account.as_deref() == Some(account.account_id.hyphenated().to_string().as_str());
    tx.execute_batch("PRAGMA defer_foreign_keys = ON;")?;
    restore_tags(&tx, &tags, by_uuid)?;
    restore_expenses(&tx, &expenses, by_uuid)?;
    restore_settings(&tx, &settings)?;
    restore_rates(&tx, &rates)?;
    capture::flush(&tx, now)?;
    tx.commit()?;
    Ok(())
}

fn restore_tags(conn: &Connection, tags: &[CandidateTag], by_uuid: bool) -> Result<(), StoreError> {
    let live: BTreeMap<String, (String, i64)> = {
        let mut statement = conn.prepare("SELECT name, uuid, id FROM tags")?;
        let rows =
            statement.query_map([], |row| Ok((text_at(row, 0)?, (row.get::<_, String>(1)?, row.get::<_, i64>(2)?))))?;
        rows.collect::<rusqlite::Result<_>>()?
    };
    let live_numbers: BTreeMap<String, i64> = live.values().cloned().collect();
    let mut targets: Vec<Option<String>> =
        tags.iter().map(|tag| (by_uuid && live_numbers.contains_key(&tag.uuid)).then(|| tag.uuid.clone())).collect();
    let mut claimed: BTreeSet<String> = targets.iter().flatten().cloned().collect();
    for (tag, target) in tags.iter().zip(targets.iter_mut()) {
        if target.is_some() {
            continue;
        }
        if let Some((uuid, _)) = live.get(&tag.name).filter(|(uuid, _)| !claimed.contains(uuid)) {
            claimed.insert(uuid.clone());
            *target = Some(uuid.clone());
        }
    }
    let matched: BTreeSet<&String> = targets.iter().flatten().collect();
    for uuid in live_numbers.keys().filter(|uuid| !matched.contains(uuid)) {
        conn.execute("DELETE FROM tags WHERE uuid = ?1", [uuid])?;
    }
    let lowest = live_numbers.values().chain(tags.iter().map(|tag| &tag.number)).copied().min().unwrap_or_default();
    let mut temporary: i64 = lowest.min(0).checked_sub(1).ok_or(StoreError::Corrupt)?;
    let mut moved: BTreeMap<String, i64> = BTreeMap::new();
    for uuid in &matched {
        let old = live_numbers.get(*uuid).copied().unwrap_or_default();
        conn.execute(
            "UPDATE tags SET id = ?2, name = ?3 WHERE uuid = ?1",
            params![uuid, temporary, format!("\u{0}{uuid}")],
        )?;
        conn.execute("UPDATE expense_tags SET tag_id = ?2 WHERE tag_id = ?1", params![old, temporary])?;
        moved.insert((*uuid).clone(), temporary);
        temporary = temporary.checked_sub(1).ok_or(StoreError::Corrupt)?;
    }
    for (tag, target) in tags.iter().zip(&targets) {
        let values =
            params![tag.number, tag.name, tag.color, tag.category, tag.is_transfer, tag.created_at, tag.updated_at];
        match target {
            Some(uuid) => {
                conn.execute(
                    "UPDATE tags SET id = ?1, name = ?2, color = ?3, category = ?4, is_transfer = ?5, created_at = ?6,
                         updated_at = ?7
                     WHERE uuid = ?8",
                    params![
                        tag.number,
                        tag.name,
                        tag.color,
                        tag.category,
                        tag.is_transfer,
                        tag.created_at,
                        tag.updated_at,
                        uuid
                    ],
                )?;
                if let Some(temporary) = moved.get(uuid) {
                    conn.execute(
                        "UPDATE expense_tags SET tag_id = ?2 WHERE tag_id = ?1",
                        params![temporary, tag.number],
                    )?;
                }
            }
            None => {
                conn.execute(
                    "INSERT INTO tags (id, name, color, category, is_transfer, created_at, updated_at)
                     VALUES (?1, ?2, ?3, ?4, ?5, ?6, ?7)",
                    values,
                )?;
                if by_uuid && !tag.uuid.is_empty() {
                    conn.execute("UPDATE tags SET uuid = ?2 WHERE id = ?1", params![tag.number, tag.uuid])?;
                }
            }
        }
    }
    Ok(())
}

fn restore_expenses(conn: &Connection, expenses: &[CandidateExpense], by_uuid: bool) -> Result<(), StoreError> {
    let live: BTreeMap<String, i64> = {
        let mut statement = conn.prepare("SELECT uuid, id FROM expenses")?;
        let rows = statement.query_map([], |row| Ok((row.get::<_, String>(0)?, row.get::<_, i64>(1)?)))?;
        rows.collect::<rusqlite::Result<_>>()?
    };
    let live_ids: BTreeSet<i64> = live.values().copied().collect();
    let targets: Vec<Option<i64>> = expenses
        .iter()
        .map(|expense| {
            if by_uuid {
                live.get(&expense.uuid).copied()
            } else {
                live_ids.contains(&expense.id).then_some(expense.id)
            }
        })
        .collect();
    let matched: BTreeSet<i64> = targets.iter().flatten().copied().collect();
    for id in live_ids.iter().filter(|id| !matched.contains(id)) {
        conn.execute("DELETE FROM expenses WHERE id = ?1", [id])?;
    }
    let mut taken = matched.clone();
    for (expense, target) in expenses.iter().zip(&targets) {
        let local_id = match target {
            Some(id) => {
                conn.execute(
                    "UPDATE expenses SET amount_minor = ?2, currency_code = ?3, currency_exponent = ?4, notes = ?5,
                         spent_at = ?6, created_at = ?7, updated_at = ?8, main_amount_minor = ?9, main_currency_code = ?10,
                         exchange_rate = ?11, rate_source = ?12, rate_date = ?13
                     WHERE id = ?1",
                    params![
                        id,
                        expense.amount_minor,
                        expense.currency_code,
                        expense.currency_exponent,
                        expense.notes,
                        expense.spent_at,
                        expense.created_at,
                        expense.updated_at,
                        expense.main_amount_minor,
                        expense.main_currency_code,
                        expense.exchange_rate,
                        expense.rate_source,
                        expense.rate_date
                    ],
                )?;
                *id
            }
            None => {
                let explicit = (!taken.contains(&expense.id)).then_some(expense.id);
                let uuid =
                    (by_uuid && !expense.uuid.is_empty() && !live.contains_key(&expense.uuid)).then_some(&expense.uuid);
                conn.execute(
                    "INSERT INTO expenses (id, uuid, amount_minor, currency_code, currency_exponent, notes, spent_at,
                         created_at, updated_at, main_amount_minor, main_currency_code, exchange_rate, rate_source, rate_date)
                     VALUES (?1, ?2, ?3, ?4, ?5, ?6, ?7, ?8, ?9, ?10, ?11, ?12, ?13, ?14)",
                    params![
                        explicit,
                        uuid,
                        expense.amount_minor,
                        expense.currency_code,
                        expense.currency_exponent,
                        expense.notes,
                        expense.spent_at,
                        expense.created_at,
                        expense.updated_at,
                        expense.main_amount_minor,
                        expense.main_currency_code,
                        expense.exchange_rate,
                        expense.rate_source,
                        expense.rate_date
                    ],
                )?;
                let id = conn.last_insert_rowid();
                taken.insert(id);
                id
            }
        };
        let current: Vec<i64> = {
            let mut statement =
                conn.prepare("SELECT tag_id FROM expense_tags WHERE expense_id = ?1 ORDER BY tag_id")?;
            let rows = statement.query_map([local_id], |row| row.get(0))?;
            rows.collect::<rusqlite::Result<_>>()?
        };
        if current != expense.tags {
            conn.execute("DELETE FROM expense_tags WHERE expense_id = ?1", [local_id])?;
            for tag in &expense.tags {
                conn.execute(
                    "INSERT OR IGNORE INTO expense_tags (expense_id, tag_id) VALUES (?1, ?2)",
                    params![local_id, tag],
                )?;
            }
        }
    }
    Ok(())
}

fn restore_settings(conn: &Connection, settings: &[Setting]) -> Result<(), StoreError> {
    let wanted: BTreeSet<&str> = settings.iter().map(|(key, ..)| key.as_str()).collect();
    for key in strings(conn, "SELECT key FROM app_state")? {
        if !wanted.contains(key.as_str()) {
            conn.execute("DELETE FROM app_state WHERE key = ?1", [&key])?;
        }
    }
    for (key, version, value, updated_at) in settings {
        conn.execute(
            "INSERT INTO app_state (key, version, value, updated_at) VALUES (?1, ?2, ?3, ?4)
             ON CONFLICT(key) DO UPDATE SET version = excluded.version, value = excluded.value, updated_at = excluded.updated_at
             WHERE version IS NOT excluded.version OR value IS NOT excluded.value OR updated_at IS NOT excluded.updated_at",
            params![key, version, value, updated_at],
        )?;
    }
    Ok(())
}

fn restore_rates(conn: &Connection, rates: &[Rate]) -> Result<(), StoreError> {
    let wanted: BTreeSet<(&str, &str, &str)> =
        rates.iter().map(|(from, to, date, ..)| (from.as_str(), to.as_str(), date.as_str())).collect();
    let live: Vec<(String, String, String)> = {
        let mut statement = conn.prepare("SELECT from_code, to_code, rate_date FROM exchange_rates")?;
        let rows = statement.query_map([], |row| Ok((text_at(row, 0)?, text_at(row, 1)?, text_at(row, 2)?)))?;
        rows.collect::<rusqlite::Result<_>>()?
    };
    for (from, to, date) in &live {
        if !wanted.contains(&(from.as_str(), to.as_str(), date.as_str())) {
            conn.execute(
                "DELETE FROM exchange_rates WHERE from_code = ?1 AND to_code = ?2 AND rate_date = ?3",
                params![from, to, date],
            )?;
        }
    }
    for (from, to, date, rate, source, fetched_at) in rates {
        conn.execute(
            "INSERT INTO exchange_rates (from_code, to_code, rate_date, rate, source, fetched_at) VALUES (?1, ?2, ?3, ?4, ?5, ?6)
             ON CONFLICT(from_code, to_code, rate_date) DO UPDATE SET rate = excluded.rate, source = excluded.source,
                 fetched_at = excluded.fetched_at
             WHERE rate IS NOT excluded.rate OR source IS NOT excluded.source OR fetched_at IS NOT excluded.fetched_at",
            params![from, to, date, rate, source, fetched_at],
        )?;
    }
    Ok(())
}
