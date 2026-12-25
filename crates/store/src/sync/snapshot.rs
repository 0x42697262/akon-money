//! Snapshots (§11): build the plaintext document from the register and the held ops, load one
//! (a new device, `410`, a join), and prune what a committed snapshot covers.

use std::collections::BTreeMap;

use chrono::{DateTime, Utc};
use rusqlite::{params, Connection, TransactionBehavior};
use sync::constants::{FORMAT_VERSION, SNAPSHOT_FORMAT};
use sync::envelope::OpHeader;
use sync::error::{SyncError, TamperCheck};
use sync::hlc::Hlc;
use sync::ids::parse_canonical;
use sync::keys::EpochKeys;
use sync::marks::Marks;
use sync::padding::pad;
use sync::snapshot::{bound_held, hex_decode, hex_encode, HeldEntry, Snapshot, SnapshotEntity};
use sync::snapshot_crypto::{open_snapshot, SnapshotPlace};
use sync::validate::{classify_body, classify_json};
use sync::Uuid;

use crate::error::StoreError;
use crate::sync::account::{self, Account};
use crate::sync::apply::{apply_payload, finish, PageReport, PullContext};
use crate::sync::materialize::Previous;
use crate::sync::outbox::raise_device_seq;
use crate::sync::rules::StoreRules;
use crate::sync::state::is_device_only;

const SNAPSHOT_ENTITY_PREFIX: &str = "snapshot-entity:";

/// The snapshot of this device's register: every register row (tombstones and unknown fields
/// included), the acknowledged device seqs and the held ops, bounded (`rotation` drops every
/// invalid-value entry).
pub fn build(conn: &Connection, rotation: bool) -> Result<Snapshot, StoreError> {
    let account = account::load(conn)?.ok_or(StoreError::Corrupt)?;
    let mut entities = Vec::new();
    let mut statement = conn.prepare("SELECT payload FROM sync_entity ORDER BY kind, id")?;
    for json in statement.query_map([], |row| row.get::<_, String>(0))? {
        let payload = serde_json::from_str(&json?).map_err(|_| StoreError::Corrupt)?;
        entities.push(SnapshotEntity { format_version: FORMAT_VERSION, payload });
    }
    let mut device_seqs = BTreeMap::new();
    let mut statement = conn.prepare("SELECT device_id, last_device_seq FROM sync_device_seq ORDER BY device_id")?;
    for row in statement.query_map([], |row| Ok((row.get::<_, String>(0)?, row.get::<_, i64>(1)?)))? {
        let (device, seq) = row?;
        device_seqs.insert(device, u64::try_from(seq).unwrap_or_default());
    }
    let mut held = Vec::new();
    let mut statement = conn.prepare(
        "SELECT op_id, device_id, format_version, body, NULL FROM sync_pending
         UNION ALL
         SELECT op_id, COALESCE(device_id, ''), COALESCE(format_version, 0), body, validation_version FROM sync_rejected
         WHERE body IS NOT NULL
         ORDER BY 1",
    )?;
    let rows = statement.query_map([], |row| {
        Ok(HeldEntry {
            op_id: row.get(0)?,
            device_id: row.get(1)?,
            format_version: row.get(2)?,
            body: hex_encode(&row.get::<_, Vec<u8>>(3)?),
            validation_version: row.get(4)?,
        })
    })?;
    for entry in rows {
        held.push(entry?);
    }
    Ok(Snapshot {
        snapshot_format: SNAPSHOT_FORMAT,
        account_id: account.account_id.hyphenated().to_string(),
        key_epoch: account.key_epoch,
        base_seq: account.pulled_seq,
        device_seqs,
        entities,
        held: bound_held(held, rotation),
    })
}

fn own_covered_seq(snapshot: &Snapshot, account: &Account) -> i64 {
    let seq = snapshot.device_seqs.get(&account.device_id.hyphenated().to_string()).copied().unwrap_or_default();
    i64::try_from(seq).unwrap_or(i64::MAX)
}

/// After the server committed `snapshot` as `snapshot_id`: prunes the own ops it covers (§11).
pub fn committed(conn: &mut Connection, snapshot_id: &str, snapshot: &Snapshot) -> Result<(), StoreError> {
    let tx = conn.transaction_with_behavior(TransactionBehavior::Immediate)?;
    let mut account = account::load(&tx)?.ok_or(StoreError::Corrupt)?;
    tx.execute("DELETE FROM sync_own_ops WHERE device_seq <= ?1", [own_covered_seq(snapshot, &account)])?;
    account.snapshot_id = Some(snapshot_id.to_string());
    account.snapshot_base_seq = snapshot.base_seq;
    account::save(&tx, &account)?;
    tx.commit()?;
    Ok(())
}

/// The server already holds this device's own snapshot `snapshot_id` at `base_seq`: its commit
/// went through but the answer was lost (§14.2). Records it as committed, as [`committed`] would
/// have, without touching the register or the outbox; this device's first snapshot covers none of
/// its own ops, so there is nothing to prune.
pub fn adopt_committed(conn: &mut Connection, snapshot_id: &str, base_seq: u64) -> Result<(), StoreError> {
    let tx = conn.transaction_with_behavior(TransactionBehavior::Immediate)?;
    let mut account = account::load(&tx)?.ok_or(StoreError::Corrupt)?;
    account.snapshot_id = Some(snapshot_id.to_string());
    account.snapshot_base_seq = base_seq;
    account::save(&tx, &account)?;
    tx.commit()?;
    Ok(())
}

/// TEST ONLY (feature `plaintext-sync`): the app loads through [`load_sealed`].
///
/// Loads a snapshot into the live register (a `410` or a fresh start, §11): every entity and held
/// op goes through §7.3, device seqs and the cursor move to the snapshot's, and the outbox and own
/// ops it covers are deleted.
#[cfg(any(test, feature = "plaintext-sync"))]
pub fn load(
    conn: &mut Connection,
    snapshot: &Snapshot,
    snapshot_id: &str,
    context: &PullContext,
    now: DateTime<Utc>,
) -> Result<PageReport, StoreError> {
    load_opened(conn, snapshot, snapshot_id, context, now)
}

fn load_opened(
    conn: &mut Connection,
    snapshot: &Snapshot,
    snapshot_id: &str,
    context: &PullContext,
    now: DateTime<Utc>,
) -> Result<PageReport, StoreError> {
    let tx = conn.transaction_with_behavior(TransactionBehavior::Immediate)?;
    let mut account = account::load(&tx)?.ok_or(StoreError::Corrupt)?;
    check_snapshot(&account, snapshot)?;
    let mut previous = Previous::new();
    let mut report = PageReport::default();
    load_into(&tx, &mut account, snapshot, &mut previous, &mut report, now)?;
    let covered = own_covered_seq(snapshot, &account);
    tx.execute("DELETE FROM sync_outbox WHERE device_seq <= ?1", [covered])?;
    tx.execute("DELETE FROM sync_own_ops WHERE device_seq <= ?1", [covered])?;
    account.pulled_seq = snapshot.base_seq;
    account.snapshot_id = Some(snapshot_id.to_string());
    account.snapshot_base_seq = snapshot.base_seq;
    account::save(&tx, &account)?;
    finish(&tx, &previous, context, now, &mut report)?;
    tx.commit()?;
    Ok(report)
}

/// Loads an encrypted snapshot (§11): the snapshot mark first (an older snapshot served again is
/// `Rollback`), then every chunk's AEAD (`Aead`) and the document's place (`Header`), then
/// [`load`]. Returns the raised marks for the marks file.
pub fn load_sealed(
    conn: &mut Connection,
    chunks: &[Vec<u8>],
    place: &SnapshotPlace,
    keys: &EpochKeys,
    marks: &Marks,
    context: &PullContext,
    now: DateTime<Utc>,
) -> Result<(PageReport, Marks), StoreError> {
    let merged = {
        let account = account::load(conn)?.ok_or(StoreError::Corrupt)?;
        if place.key_epoch > account.key_epoch {
            return Err(SyncError::KeyEpochChanged.into());
        }
        if place.account_id != account.account_id {
            return Err(SyncError::TamperSuspected { check: TamperCheck::Header }.into());
        }
        marks.merged(&crate::sync::apply::database_marks(conn, &account)?)
    };
    merged.check_snapshot(place.key_epoch, place.base_seq)?;
    let snapshot = open_snapshot(keys, place, chunks)?;
    let report = load_opened(conn, &snapshot, &place.snapshot_id.hyphenated().to_string(), context, now)?;
    let mut raised = merged;
    raised.raise_snapshot(place.key_epoch, place.base_seq);
    Ok((report, raised))
}

/// The join of §14.3 from an encrypted snapshot: the snapshot mark of this account (a fresh
/// install has none), then every chunk's AEAD and the document's place, then [`join`]. Returns
/// the marks to write to the marks file.
#[allow(clippy::too_many_arguments)]
pub fn join_sealed(
    conn: &mut Connection,
    account_id: Uuid,
    device_id: Uuid,
    chunks: &[Vec<u8>],
    place: &SnapshotPlace,
    keys: &EpochKeys,
    marks: &Marks,
    context: &PullContext,
    now: DateTime<Utc>,
) -> Result<(PageReport, Marks), StoreError> {
    if place.account_id != account_id {
        return Err(SyncError::TamperSuspected { check: TamperCheck::Header }.into());
    }
    marks.check_snapshot(place.key_epoch, place.base_seq)?;
    let snapshot = open_snapshot(keys, place, chunks)?;
    let report =
        join_opened(conn, account_id, device_id, &snapshot, &place.snapshot_id.hyphenated().to_string(), context, now)?;
    let mut raised = *marks;
    raised.raise_snapshot(place.key_epoch, place.base_seq);
    raised.raise_head(place.key_epoch, place.base_seq);
    Ok((report, raised))
}

fn check_snapshot(account: &Account, snapshot: &Snapshot) -> Result<(), StoreError> {
    if snapshot.snapshot_format != SNAPSHOT_FORMAT {
        return Err(SyncError::AppTooOld.into());
    }
    if snapshot.key_epoch > account.key_epoch {
        return Err(SyncError::KeyEpochChanged.into());
    }
    if snapshot.key_epoch < account.key_epoch {
        return Err(SyncError::TamperSuspected { check: TamperCheck::Rollback }.into());
    }
    if parse_canonical(&snapshot.account_id) != Some(account.account_id) {
        return Err(SyncError::TamperSuspected { check: TamperCheck::Header }.into());
    }
    Ok(())
}

/// TEST ONLY (feature `plaintext-sync`): the app joins through [`join_sealed`].
///
/// The join of §14.3 (signing in to another account, or a device with no sync data): every synced
/// table is replaced by the snapshot's state; device-only settings stay. The caller has written the
/// automatic backup first.
#[cfg(any(test, feature = "plaintext-sync"))]
pub fn join(
    conn: &mut Connection,
    account_id: Uuid,
    device_id: Uuid,
    snapshot: &Snapshot,
    snapshot_id: &str,
    context: &PullContext,
    now: DateTime<Utc>,
) -> Result<PageReport, StoreError> {
    join_opened(conn, account_id, device_id, snapshot, snapshot_id, context, now)
}

fn join_opened(
    conn: &mut Connection,
    account_id: Uuid,
    device_id: Uuid,
    snapshot: &Snapshot,
    snapshot_id: &str,
    context: &PullContext,
    now: DateTime<Utc>,
) -> Result<PageReport, StoreError> {
    let tx = conn.transaction_with_behavior(TransactionBehavior::Immediate)?;
    clear_sync_tables(&tx)?;
    tx.execute(
        "INSERT INTO sync_account (singleton, account_id, device_id, hlc_last) VALUES (1, ?1, ?2, ?3)",
        params![account_id.hyphenated().to_string(), device_id.hyphenated().to_string(), Hlc::zero(device_id).text()],
    )?;
    let mut account = account::load(&tx)?.ok_or(StoreError::Corrupt)?;
    account.key_epoch = snapshot.key_epoch;
    check_snapshot(&account, snapshot)?;
    tx.execute_batch("DELETE FROM expenses; DELETE FROM tags; DELETE FROM exchange_rates;")?;
    let mut statement = tx.prepare("SELECT key FROM app_state")?;
    let keys = statement.query_map([], |row| row.get::<_, String>(0))?.collect::<rusqlite::Result<Vec<_>>>()?;
    drop(statement);
    for key in keys.iter().filter(|key| !is_device_only(key)) {
        tx.execute("DELETE FROM app_state WHERE key = ?1", [key])?;
    }
    let mut previous = Previous::new();
    let mut report = PageReport::default();
    load_into(&tx, &mut account, snapshot, &mut previous, &mut report, now)?;
    account.pulled_seq = snapshot.base_seq;
    account.snapshot_id = Some(snapshot_id.to_string());
    account.snapshot_base_seq = snapshot.base_seq;
    account::save(&tx, &account)?;
    finish(&tx, &previous, context, now, &mut report)?;
    tx.commit()?;
    Ok(report)
}

/// Empties every `sync_*` table (sign-out, an identity mismatch, the start of a join).
pub(crate) fn clear_sync_tables(conn: &Connection) -> Result<(), StoreError> {
    conn.execute_batch(
        "DELETE FROM sync_account; DELETE FROM sync_entity; DELETE FROM sync_outbox; DELETE FROM sync_device_seq;
         DELETE FROM sync_former_ids; DELETE FROM sync_pending_identity; DELETE FROM sync_own_ops;
         DELETE FROM sync_pending; DELETE FROM sync_rejected; DELETE FROM sync_rejoin_stage;
         DELETE FROM sync_rejoin_stage_state; DELETE FROM sync_rejoin_stage_device_seq;
         DELETE FROM sync_rejoin_stage_pending; DELETE FROM sync_rejoin_stage_rejected; DELETE FROM sync_dirty;",
    )?;
    Ok(())
}

fn entity_op_id(payload_json: &str) -> Uuid {
    sync::ids::setting_id(&format!("{SNAPSHOT_ENTITY_PREFIX}{payload_json}"))
}

fn load_into(
    conn: &Connection,
    account: &mut Account,
    snapshot: &Snapshot,
    previous: &mut Previous,
    report: &mut PageReport,
    now: DateTime<Utc>,
) -> Result<(), StoreError> {
    let account_id = account.account_id;
    let key_epoch = account.key_epoch;
    let mut loading = Loading { account, previous, report };
    for entity in &snapshot.entities {
        let json = entity.payload.to_string();
        let outcome = classify_json(entity.format_version, None, &json, &StoreRules);
        let author = entity
            .payload
            .get(sync::payload::fields::HLC)
            .and_then(serde_json::Value::as_str)
            .and_then(Hlc::parse)
            .map_or(Uuid::nil(), |hlc| hlc.device());
        let header = OpHeader {
            format_version: entity.format_version,
            account_id,
            op_id: entity_op_id(&json),
            device_id: author,
            device_seq: 0,
            key_epoch,
        };
        let body = pad(json.as_bytes()).ok_or(StoreError::Corrupt)?;
        hold_or_apply(conn, &mut loading, &header, &body, outcome, now)?;
    }
    for entry in &snapshot.held {
        let body = hex_decode(&entry.body).ok_or(StoreError::Corrupt)?;
        let author = parse_canonical(&entry.device_id);
        let outcome = classify_body(entry.format_version, author, &body, &StoreRules);
        let header = OpHeader {
            format_version: entry.format_version,
            account_id,
            op_id: parse_canonical(&entry.op_id).ok_or(StoreError::Corrupt)?,
            device_id: author.unwrap_or(Uuid::nil()),
            device_seq: 0,
            key_epoch,
        };
        hold_or_apply(conn, &mut loading, &header, &body, outcome, now)?;
    }
    for (device, seq) in &snapshot.device_seqs {
        let device = parse_canonical(device).ok_or(StoreError::Corrupt)?;
        raise_device_seq(conn, device, i64::try_from(*seq).map_err(|_| StoreError::Corrupt)?)?;
    }
    Ok(())
}

struct Loading<'state> {
    account: &'state mut Account,
    previous: &'state mut Previous,
    report: &'state mut PageReport,
}

fn hold_or_apply(
    conn: &Connection,
    loading: &mut Loading,
    header: &OpHeader,
    body: &[u8],
    outcome: sync::validate::Outcome,
    now: DateTime<Utc>,
) -> Result<(), StoreError> {
    let report = &mut *loading.report;
    use sync::validate::Outcome;
    let op_id = header.op_id.hyphenated().to_string();
    let device_id = header.device_id.hyphenated().to_string();
    match outcome {
        Outcome::Applied(payload) => {
            apply_payload(conn, loading.account, loading.previous, payload, now)?;
            report.applied = report.applied.saturating_add(1);
        }
        Outcome::Deferred(reason) => {
            conn.execute(
                "INSERT OR IGNORE INTO sync_pending (op_id, device_id, format_version, body, reason)
                 VALUES (?1, ?2, ?3, ?4, ?5)",
                params![op_id, device_id, header.format_version, body, reason.code()],
            )?;
            report.deferred = report.deferred.saturating_add(1);
        }
        Outcome::InvalidValue { problem, .. } => {
            conn.execute(
                "INSERT OR IGNORE INTO sync_rejected (op_id, device_id, format_version, code, body, validation_version)
                 VALUES (?1, ?2, ?3, ?4, ?5, ?6)",
                params![
                    op_id,
                    device_id,
                    header.format_version,
                    problem.code(),
                    body,
                    sync::constants::VALIDATION_VERSION
                ],
            )?;
            report.rejected = report.rejected.saturating_add(1);
        }
        Outcome::Malformed(reason) => {
            conn.execute(
                "INSERT OR IGNORE INTO sync_rejected (op_id, device_id, format_version, code, validation_version)
                 VALUES (?1, ?2, ?3, ?4, ?5)",
                params![op_id, device_id, header.format_version, reason.code(), sync::constants::VALIDATION_VERSION],
            )?;
            report.rejected = report.rejected.saturating_add(1);
        }
    }
    Ok(())
}
