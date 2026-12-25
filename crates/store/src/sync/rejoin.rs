//! Re-join (§14.3): signing in again to the same account keeps the edits the device could not
//! push. The account's state is downloaded into `sync_rejoin_stage` while the live register, outbox
//! and tables stay whole and capture goes on; one transaction then re-pushes every live state the
//! server lacks with its original `(ms, counter)` and installs the stage.

use chrono::{DateTime, Utc};
use rusqlite::{params, Connection, OptionalExtension, TransactionBehavior};
use sync::envelope::{AeadSealer, OpHeader};
use sync::error::{SyncError, TamperCheck};
use sync::keys::EpochKeys;
use sync::marks::Marks;
use sync::merge::{decide, Decision};
use sync::payload::{state as field, Payload};
use sync::rejoin::{repush_unpushed, Repush};
use sync::snapshot::{hex_decode, Snapshot};
use sync::snapshot_crypto::{open_snapshot, SnapshotPlace};
use sync::validate::{classify_body, classify_json, Outcome};
use sync::Uuid;

use crate::error::StoreError;
use crate::sync::account::{self, own_ids};
use crate::sync::apply::{finish, open_sealed, IncomingOp, PageReport, PullContext, SealedPage};
use crate::sync::capture::append_outbox;
use crate::sync::materialize::Previous;
use crate::sync::millis;
use crate::sync::register::{self, REGISTER, STAGE};
use crate::sync::rules::StoreRules;
use crate::sync::state::is_device_only;

/// What a re-join did, for the summary the app shows (§14.3 step 4).
#[derive(Debug, Default, Clone, PartialEq, Eq)]
pub struct RejoinReport {
    /// Live states re-pushed (unpushed edits, or ops a rolled-back server lost).
    pub kept: usize,
    /// Live states below the staged winner: replaced by a newer change elsewhere.
    pub replaced: usize,
    /// Far-future states another device wrote, kept clamped.
    pub clamped: usize,
}

pub(crate) const CLEAR_STAGE: &str = "DELETE FROM sync_rejoin_stage; DELETE FROM sync_rejoin_stage_state;
    DELETE FROM sync_rejoin_stage_device_seq; DELETE FROM sync_rejoin_stage_pending;
    DELETE FROM sync_rejoin_stage_rejected;";

fn id_text(id: Uuid) -> String {
    id.hyphenated().to_string()
}

fn stored(value: u64) -> i64 {
    i64::try_from(value).unwrap_or(i64::MAX)
}

/// §8 write order step 1: records the identity a re-join is moving to and empties any old stage.
/// The live `sync_account` stays untouched until [`complete`].
pub fn begin(conn: &mut Connection, account_id: Uuid, device_id: Uuid) -> Result<(), StoreError> {
    let tx = conn.transaction_with_behavior(TransactionBehavior::Immediate)?;
    tx.execute_batch(CLEAR_STAGE)?;
    tx.execute(
        "INSERT INTO sync_pending_identity (singleton, account_id, device_id) VALUES (1, ?1, ?2)
         ON CONFLICT(singleton) DO UPDATE SET account_id = excluded.account_id, device_id = excluded.device_id",
        params![id_text(account_id), id_text(device_id)],
    )?;
    tx.commit()?;
    Ok(())
}

fn pending_identity(conn: &Connection) -> Result<(Uuid, Uuid), StoreError> {
    let (account, device): (String, String) = conn
        .query_row("SELECT account_id, device_id FROM sync_pending_identity", [], |row| Ok((row.get(0)?, row.get(1)?)))
        .optional()?
        .ok_or(StoreError::Corrupt)?;
    let parse = |text: &str| sync::ids::parse_canonical(text).ok_or(StoreError::Corrupt);
    Ok((parse(&account)?, parse(&device)?))
}

/// TEST ONLY (feature `plaintext-sync`): the app stages through [`stage_sealed_snapshot`].
///
/// Downloads the account's snapshot into the stage (§14.3 step 5).
#[cfg(any(test, feature = "plaintext-sync"))]
pub fn stage_snapshot(conn: &mut Connection, snapshot: &Snapshot, snapshot_id: &str) -> Result<(), StoreError> {
    stage_snapshot_opened(conn, snapshot, snapshot_id)
}

fn stage_snapshot_opened(conn: &mut Connection, snapshot: &Snapshot, snapshot_id: &str) -> Result<(), StoreError> {
    let tx = conn.transaction_with_behavior(TransactionBehavior::Immediate)?;
    let (account_id, _) = pending_identity(&tx)?;
    if sync::ids::parse_canonical(&snapshot.account_id) != Some(account_id) {
        return Err(SyncError::TamperSuspected { check: TamperCheck::Header }.into());
    }
    if snapshot.snapshot_format != sync::constants::SNAPSHOT_FORMAT {
        return Err(SyncError::AppTooOld.into());
    }
    tx.execute_batch(CLEAR_STAGE)?;
    tx.execute(
        "INSERT INTO sync_rejoin_stage_state (singleton, account_id, key_epoch, pulled_seq, snapshot_id, snapshot_base_seq)
         VALUES (1, ?1, ?2, ?3, ?4, ?3)",
        params![id_text(account_id), snapshot.key_epoch, stored(snapshot.base_seq), snapshot_id],
    )?;
    for entity in &snapshot.entities {
        let json = entity.payload.to_string();
        let body = sync::padding::pad(json.as_bytes()).ok_or(StoreError::Corrupt)?;
        let op_id = sync::ids::setting_id(&format!("snapshot-entity:{json}"));
        let outcome = classify_json(entity.format_version, None, &json, &StoreRules);
        stage_outcome(&tx, None, &op_id, Uuid::nil(), entity.format_version, &body, outcome)?;
    }
    for entry in &snapshot.held {
        let body = hex_decode(&entry.body).ok_or(StoreError::Corrupt)?;
        let author = sync::ids::parse_canonical(&entry.device_id);
        let op_id = sync::ids::parse_canonical(&entry.op_id).ok_or(StoreError::Corrupt)?;
        let outcome = classify_body(entry.format_version, author, &body, &StoreRules);
        stage_outcome(&tx, None, &op_id, author.unwrap_or(Uuid::nil()), entry.format_version, &body, outcome)?;
    }
    for (device, seq) in &snapshot.device_seqs {
        raise_staged_seq(&tx, device, stored(*seq))?;
    }
    tx.commit()?;
    Ok(())
}

fn raise_staged_seq(conn: &Connection, device: &str, seq: i64) -> Result<(), StoreError> {
    conn.execute(
        "INSERT INTO sync_rejoin_stage_device_seq (device_id, last_device_seq) VALUES (?1, ?2)
         ON CONFLICT(device_id) DO UPDATE SET last_device_seq = max(last_device_seq, excluded.last_device_seq)",
        params![device, seq],
    )?;
    Ok(())
}

fn stage_outcome(
    conn: &Connection,
    seq: Option<u64>,
    op_id: &Uuid,
    author: Uuid,
    format_version: u16,
    body: &[u8],
    outcome: Outcome,
) -> Result<(), StoreError> {
    match outcome {
        Outcome::Applied(payload) => {
            if payload.kind == sync::kind::EntityKind::Setting && payload.text(field::KEY).is_some_and(is_device_only) {
                return Ok(());
            }
            let current = register::get_in(conn, STAGE, payload.kind, payload.id)?;
            if decide(&payload.hlc, current.as_ref().map(|row| &row.hlc)) != Decision::Keep {
                register::put_in(conn, STAGE, &payload)?;
            }
        }
        Outcome::Deferred(reason) => {
            conn.execute(
                "INSERT OR IGNORE INTO sync_rejoin_stage_pending (op_id, seq, device_id, format_version, body, reason)
                 VALUES (?1, ?2, ?3, ?4, ?5, ?6)",
                params![id_text(*op_id), seq.map(stored), id_text(author), format_version, body, reason.code()],
            )?;
        }
        Outcome::InvalidValue { problem, .. } => {
            conn.execute(
                "INSERT OR IGNORE INTO sync_rejoin_stage_rejected
                     (op_id, seq, device_id, format_version, code, body, validation_version)
                 VALUES (?1, ?2, ?3, ?4, ?5, ?6, ?7)",
                params![
                    id_text(*op_id),
                    seq.map(stored),
                    id_text(author),
                    format_version,
                    problem.code(),
                    body,
                    sync::constants::VALIDATION_VERSION
                ],
            )?;
        }
        Outcome::Malformed(reason) => {
            conn.execute(
                "INSERT OR IGNORE INTO sync_rejoin_stage_rejected (op_id, seq, device_id, format_version, code, validation_version)
                 VALUES (?1, ?2, ?3, ?4, ?5, ?6)",
                params![id_text(*op_id), seq.map(stored), id_text(author), format_version, reason.code(), sync::constants::VALIDATION_VERSION],
            )?;
        }
    }
    Ok(())
}

/// [`stage_snapshot`] from encrypted chunks: the epoch and snapshot marks first (`Rollback`), then
/// the chunk AEAD and the document's place.
pub fn stage_sealed_snapshot(
    conn: &mut Connection,
    chunks: &[Vec<u8>],
    place: &SnapshotPlace,
    keys: &EpochKeys,
    marks: &Marks,
) -> Result<Marks, StoreError> {
    let (account_id, _) = pending_identity(conn)?;
    if place.account_id != account_id {
        return Err(SyncError::TamperSuspected { check: TamperCheck::Header }.into());
    }
    let merged = same_account_marks(conn, account_id, marks)?;
    merged.check_snapshot(place.key_epoch, place.base_seq)?;
    let snapshot = open_snapshot(keys, place, chunks)?;
    stage_snapshot_opened(conn, &snapshot, &place.snapshot_id.hyphenated().to_string())?;
    let mut raised = merged;
    raised.raise_snapshot(place.key_epoch, place.base_seq);
    Ok(raised)
}

/// The marks to check a staged download against: the file's, merged with the database copy when
/// the live `sync_account` is the same account (a re-join), never another account's.
fn same_account_marks(conn: &Connection, account_id: Uuid, marks: &Marks) -> Result<Marks, StoreError> {
    match account::load(conn)? {
        Some(live) if live.account_id == account_id => {
            Ok(marks.merged(&crate::sync::apply::database_marks(conn, &live)?))
        }
        _ => Ok(*marks),
    }
}

/// [`stage_ops`] for sealed envelopes: the head against the marks, then per op the seq, the epoch
/// against the staged one, the account, the AEAD, then the staged `DeviceSeq` and `OwnOps`.
pub fn stage_sealed_ops(
    conn: &mut Connection,
    page: &SealedPage,
    sealer: &AeadSealer,
    marks: &Marks,
) -> Result<Marks, StoreError> {
    let (mut pulled, key_epoch, account_text): (u64, u32, String) =
        conn.query_row("SELECT pulled_seq, key_epoch, account_id FROM sync_rejoin_stage_state", [], |row| {
            Ok((u64::try_from(row.get::<_, i64>(0)?).unwrap_or_default(), row.get(1)?, row.get(2)?))
        })?;
    let account_id = sync::ids::parse_canonical(&account_text).ok_or(StoreError::Corrupt)?;
    let merged = same_account_marks(conn, account_id, marks)?;
    merged.check_head(key_epoch, page.head_seq)?;
    if page.head_seq < pulled {
        return Err(SyncError::TamperSuspected { check: TamperCheck::Rollback }.into());
    }
    let mut incoming = Vec::with_capacity(page.ops.len());
    for op in page.ops {
        if op.seq > page.head_seq {
            return Err(SyncError::TamperSuspected { check: TamperCheck::Rollback }.into());
        }
        if op.seq <= pulled {
            continue;
        }
        if Some(op.seq) != pulled.checked_add(1) {
            return Err(SyncError::TamperSuspected { check: TamperCheck::SeqGap }.into());
        }
        incoming.push(open_sealed(op, key_epoch, account_id, sealer)?);
        pulled = op.seq;
    }
    stage_ops_opened(conn, &incoming)?;
    let mut raised = merged;
    raised.raise_head(key_epoch, page.head_seq);
    Ok(raised)
}

/// TEST ONLY (feature `plaintext-sync`): the app stages through [`stage_sealed_ops`].
///
/// Downloads one page of the tail after the staged cursor into the stage.
#[cfg(any(test, feature = "plaintext-sync"))]
pub fn stage_ops(conn: &mut Connection, ops: &[IncomingOp]) -> Result<(), StoreError> {
    stage_ops_opened(conn, ops)
}

fn stage_ops_opened(conn: &mut Connection, ops: &[IncomingOp]) -> Result<(), StoreError> {
    let tx = conn.transaction_with_behavior(TransactionBehavior::Immediate)?;
    let (mut pulled, key_epoch, account_id): (u64, u32, String) =
        tx.query_row("SELECT pulled_seq, key_epoch, account_id FROM sync_rejoin_stage_state", [], |row| {
            Ok((u64::try_from(row.get::<_, i64>(0)?).unwrap_or_default(), row.get(1)?, row.get(2)?))
        })?;
    let live_device = account::load(&tx)?.map(|account| account.device_id);
    for op in ops {
        if op.seq <= pulled {
            continue;
        }
        if Some(op.seq) != pulled.checked_add(1) {
            return Err(SyncError::TamperSuspected { check: TamperCheck::SeqGap }.into());
        }
        let header: &OpHeader = &op.header;
        check_staged_header(header, key_epoch, &account_id)?;
        check_staged_device_seq(&tx, header, live_device)?;
        let outcome = classify_body(header.format_version, Some(header.device_id), &op.padded_body, &StoreRules);
        stage_outcome(
            &tx,
            Some(op.seq),
            &header.op_id,
            header.device_id,
            header.format_version,
            &op.padded_body,
            outcome,
        )?;
        raise_staged_seq(&tx, &id_text(header.device_id), stored(header.device_seq))?;
        pulled = op.seq;
    }
    tx.execute("UPDATE sync_rejoin_stage_state SET pulled_seq = ?1", [stored(pulled)])?;
    tx.commit()?;
    Ok(())
}

/// §10 order for a staged op: the epoch first (newer: `KeyEpochChanged`, older: `Rollback`), then
/// the account of the header.
fn check_staged_header(header: &OpHeader, key_epoch: u32, account_id: &str) -> Result<(), StoreError> {
    if header.key_epoch > key_epoch {
        return Err(SyncError::KeyEpochChanged.into());
    }
    if header.key_epoch < key_epoch {
        return Err(SyncError::TamperSuspected { check: TamperCheck::Rollback }.into());
    }
    if id_text(header.account_id) != account_id {
        return Err(SyncError::TamperSuspected { check: TamperCheck::Header }.into());
    }
    Ok(())
}

/// `DeviceSeq` against the staged seqs; an op under this device's current id must be one of its
/// own ops (`OwnOps`, against the live outbox and `sync_own_ops`).
fn check_staged_device_seq(conn: &Connection, header: &OpHeader, live_device: Option<Uuid>) -> Result<(), StoreError> {
    let device_seq = stored(header.device_seq);
    if live_device == Some(header.device_id) {
        let op_id = id_text(header.op_id);
        let known: bool = conn.query_row(
            "SELECT EXISTS (SELECT 1 FROM sync_outbox WHERE op_id = ?1 AND device_seq = ?2)
                 OR EXISTS (SELECT 1 FROM sync_own_ops WHERE op_id = ?1 AND device_seq = ?2)",
            params![op_id, device_seq],
            |row| row.get(0),
        )?;
        if !known {
            return Err(SyncError::TamperSuspected { check: TamperCheck::OwnOps }.into());
        }
    }
    let last: i64 = conn
        .query_row(
            "SELECT last_device_seq FROM sync_rejoin_stage_device_seq WHERE device_id = ?1",
            [id_text(header.device_id)],
            |row| row.get(0),
        )
        .optional()?
        .unwrap_or_default();
    if Some(device_seq) != last.checked_add(1) {
        return Err(SyncError::TamperSuspected { check: TamperCheck::DeviceSeq }.into());
    }
    Ok(())
}

/// The staged cursor, where the stage's tail continues.
pub fn staged_seq(conn: &Connection) -> Result<u64, StoreError> {
    let seq: i64 = conn.query_row("SELECT pulled_seq FROM sync_rejoin_stage_state", [], |row| row.get(0))?;
    Ok(u64::try_from(seq).unwrap_or_default())
}

/// §8 step 3 for a re-join (§14.3 step 3): re-pushes what the server lacks, installs the stage
/// as the register, takes the new identity and materializes. "Far future" is judged against the
/// wall clock for foreign states (a clamped foreign state stays clamped) and against the larger of
/// the wall clock and this device's own clock `l` for its own states, so a clock that fell behind
/// after an edit never pushes that edit below its original stamp. A re-push the local limit refuses
/// fails the whole re-join (`SyncClockPoisoned`), so no offline edit is dropped; the pending
/// identity and the stage stay, and the re-join runs again after a rotation's clamp.
pub fn complete(conn: &mut Connection, context: &PullContext, now: DateTime<Utc>) -> Result<RejoinReport, StoreError> {
    let tx = conn.transaction_with_behavior(TransactionBehavior::Immediate)?;
    let (account_id, new_device) = pending_identity(&tx)?;
    let mut account = account::load(&tx)?.ok_or(StoreError::Corrupt)?;
    let own = own_ids(&tx, &account)?;
    let (key_epoch, pulled_seq, snapshot_id, snapshot_base_seq): (u32, i64, Option<String>, i64) = tx.query_row(
        "SELECT key_epoch, pulled_seq, snapshot_id, snapshot_base_seq FROM sync_rejoin_stage_state",
        [],
        |row| Ok((row.get(0)?, row.get(1)?, row.get(2)?, row.get(3)?)),
    )?;
    let wall_ms = millis(now);
    let own_ms = wall_ms.max(account.hlc_last.ms());
    let live = register::rows_in(&tx, REGISTER)?;
    let mut report = RejoinReport::default();
    let mut pushes: Vec<Payload> = Vec::new();
    let mut previous = Previous::new();
    for row in &live {
        let staged = register::get_in(&tx, STAGE, row.kind, row.id)?;
        if staged.as_ref() != Some(row) {
            previous.insert((row.kind, row.id), Some(row.clone()));
        }
        let unpushed: bool = tx.query_row(
            "SELECT EXISTS (SELECT 1 FROM sync_outbox WHERE kind = ?1 AND entity_id = ?2 AND hlc = ?3)",
            params![row.kind.as_str(), id_text(row.id), row.hlc.text()],
            |found| found.get(0),
        )?;
        let staged_hlc = staged.as_ref().map(|staged| &staged.hlc);
        let is_own = own.contains(&row.hlc.device());
        let judged_ms = if is_own { own_ms } else { wall_ms };
        match repush_unpushed(&row.hlc, staged_hlc, new_device, is_own, unpushed, judged_ms) {
            Ok(Repush::Push(hlc)) => {
                pushes.push(row.restamped(hlc));
                report.kept = report.kept.saturating_add(1);
            }
            Ok(Repush::Dropped) => {
                if staged.is_some_and(|staged| staged.hlc > row.hlc) {
                    report.replaced = report.replaced.saturating_add(1);
                }
            }
            Ok(Repush::ForeignFuture) => report.clamped = report.clamped.saturating_add(1),
            Err(refused) => return Err(refused.into()),
        }
    }
    for staged in register::rows_in(&tx, STAGE)? {
        previous.entry((staged.kind, staged.id)).or_insert(None);
    }
    tx.execute_batch(
        "DELETE FROM sync_entity;
         INSERT INTO sync_entity (kind, id, hlc, deleted, payload) SELECT kind, id, hlc, deleted, payload FROM sync_rejoin_stage;
         DELETE FROM sync_outbox; DELETE FROM sync_own_ops; DELETE FROM sync_device_seq;
         INSERT INTO sync_device_seq (device_id, last_device_seq) SELECT device_id, last_device_seq FROM sync_rejoin_stage_device_seq;
         INSERT OR IGNORE INTO sync_pending SELECT * FROM sync_rejoin_stage_pending;
         INSERT OR IGNORE INTO sync_rejected SELECT * FROM sync_rejoin_stage_rejected;",
    )?;
    tx.execute("INSERT OR IGNORE INTO sync_former_ids (device_id) VALUES (?1)", [id_text(account.device_id)])?;
    let epoch_changed = account.key_epoch != key_epoch;
    account.account_id = account_id;
    account.device_id = new_device;
    account.key_epoch = key_epoch;
    account.pulled_seq = u64::try_from(pulled_seq).unwrap_or_default();
    account.snapshot_id = snapshot_id;
    account.snapshot_base_seq = u64::try_from(snapshot_base_seq).unwrap_or_default();
    account.next_device_seq = 1;
    account.hlc_last = account.hlc_last.with_device(new_device);
    for payload in pushes {
        register::put(&tx, &payload)?;
        append_outbox(&tx, &mut account, &payload, now)?;
        account.hlc_last = account.hlc_last.max(payload.hlc);
    }
    account::save(&tx, &account)?;
    if epoch_changed {
        account::restart_head_mark(&tx, account.pulled_seq)?;
    } else {
        account::raise_head_mark(&tx, account.pulled_seq)?;
    }
    tx.execute_batch(CLEAR_STAGE)?;
    tx.execute("DELETE FROM sync_pending_identity", [])?;
    let mut changed = Previous::new();
    for ((kind, id), before) in previous {
        if register::get(&tx, kind, id)? != before {
            changed.insert((kind, id), before);
        }
    }
    let mut page = PageReport::default();
    finish(&tx, &changed, context, now, &mut page)?;
    tx.commit()?;
    Ok(report)
}
