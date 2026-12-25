//! Applying pulled ops (§7.2, §7.3, §9 pull, §10, §12) and the automatic writes a device makes
//! after pulling to the head (§7.4 renumbers and tag-number settings, §7.5 rebases). Automatic
//! writes that a limit refuses are skipped, never failed (§3).

use chrono::{DateTime, Utc};
use rusqlite::{params, Connection, OptionalExtension, TransactionBehavior};
use sync::constants::{FORMAT_VERSION, MS_PER_DAY, REBASE_FALLBACK_DAYS, VALIDATION_VERSION};
use sync::envelope::{decode_header, AeadSealer, OpHeader, Sealer};
use sync::error::{SyncError, TamperCheck};
use sync::hlc::receive;
use sync::ids::setting_id;
use sync::kind::EntityKind;
use sync::marks::Marks;
use sync::merge::{decide, Decision};
use sync::payload::{state as field, Payload};
use sync::tags::resolve;
use sync::validate::{classify_body_up_to, Outcome, ValueRules};
use sync::Uuid;
use zone::DeviceZone;

use crate::currency::MAIN_CURRENCY_KEY;
use crate::error::StoreError;
use crate::models::{RateInput, RateSource};
use crate::sync::account::{self, Account};
use crate::sync::capture::{in_savepoint, write_op};
use crate::sync::materialize::{materialize, Previous};
use crate::sync::outbox::{move_to_own_ops, raise_device_seq};
use crate::sync::rules::StoreRules;
use crate::sync::state::is_device_only;
use crate::sync::{millis, register};
use crate::write::currency::{converted, known, main_currency, rate_date_for, same, update_row};

/// One pulled op, decrypted: its server seq, header and padded plaintext body.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct IncomingOp {
    pub seq: u64,
    pub header: OpHeader,
    pub padded_body: Vec<u8>,
}

/// What a pull needs beyond the ops: the device zone (rate dates for rebases), the revoked
/// devices (rebase fallback) and whether this page reaches the head.
pub struct PullContext<'zone> {
    pub zone: &'zone DeviceZone,
    pub revoked: Vec<Uuid>,
    pub at_head: bool,
}

/// What one page did. `skipped` holds the automatic writes a limit refused (their code names are
/// what the debug log records).
#[derive(Debug, Default, Clone, PartialEq, Eq)]
pub struct PageReport {
    pub applied: usize,
    pub deferred: usize,
    pub rejected: usize,
    pub skipped: Vec<SyncError>,
}

/// TEST ONLY (feature `plaintext-sync`): the app pulls through [`apply_sealed_page`], which runs
/// the `Aead` and `Rollback` checks this skips.
///
/// Applies one page of pulled ops in one transaction (§9 pull step 1): checks, validation, last
/// writer wins, materialization, then the automatic writes when the page reaches the head.
#[cfg(any(test, feature = "plaintext-sync"))]
pub fn apply_page(
    conn: &mut Connection,
    ops: &[IncomingOp],
    context: &PullContext,
    now: DateTime<Utc>,
) -> Result<PageReport, StoreError> {
    let tx = conn.transaction_with_behavior(TransactionBehavior::Immediate)?;
    let report = apply_in(&tx, ops, context, now)?;
    tx.commit()?;
    Ok(report)
}

/// One pulled op as the server returned it: its seq and the sealed envelope.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct SealedOp {
    pub seq: u64,
    pub envelope: Vec<u8>,
}

/// A page of `GET /v1/ops`: the ops and the server's `head_seq`.
#[derive(Debug, Clone, Copy)]
pub struct SealedPage<'ops> {
    pub ops: &'ops [SealedOp],
    pub head_seq: u64,
}

/// [`apply_page`] for sealed envelopes, with every §10 check in its order: the head against the
/// rollback marks (the larger of `marks` and the database), then per op the seq, the epoch (newer:
/// `KeyEpochChanged`, older: `Rollback`), the account (`Header`), the AEAD under `K_op` with the
/// header as AAD (`Aead`), then `DeviceSeq` and `OwnOps`. Nothing is decrypted before the epoch
/// check. Returns the raised marks for the caller to write to the marks file after the commit.
pub fn apply_sealed_page(
    conn: &mut Connection,
    page: &SealedPage,
    sealer: &AeadSealer,
    marks: &Marks,
    context: &PullContext,
    now: DateTime<Utc>,
) -> Result<(PageReport, Marks), StoreError> {
    let tx = conn.transaction_with_behavior(TransactionBehavior::Immediate)?;
    let account = account::load(&tx)?.ok_or(StoreError::Corrupt)?;
    let merged = marks.merged(&database_marks(&tx, &account)?);
    merged.check_head(account.key_epoch, page.head_seq)?;
    let mut incoming = Vec::with_capacity(page.ops.len());
    let mut expected = account.pulled_seq;
    for op in page.ops {
        if op.seq > page.head_seq {
            return Err(SyncError::TamperSuspected { check: TamperCheck::Rollback }.into());
        }
        if op.seq <= expected {
            continue;
        }
        if Some(op.seq) != expected.checked_add(1) {
            return Err(SyncError::TamperSuspected { check: TamperCheck::SeqGap }.into());
        }
        incoming.push(open_sealed(op, account.key_epoch, account.account_id, sealer)?);
        expected = op.seq;
    }
    let report = apply_in(&tx, &incoming, context, now)?;
    account::raise_head_mark(&tx, page.head_seq)?;
    tx.commit()?;
    let mut raised = merged;
    raised.raise_head(account.key_epoch, page.head_seq);
    Ok((report, raised))
}

/// The marks the database holds (`sync_account`): its epoch, its head mark (never below the cursor:
/// seqs this device pulled or had acknowledged exist on the server), and its snapshot base.
pub(crate) fn database_marks(conn: &Connection, account: &Account) -> Result<Marks, StoreError> {
    let head: i64 = conn.query_row("SELECT head_high_water FROM sync_account", [], |row| row.get(0))?;
    Ok(Marks {
        key_epoch: account.key_epoch,
        head_seq: u64::try_from(head).unwrap_or_default().max(account.pulled_seq),
        snapshot_base_seq: account.snapshot_base_seq,
        ..Marks::default()
    })
}

/// Opens one sealed op in the §10 order: the epoch first (newer: `KeyEpochChanged`, older:
/// `Rollback`, nothing decrypted), then the account (`Header`), then the AEAD (`Aead`).
pub(crate) fn open_sealed(
    op: &SealedOp,
    key_epoch: u32,
    account_id: Uuid,
    sealer: &AeadSealer,
) -> Result<IncomingOp, StoreError> {
    let aead = SyncError::TamperSuspected { check: TamperCheck::Aead };
    let (claimed, _, _) = decode_header(&op.envelope).ok_or(aead)?;
    if claimed.key_epoch > key_epoch {
        return Err(SyncError::KeyEpochChanged.into());
    }
    if claimed.key_epoch < key_epoch {
        return Err(SyncError::TamperSuspected { check: TamperCheck::Rollback }.into());
    }
    if claimed.account_id != account_id {
        return Err(SyncError::TamperSuspected { check: TamperCheck::Header }.into());
    }
    let (header, padded_body) = sealer.open(&op.envelope).ok_or(aead)?;
    Ok(IncomingOp { seq: op.seq, header, padded_body })
}

fn apply_in(
    tx: &Connection,
    ops: &[IncomingOp],
    context: &PullContext,
    now: DateTime<Utc>,
) -> Result<PageReport, StoreError> {
    let mut account = account::load(tx)?.ok_or(StoreError::Corrupt)?;
    let mut previous = Previous::new();
    let mut report = PageReport::default();
    for op in ops {
        if op.seq <= account.pulled_seq {
            continue;
        }
        if Some(op.seq) != account.pulled_seq.checked_add(1) {
            return Err(SyncError::TamperSuspected { check: TamperCheck::SeqGap }.into());
        }
        check_header(&account, &op.header)?;
        check_device_seq(tx, &account, &op.header)?;
        let outcome = classify_body_up_to(
            FORMAT_VERSION,
            op.header.format_version,
            Some(op.header.device_id),
            &op.padded_body,
            &StoreRules,
        );
        record(tx, &mut account, &mut previous, op, outcome, now, &mut report)?;
        account.pulled_seq = op.seq;
    }
    account::save(tx, &account)?;
    finish(tx, &previous, context, now, &mut report)?;
    Ok(report)
}

fn check_header(account: &Account, header: &OpHeader) -> Result<(), StoreError> {
    if header.key_epoch > account.key_epoch {
        return Err(SyncError::KeyEpochChanged.into());
    }
    if header.key_epoch < account.key_epoch {
        return Err(SyncError::TamperSuspected { check: TamperCheck::Rollback }.into());
    }
    if header.account_id != account.account_id {
        return Err(SyncError::TamperSuspected { check: TamperCheck::Header }.into());
    }
    Ok(())
}

fn stored_seq(conn: &Connection, table: &str, op_id: &str) -> Result<Option<i64>, StoreError> {
    Ok(conn
        .query_row(&format!("SELECT device_seq FROM {table} WHERE op_id = ?1"), [op_id], |row| row.get(0))
        .optional()?)
}

fn check_device_seq(conn: &Connection, account: &Account, header: &OpHeader) -> Result<(), StoreError> {
    let device_seq = i64::try_from(header.device_seq).map_err(|_| StoreError::Corrupt)?;
    let op_id = header.op_id.hyphenated().to_string();
    if header.device_id == account.device_id {
        if stored_seq(conn, "sync_outbox", &op_id)? == Some(device_seq) {
            return move_to_own_ops(conn, account.device_id, device_seq, &op_id);
        }
        if stored_seq(conn, "sync_own_ops", &op_id)? == Some(device_seq) {
            return raise_device_seq(conn, account.device_id, device_seq);
        }
        return Err(SyncError::TamperSuspected { check: TamperCheck::OwnOps }.into());
    }
    let last: i64 = conn
        .query_row(
            "SELECT last_device_seq FROM sync_device_seq WHERE device_id = ?1",
            [header.device_id.hyphenated().to_string()],
            |row| row.get(0),
        )
        .optional()?
        .unwrap_or_default();
    if Some(device_seq) != last.checked_add(1) {
        return Err(SyncError::TamperSuspected { check: TamperCheck::DeviceSeq }.into());
    }
    raise_device_seq(conn, header.device_id, device_seq)
}

fn record(
    conn: &Connection,
    account: &mut Account,
    previous: &mut Previous,
    op: &IncomingOp,
    outcome: Outcome,
    now: DateTime<Utc>,
    report: &mut PageReport,
) -> Result<(), StoreError> {
    let header = &op.header;
    match outcome {
        Outcome::Applied(payload) => {
            apply_payload(conn, account, previous, payload, now)?;
            report.applied = report.applied.saturating_add(1);
        }
        Outcome::Deferred(reason) => {
            conn.execute(
                "INSERT OR IGNORE INTO sync_pending (op_id, seq, device_id, device_seq, format_version, body, reason)
                 VALUES (?1, ?2, ?3, ?4, ?5, ?6, ?7)",
                params![
                    header.op_id.hyphenated().to_string(),
                    i64::try_from(op.seq).ok(),
                    header.device_id.hyphenated().to_string(),
                    i64::try_from(header.device_seq).ok(),
                    header.format_version,
                    op.padded_body,
                    reason.code()
                ],
            )?;
            report.deferred = report.deferred.saturating_add(1);
        }
        Outcome::InvalidValue { problem, .. } => {
            reject(conn, Some(op.seq), header, problem.code(), Some(&op.padded_body))?;
            report.rejected = report.rejected.saturating_add(1);
        }
        Outcome::Malformed(reason) => {
            reject(conn, Some(op.seq), header, reason.code(), None)?;
            report.rejected = report.rejected.saturating_add(1);
        }
    }
    Ok(())
}

fn reject(
    conn: &Connection,
    seq: Option<u64>,
    header: &OpHeader,
    code: &str,
    body: Option<&[u8]>,
) -> Result<(), StoreError> {
    conn.execute(
        "INSERT INTO sync_rejected (op_id, seq, device_id, format_version, code, body, validation_version)
         VALUES (?1, ?2, ?3, ?4, ?5, ?6, ?7)
         ON CONFLICT(op_id) DO UPDATE SET code = excluded.code, validation_version = excluded.validation_version",
        params![
            header.op_id.hyphenated().to_string(),
            seq.and_then(|seq| i64::try_from(seq).ok()),
            header.device_id.hyphenated().to_string(),
            header.format_version,
            code,
            body,
            VALIDATION_VERSION
        ],
    )?;
    Ok(())
}

/// Applies one valid payload to the register by §7.2 and receives its clock (§3 rule 2). A
/// device-only setting is recorded as seen and not stored (§7.6).
pub(crate) fn apply_payload(
    conn: &Connection,
    account: &mut Account,
    previous: &mut Previous,
    payload: Payload,
    now: DateTime<Utc>,
) -> Result<bool, StoreError> {
    if payload.kind == EntityKind::Setting && payload.text(field::KEY).is_some_and(is_device_only) {
        return Ok(false);
    }
    account.hlc_last = receive(&account.hlc_last, &payload.hlc, millis(now));
    let current = register::get(conn, payload.kind, payload.id)?;
    if decide(&payload.hlc, current.as_ref().map(|row| &row.hlc)) == Decision::Keep {
        return Ok(false);
    }
    previous.entry((payload.kind, payload.id)).or_insert(current);
    register::put(conn, &payload)?;
    Ok(true)
}

/// Materializes what changed, then the follow-up writes: this device's tag-number settings after a
/// number change, and at the head the renumber ops and rebases.
pub(crate) fn finish(
    conn: &Connection,
    previous: &Previous,
    context: &PullContext,
    now: DateTime<Utc>,
    report: &mut PageReport,
) -> Result<(), StoreError> {
    let account = account::load(conn)?.ok_or(StoreError::Corrupt)?;
    let own = account::own_ids(conn, &account)?;
    let followups = materialize(conn, previous, &own)?;
    for (from, to) in followups.own_number_changes {
        automatic(conn, now, report, |conn| {
            crate::sync::capture::follow_renumber(conn, &own, from, to, now).map(drop)
        })?;
    }
    if context.at_head {
        write_renumbers(conn, now, report)?;
        rebase_mismatched(conn, &own, context, now, report)?;
    }
    Ok(())
}

/// Runs one automatic write in a savepoint; a sync limit refusal skips it (§3).
fn automatic(
    conn: &Connection,
    now: DateTime<Utc>,
    report: &mut PageReport,
    write: impl FnOnce(&Connection) -> Result<(), StoreError>,
) -> Result<(), StoreError> {
    match in_savepoint(conn, now, write) {
        Err(StoreError::Sync(refused)) => {
            report.skipped.push(refused);
            Ok(())
        }
        other => other,
    }
}

fn write_renumbers(conn: &Connection, now: DateTime<Utc>, report: &mut PageReport) -> Result<(), StoreError> {
    let resolution = resolve(&register::live_tags(conn)?);
    for (tag, number) in resolution.renumbers {
        automatic(conn, now, report, |conn| {
            let Some(mut state) = register::get(conn, EntityKind::Tag, tag)?.and_then(|row| row.state) else {
                return Ok(());
            };
            state.insert(field::NUMBER.into(), serde_json::Value::from(number));
            let mut account = account::load(conn)?.ok_or(StoreError::Corrupt)?;
            write_op(conn, &mut account, EntityKind::Tag, tag, Some(state), now)?;
            account::save(conn, &account)
        })?;
    }
    Ok(())
}

/// §7.5: rebases every expense whose main currency differs from the setting, when this device is
/// responsible for it (its own write, a revoked writer, or the fallback delay has passed) and it
/// has the rate; anything else stays pending.
fn rebase_mismatched(
    conn: &Connection,
    own: &[Uuid],
    context: &PullContext,
    now: DateTime<Utc>,
    report: &mut PageReport,
) -> Result<(), StoreError> {
    let main = main_currency(conn)?;
    let setting_ms = register::get(conn, EntityKind::Setting, setting_id(MAIN_CURRENCY_KEY))?.map(|row| row.hlc.ms());
    let fallback_after = REBASE_FALLBACK_DAYS.saturating_mul(MS_PER_DAY);
    let fallback_due = setting_ms.is_some_and(|ms| millis(now) >= ms.saturating_add(fallback_after));
    let rows: Vec<(i64, String, i64, String, String)> = {
        let mut statement = conn.prepare(
            "SELECT id, uuid, amount_minor, currency_code, spent_at FROM expenses
             WHERE main_currency_code <> ?1 AND amount_minor > 0",
        )?;
        let mapped = statement.query_map([main.code], |row| {
            Ok((
                row.get(0)?,
                row.get(1)?,
                row.get(2)?,
                crate::sync::state::text_at(row, 3)?,
                crate::sync::state::text_at(row, 4)?,
            ))
        })?;
        mapped.collect::<rusqlite::Result<_>>()?
    };
    for (local_id, uuid, amount_minor, currency_code, spent_at) in rows {
        let Some(id) = sync::ids::parse_canonical(&uuid) else {
            continue;
        };
        let author = register::get(conn, EntityKind::Expense, id)?.map(|row| row.hlc.device());
        let responsible = author.is_some_and(|author| own.contains(&author) || context.revoked.contains(&author));
        if !(responsible || fallback_due) {
            continue;
        }
        let Some(conversion) = conversion_for(conn, main, amount_minor, &currency_code, &spent_at, context.zone)?
        else {
            continue;
        };
        automatic(conn, now, report, |conn| update_row(conn, local_id, &conversion))?;
    }
    Ok(())
}

fn conversion_for(
    conn: &Connection,
    main: &'static crate::currency::Currency,
    amount_minor: i64,
    currency_code: &str,
    spent_at: &str,
    zone: &DeviceZone,
) -> Result<Option<crate::write::currency::Conversion>, StoreError> {
    let Ok(currency) = known(currency_code) else {
        return Ok(None);
    };
    let amount = crate::write::currency::positive_minor(amount_minor);
    if currency.code == main.code {
        return Ok(Some(same(main, amount)));
    }
    if crate::spent_at::needs_date(spent_at, zone) {
        return Ok(None);
    }
    let Some(date) = rate_date_for(spent_at, zone) else {
        return Ok(None);
    };
    let Some(stored) = crate::read::currency::rate(conn, currency.code, main.code, &date)? else {
        return Ok(None);
    };
    let Some(source) = RateSource::parse(&stored.source.trim().to_ascii_lowercase()) else {
        return Ok(None);
    };
    let rate = RateInput { rate: stored.rate, source, date };
    Ok(converted(currency, main, amount, &rate).ok())
}

/// Validates every held op again (§7.3, §12): deferred ops this app now reads, and invalid-value
/// ops rejected under an older `VALIDATION_VERSION`. Order does not matter for §7.2.
pub fn replay_held(conn: &mut Connection, context: &PullContext, now: DateTime<Utc>) -> Result<PageReport, StoreError> {
    replay_held_with(conn, FORMAT_VERSION, VALIDATION_VERSION, &StoreRules, context, now)
}

/// [`replay_held`] for an app that reads formats up to `max_format` with `rules` at
/// `validation_version`; tests use it to simulate an app update.
pub fn replay_held_with(
    conn: &mut Connection,
    max_format: u16,
    validation_version: i64,
    rules: &dyn ValueRules,
    context: &PullContext,
    now: DateTime<Utc>,
) -> Result<PageReport, StoreError> {
    let tx = conn.transaction_with_behavior(TransactionBehavior::Immediate)?;
    let mut account = account::load(&tx)?.ok_or(StoreError::Corrupt)?;
    let mut previous = Previous::new();
    let mut report = PageReport::default();
    let held: Vec<(String, String, u16, Vec<u8>, bool)> = {
        let mut statement = tx.prepare(
            "SELECT op_id, device_id, format_version, body, 1 FROM sync_pending
             UNION ALL
             SELECT op_id, device_id, format_version, body, 0 FROM sync_rejected
             WHERE body IS NOT NULL AND validation_version < ?1",
        )?;
        let rows = statement.query_map([validation_version], |row| {
            Ok((row.get(0)?, row.get(1)?, row.get(2)?, row.get(3)?, row.get::<_, i64>(4)? != 0))
        })?;
        rows.collect::<rusqlite::Result<_>>()?
    };
    for (op_id, device_id, format_version, body, deferred) in held {
        let author = sync::ids::parse_canonical(&device_id);
        match classify_body_up_to(max_format, format_version, author, &body, rules) {
            Outcome::Applied(payload) => {
                apply_payload(&tx, &mut account, &mut previous, payload, now)?;
                let table = if deferred { "sync_pending" } else { "sync_rejected" };
                tx.execute(&format!("DELETE FROM {table} WHERE op_id = ?1"), [&op_id])?;
                report.applied = report.applied.saturating_add(1);
            }
            Outcome::Deferred(_) => report.deferred = report.deferred.saturating_add(1),
            Outcome::InvalidValue { problem, .. } => {
                if deferred {
                    tx.execute("DELETE FROM sync_pending WHERE op_id = ?1", [&op_id])?;
                }
                tx.execute(
                    "INSERT INTO sync_rejected (op_id, device_id, format_version, code, body, validation_version)
                     VALUES (?1, ?2, ?3, ?4, ?5, ?6)
                     ON CONFLICT(op_id) DO UPDATE SET code = excluded.code, validation_version = excluded.validation_version",
                    params![op_id, device_id, format_version, problem.code(), body, validation_version],
                )?;
                report.rejected = report.rejected.saturating_add(1);
            }
            Outcome::Malformed(reason) => {
                if deferred {
                    tx.execute("DELETE FROM sync_pending WHERE op_id = ?1", [&op_id])?;
                }
                tx.execute(
                    "INSERT INTO sync_rejected (op_id, device_id, format_version, code, body, validation_version)
                     VALUES (?1, ?2, ?3, ?4, NULL, ?5)
                     ON CONFLICT(op_id) DO UPDATE SET code = excluded.code, body = NULL,
                         validation_version = excluded.validation_version",
                    params![op_id, device_id, format_version, reason.code(), validation_version],
                )?;
                report.rejected = report.rejected.saturating_add(1);
            }
        }
    }
    account::save(&tx, &account)?;
    finish(&tx, &previous, context, now, &mut report)?;
    tx.commit()?;
    Ok(report)
}
