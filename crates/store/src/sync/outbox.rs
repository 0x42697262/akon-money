//! The push side of the outbox (§8, §9): ops in `device_seq` order with their headers, and the
//! acknowledgment that moves them to `sync_own_ops`. Encryption is phase 3: the caller seals the
//! padded body.

use rusqlite::{params, Connection, OptionalExtension, TransactionBehavior};
use sync::constants::FORMAT_VERSION;
use sync::envelope::{AeadSealer, OpHeader, Sealer};
use sync::error::SyncError;
use sync::ids::parse_canonical;
use sync::padding::pad;
use sync::Uuid;

use crate::error::StoreError;
use crate::sync::account;

/// One op ready to seal and push.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct OutgoingOp {
    pub header: OpHeader,
    pub padded_body: Vec<u8>,
}

/// The server's answer for one pushed op: its seq, or none when it was a compacted duplicate.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub struct Ack {
    pub op_id: Uuid,
    pub seq: Option<u64>,
}

/// Up to `max_ops` outbox rows in `device_seq` order, with their headers and padded bodies.
pub fn pending(conn: &Connection, max_ops: usize) -> Result<Vec<OutgoingOp>, StoreError> {
    let Some(account) = account::load(conn)? else {
        return Ok(Vec::new());
    };
    let limit = i64::try_from(max_ops).unwrap_or(i64::MAX);
    let mut statement =
        conn.prepare("SELECT device_seq, op_id, payload FROM sync_outbox ORDER BY device_seq LIMIT ?1")?;
    let rows = statement
        .query_map([limit], |row| Ok((row.get::<_, i64>(0)?, row.get::<_, String>(1)?, row.get::<_, String>(2)?)))?;
    let mut ops = Vec::new();
    for row in rows {
        let (device_seq, op_id, payload) = row?;
        let header = OpHeader {
            format_version: FORMAT_VERSION,
            account_id: account.account_id,
            op_id: parse_canonical(&op_id).ok_or(StoreError::Corrupt)?,
            device_id: account.device_id,
            device_seq: u64::try_from(device_seq).map_err(|_| StoreError::Corrupt)?,
            key_epoch: account.key_epoch,
        };
        let padded_body = pad(payload.as_bytes()).ok_or(StoreError::Corrupt)?;
        ops.push(OutgoingOp { header, padded_body });
    }
    Ok(ops)
}

/// [`pending`], sealed for `POST /v1/ops` under the current epoch's `K_op` (§9 push step 1).
pub fn sealed_pending(conn: &Connection, max_ops: usize, sealer: &AeadSealer) -> Result<Vec<Vec<u8>>, StoreError> {
    pending(conn, max_ops)?
        .iter()
        .map(|op| sealer.seal(&op.header, &op.padded_body).ok_or(StoreError::Sync(SyncError::CryptoFailed)))
        .collect()
}

/// Moves acknowledged rows to `sync_own_ops`, raises this device's `last_device_seq`, and moves
/// `pulled_seq` over newly stored ops that follow it without a gap (§9 push step 3).
pub fn acknowledge(conn: &mut Connection, acks: &[Ack]) -> Result<(), StoreError> {
    let tx = conn.transaction_with_behavior(TransactionBehavior::Immediate)?;
    let Some(mut account) = account::load(&tx)? else {
        return Ok(());
    };
    for ack in acks {
        let op_id = ack.op_id.hyphenated().to_string();
        let device_seq: Option<i64> = tx
            .query_row("SELECT device_seq FROM sync_outbox WHERE op_id = ?1", [&op_id], |row| row.get(0))
            .optional()?;
        if let Some(device_seq) = device_seq {
            move_to_own_ops(&tx, account.device_id, device_seq, &op_id)?;
        }
    }
    let mut seqs: Vec<u64> = acks.iter().filter_map(|ack| ack.seq).collect();
    seqs.sort_unstable();
    if let Some(highest) = seqs.last() {
        account::raise_head_mark(&tx, *highest)?;
    }
    for seq in seqs {
        if Some(seq) == account.pulled_seq.checked_add(1) {
            account.pulled_seq = seq;
        }
    }
    account::save(&tx, &account)?;
    tx.commit()?;
    Ok(())
}

/// Moves one acknowledged outbox row to `sync_own_ops` and raises this device's seq.
pub(crate) fn move_to_own_ops(conn: &Connection, device: Uuid, device_seq: i64, op_id: &str) -> Result<(), StoreError> {
    conn.execute("INSERT OR IGNORE INTO sync_own_ops (device_seq, op_id) VALUES (?1, ?2)", params![device_seq, op_id])?;
    conn.execute("DELETE FROM sync_outbox WHERE op_id = ?1", [op_id])?;
    raise_device_seq(conn, device, device_seq)
}

pub(crate) fn raise_device_seq(conn: &Connection, device: Uuid, device_seq: i64) -> Result<(), StoreError> {
    conn.execute(
        "INSERT INTO sync_device_seq (device_id, last_device_seq) VALUES (?1, ?2)
         ON CONFLICT(device_id) DO UPDATE SET last_device_seq = max(last_device_seq, excluded.last_device_seq)",
        params![device.hyphenated().to_string(), device_seq],
    )?;
    Ok(())
}

/// How many captured edits wait in the outbox (not yet acknowledged by the server).
pub fn pending_count(conn: &Connection) -> Result<u64, StoreError> {
    let count: i64 = conn.query_row("SELECT COUNT(*) FROM sync_outbox", [], |row| row.get(0))?;
    Ok(u64::try_from(count).unwrap_or_default())
}
