//! The local part of a key rotation (§14.5 step 4): far-future HLCs are clamped to now before the
//! new epoch's snapshot is built.

use chrono::{DateTime, Utc};
use rusqlite::{Connection, TransactionBehavior};
use sync::constants::MAX_CLOCK_DRIFT_MS;
use sync::hlc::{tick, Hlc};

use crate::error::StoreError;
use crate::sync::register::{self, REGISTER};
use crate::sync::{account, millis};

/// Gives every register row whose HLC is more than `MAX_CLOCK_DRIFT_MS` ahead of `now` the HLC
/// `tick(now)` with this device's id (its state unchanged, §14.5 step 4); returns how many were
/// clamped. The device clock is not read, so a clock that ran ahead cannot keep a row ahead.
pub fn clamp(conn: &mut Connection, now: DateTime<Utc>) -> Result<usize, StoreError> {
    let tx = conn.transaction_with_behavior(TransactionBehavior::Immediate)?;
    let account = account::load(&tx)?.ok_or(StoreError::Corrupt)?;
    let now_ms = millis(now);
    let limit = now_ms.saturating_add(MAX_CLOCK_DRIFT_MS);
    let (ms, counter) = tick(now_ms, 0).ok_or(StoreError::Sync(sync::error::SyncError::DeviceClockWrong))?;
    let stamp = Hlc::new(ms, counter, account.device_id).ok_or(StoreError::Corrupt)?;
    let mut clamped = 0usize;
    for row in register::rows_in(&tx, REGISTER)? {
        if row.hlc.ms() <= limit {
            continue;
        }
        register::put(&tx, &row.restamped(stamp))?;
        clamped = clamped.saturating_add(1);
    }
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
    account::restart_head_mark(&tx, base_seq)?;
    tx.commit()?;
    Ok(())
}

/// The local part of a server reset (§14.5 step 3): this device takes `new_device` (the old id goes
/// to `sync_former_ids`), treats its own register as the source, clears its outbox and own ops (their
/// states are in the register that the reset snapshot uploads) and restarts `device_seq` at 1.
pub fn reset(conn: &mut Connection, new_device: sync::Uuid) -> Result<(), StoreError> {
    let tx = conn.transaction_with_behavior(TransactionBehavior::Immediate)?;
    let mut account = account::load(&tx)?.ok_or(StoreError::Corrupt)?;
    tx.execute(
        "INSERT OR IGNORE INTO sync_former_ids (device_id) VALUES (?1)",
        [account.device_id.hyphenated().to_string()],
    )?;
    tx.execute_batch("DELETE FROM sync_outbox; DELETE FROM sync_own_ops;")?;
    account.device_id = new_device;
    account.next_device_seq = 1;
    account.hlc_last = account.hlc_last.with_device(new_device);
    account::save(&tx, &account)?;
    tx.execute("DELETE FROM sync_pending_identity", [])?;
    tx.commit()?;
    Ok(())
}
