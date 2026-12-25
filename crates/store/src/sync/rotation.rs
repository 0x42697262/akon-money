//! The local part of a key rotation (§14.5 step 4): far-future HLCs are clamped to now before the
//! new epoch's snapshot is built.

use chrono::{DateTime, Utc};
use rusqlite::{Connection, TransactionBehavior};
use sync::constants::MAX_CLOCK_DRIFT_MS;
use sync::hlc::device_step;

use crate::error::StoreError;
use crate::sync::register::{self, REGISTER};
use crate::sync::{account, millis};

/// Gives every register row whose HLC is more than `MAX_CLOCK_DRIFT_MS` ahead of `now` a fresh
/// local HLC with this device's id (its state unchanged); returns how many were clamped.
pub fn clamp(conn: &mut Connection, now: DateTime<Utc>) -> Result<usize, StoreError> {
    let tx = conn.transaction_with_behavior(TransactionBehavior::Immediate)?;
    let mut account = account::load(&tx)?.ok_or(StoreError::Corrupt)?;
    let now_ms = millis(now);
    let limit = now_ms.saturating_add(MAX_CLOCK_DRIFT_MS);
    let mut clamped = 0usize;
    for row in register::rows_in(&tx, REGISTER)? {
        if row.hlc.ms() <= limit {
            continue;
        }
        let stamp = device_step(&account.hlc_last, now_ms)?;
        account.hlc_last = stamp;
        register::put(&tx, &row.restamped(stamp))?;
        clamped = clamped.saturating_add(1);
    }
    account::save(&tx, &account)?;
    tx.commit()?;
    Ok(clamped)
}

/// After the server accepted the rotation: this device is at `key_epoch`, the snapshot is
/// current, and the own ops it covers are gone.
pub fn rotated(conn: &mut Connection, key_epoch: u32, snapshot_id: &str, base_seq: u64) -> Result<(), StoreError> {
    let tx = conn.transaction_with_behavior(TransactionBehavior::Immediate)?;
    let mut account = account::load(&tx)?.ok_or(StoreError::Corrupt)?;
    account.key_epoch = key_epoch;
    account.snapshot_id = Some(snapshot_id.to_string());
    account.snapshot_base_seq = base_seq;
    account.pulled_seq = base_seq;
    tx.execute("DELETE FROM sync_own_ops", [])?;
    account::save(&tx, &account)?;
    tx.commit()?;
    Ok(())
}
