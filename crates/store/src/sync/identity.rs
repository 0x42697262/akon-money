//! The identity check on open (§8): `:data` passes what the sealed identity file says (never the
//! secrets), and the store decides between resume, match, unknown and mismatch.

use rusqlite::{Connection, OptionalExtension, TransactionBehavior};
use sync::Uuid;

use crate::error::StoreError;
use crate::sync::account;
use crate::sync::rejoin::CLEAR_STAGE;
use crate::sync::snapshot::clear_sync_tables;

/// What the identity file said.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum Identity {
    Known { account_id: Uuid, device_id: Uuid },
    Missing,
    Unreadable,
}

/// The outcome of the check; only [`IdentityStatus::Mismatch`] changed anything destructive.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum IdentityStatus {
    Match,
    Resume { file_written: bool },
    Unknown,
    SignedOut,
    Mismatch,
}

/// Checks the identity in the order of §8 (resume, match, unknown, mismatch).
/// A stage left without a pending identity (a crash during a join's download) is deleted (§21 A8).
/// Only a readable identity naming another account, or a device id that is neither current nor
/// former, empties the `sync_*` tables; the domain tables are never touched.
pub fn check_on_open(conn: &mut Connection, identity: &Identity) -> Result<IdentityStatus, StoreError> {
    let tx = conn.transaction_with_behavior(TransactionBehavior::Immediate)?;
    let pending: Option<(String, String)> = tx
        .query_row("SELECT account_id, device_id FROM sync_pending_identity", [], |row| Ok((row.get(0)?, row.get(1)?)))
        .optional()?;
    let current = account::load(&tx)?;
    let named = match identity {
        Identity::Known { account_id, device_id } => Some((*account_id, *device_id)),
        Identity::Missing | Identity::Unreadable => None,
    };
    let status = if let Some((pending_account, pending_device)) = pending {
        let pending = (sync::ids::parse_canonical(&pending_account), sync::ids::parse_canonical(&pending_device));
        let file_written = named.is_some_and(|(account_id, device_id)| pending == (Some(account_id), Some(device_id)));
        if !file_written {
            tx.execute("DELETE FROM sync_pending_identity", [])?;
            tx.execute_batch(CLEAR_STAGE)?;
        }
        IdentityStatus::Resume { file_written }
    } else {
        tx.execute_batch(CLEAR_STAGE)?;
        match (named, current) {
            (Some((account_id, device_id)), Some(current)) => {
                let former: bool = tx.query_row(
                    "SELECT EXISTS (SELECT 1 FROM sync_former_ids WHERE device_id = ?1)",
                    [device_id.hyphenated().to_string()],
                    |row| row.get(0),
                )?;
                if former {
                    IdentityStatus::Resume { file_written: false }
                } else if current.account_id == account_id && current.device_id == device_id {
                    IdentityStatus::Match
                } else {
                    clear_sync_tables(&tx)?;
                    IdentityStatus::Mismatch
                }
            }
            (Some(_), None) => IdentityStatus::Unknown,
            (None, Some(_)) => IdentityStatus::Unknown,
            (None, None) if *identity == Identity::Unreadable => IdentityStatus::Unknown,
            (None, None) => IdentityStatus::SignedOut,
        }
    };
    tx.commit()?;
    Ok(status)
}
