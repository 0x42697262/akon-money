//! The daily copy (`docs/sync-protocol.md` §11, phase 4): every `SERVER_BACKUP_INTERVAL` an alarm
//! copies the account's rows to a private bucket (R2 on Cloudflare), in parts small enough for a
//! Worker's memory. Everything copied is encrypted or not secret: ops, the committed snapshot's
//! chunks, the wraps, the OPAQUE record and the device rows with their token hashes. Login states,
//! reauth and recovery tokens and rate buckets are never copied.
//!
//! The host writes [`alarm`]'s manifest's parts in order, then calls [`verify`]; a copy that no
//! longer matches (a compaction ran in between) is written again at the next alarm. Restoring a
//! copy is a rollback: devices detect it and the owner runs a server reset (§14.5).

use serde::{Deserialize, Serialize};
use sync::wire::{Bytes, WireError};
use uuid::Uuid;

use crate::account::Answer;
use crate::constants::{MS_PER_DAY, MS_PER_HOUR, PULL_PAGE_MAX, SERVER_BACKUP_INTERVAL_MS};
use crate::model::{AccountRow, DeviceRow, StoredOp};
use crate::storage::{AccountStore, Stored};

/// The format of a copy's parts.
pub const BACKUP_FORMAT: u32 = 1;
/// How long a copy that did not verify waits before the next try.
pub const BACKUP_RETRY_MS: u64 = MS_PER_HOUR;

/// What one copy holds: the account, its day, and how many parts follow the account part.
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct BackupManifest {
    pub format: u32,
    pub account_id: Uuid,
    /// The UTC day number the copy belongs to (its object names use it).
    pub day: u64,
    pub head_seq: u64,
    pub snapshot_id: Option<Uuid>,
    pub snapshot_base_seq: u64,
    pub chunk_count: u32,
    /// Seq ranges `(after, through]` of the op parts, in order.
    pub op_ranges: Vec<(u64, u64)>,
}

impl BackupManifest {
    /// Parts: the account part, then the op parts, then one part per snapshot chunk.
    pub fn part_count(&self) -> u32 {
        let ops = u32::try_from(self.op_ranges.len()).unwrap_or(u32::MAX);
        1u32.saturating_add(ops).saturating_add(self.chunk_count)
    }

    /// The object name of a part under the account's prefix.
    pub fn part_name(&self, index: u32) -> String {
        format!("{}/day-{}/part-{index:06}", account_prefix(self.account_id), self.day)
    }

    /// The object name of the manifest, written last.
    pub fn manifest_name(&self) -> String {
        format!("{}/day-{}/manifest.json", account_prefix(self.account_id), self.day)
    }
}

/// Every object of an account starts with this.
pub fn account_prefix(account_id: Uuid) -> String {
    format!("accounts/{account_id}")
}

/// The first part: the account row and the device rows.
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct AccountPart {
    pub format: u32,
    pub account: AccountRow,
    pub devices: Vec<DeviceRow>,
}

/// An op part.
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct OpsPart {
    pub ops: Vec<StoredOp>,
}

/// The manifest of a copy that is due, and the next try moved `BACKUP_RETRY_MS` on (only
/// [`done`] moves it a whole interval, so a copy the bucket refused is tried again within the
/// hour); none when not due. A deleted account whose copies are still there answers
/// [`Answer::DeleteCopies`] at every alarm until [`copies_deleted`] (gate B L5).
pub fn alarm(store: &mut impl AccountStore, now: u64, account_id: Uuid) -> Stored<Result<Answer, WireError>> {
    let Some(mut account) = store.account()? else {
        return Ok(Ok(Answer::Backup { manifest: None }));
    };
    if account.account_id == account_id && account.deleted_at.is_some() && !account.copies_deleted {
        return Ok(Ok(Answer::DeleteCopies { account_id }));
    }
    if account.deleted_at.is_some() || now < account.next_backup_at || account.account_id != account_id {
        return Ok(Ok(Answer::Backup { manifest: None }));
    }
    let mut op_ranges = Vec::new();
    let mut after = account.snapshot_base_seq;
    while after < account.head_seq {
        let (_, last) = crate::account::page_cut(&store.op_sizes_after(after, PULL_PAGE_MAX)?);
        let Some(through) = last else {
            break;
        };
        op_ranges.push((after, through));
        after = through;
    }
    let chunk_count = match account.snapshot_id {
        Some(id) => store.snapshots()?.into_iter().find(|row| row.snapshot_id == id).map_or(0, |row| row.chunk_count),
        None => 0,
    };
    let manifest = BackupManifest {
        format: BACKUP_FORMAT,
        account_id,
        day: now / MS_PER_DAY,
        head_seq: account.head_seq,
        snapshot_id: account.snapshot_id,
        snapshot_base_seq: account.snapshot_base_seq,
        chunk_count,
        op_ranges,
    };
    account.next_backup_at = now.saturating_add(BACKUP_RETRY_MS);
    store.put_account(&account)?;
    Ok(Ok(Answer::Backup { manifest: Some(manifest) }))
}

/// Part `index` of the copy `manifest` describes, read now.
pub fn part(store: &impl AccountStore, manifest: &BackupManifest, index: u32) -> Stored<Result<Answer, WireError>> {
    let Some(account) = store.account()? else {
        return Ok(Err(WireError::NotFound));
    };
    if account.deleted_at.is_some() {
        return Ok(Ok(Answer::DeleteCopies { account_id: account.account_id }));
    }
    let octets = |body: Vec<u8>| Ok(Answer::Octets { body: Bytes(body) });
    if index == 0 {
        let part = AccountPart { format: BACKUP_FORMAT, account, devices: store.devices()? };
        return Ok(serde_json::to_vec(&part).map_or(Err(WireError::NotFound), octets));
    }
    let op_parts = u32::try_from(manifest.op_ranges.len()).unwrap_or(u32::MAX);
    let position = index.saturating_sub(1);
    if position < op_parts {
        let Some((after, through)) = manifest.op_ranges.get(usize::try_from(position).unwrap_or(usize::MAX)) else {
            return Ok(Err(WireError::NotFound));
        };
        let count = usize::try_from(through.saturating_sub(*after)).unwrap_or(PULL_PAGE_MAX).min(PULL_PAGE_MAX);
        let ops: Vec<StoredOp> = store.ops_after(*after, count)?.into_iter().filter(|op| op.seq <= *through).collect();
        return Ok(serde_json::to_vec(&OpsPart { ops }).map_or(Err(WireError::NotFound), octets));
    }
    let chunk = position.saturating_sub(op_parts);
    let Some(snapshot_id) = manifest.snapshot_id.filter(|id| account.snapshot_id == Some(*id)) else {
        return Ok(Err(WireError::NotFound));
    };
    Ok(match store.chunk(snapshot_id, chunk)? {
        Some(bytes) => octets(bytes),
        None => Err(WireError::NotFound),
    })
}

/// Whether the copy `manifest` describes still matches: the same snapshot and the same head, so
/// every op and chunk it lists was still there and the account part, read after the manifest, holds
/// no seq beyond its op parts. A copy that does not match is tried again after `BACKUP_RETRY_MS`.
pub fn verify(store: &mut impl AccountStore, now: u64, manifest: &BackupManifest) -> Stored<Result<Answer, WireError>> {
    let Some(mut account) = store.account()? else {
        return Ok(Ok(Answer::Verified { matches: false }));
    };
    if account.deleted_at.is_some() {
        return Ok(Ok(Answer::DeleteCopies { account_id: account.account_id }));
    }
    let matches = account.snapshot_id == manifest.snapshot_id
        && account.snapshot_base_seq == manifest.snapshot_base_seq
        && account.head_seq == manifest.head_seq;
    if !matches && account.deleted_at.is_none() {
        account.next_backup_at = now.saturating_add(BACKUP_RETRY_MS);
        store.put_account(&account)?;
    }
    Ok(Ok(Answer::Verified { matches }))
}

/// The copy's manifest is written: the next copy is due after `SERVER_BACKUP_INTERVAL`.
pub fn done(store: &mut impl AccountStore, now: u64) -> Stored<Result<Answer, WireError>> {
    match store.account()? {
        Some(account) if account.deleted_at.is_some() => {
            Ok(Ok(Answer::DeleteCopies { account_id: account.account_id }))
        }
        Some(mut account) => {
            account.next_backup_at = now.saturating_add(SERVER_BACKUP_INTERVAL_MS);
            store.put_account(&account)?;
            Ok(Ok(Answer::NoContent))
        }
        None => Ok(Ok(Answer::NoContent)),
    }
}

/// A deleted account's copies are gone from the bucket.
pub fn copies_deleted(store: &mut impl AccountStore) -> Stored<Result<Answer, WireError>> {
    if let Some(account) = store.account()?.filter(|account| account.deleted_at.is_some()) {
        store.put_account(&AccountRow { copies_deleted: true, ..account })?;
    }
    Ok(Ok(Answer::NoContent))
}

/// Calls the account a copy is made of (the account's own storage inside a Durable Object, the
/// host in the tests).
#[allow(async_fn_in_trait)]
pub trait AccountCaller {
    async fn call(&self, call: crate::account::AccountCall) -> Result<Result<Answer, WireError>, WireError>;
}

/// Where the copy's objects go (a private R2 bucket on Cloudflare).
#[allow(async_fn_in_trait)]
pub trait CopySink {
    async fn put(&self, name: &str, bytes: Vec<u8>) -> Result<(), WireError>;
    /// Deletes every object whose name starts with `prefix`; an error leaves some for a retry.
    async fn delete_prefix(&self, prefix: &str) -> Result<(), WireError>;
}

/// Runs the alarm: when a copy is due, writes its parts, then its manifest once it verifies.
/// Returns whether a complete copy was written.
/// Deletes a deleted account's copies, then records that they are gone.
async fn delete_copies(
    account: &impl AccountCaller,
    sink: &impl CopySink,
    account_id: Uuid,
) -> Result<bool, WireError> {
    sink.delete_prefix(&format!("{}/", account_prefix(account_id))).await?;
    account.call(crate::account::AccountCall::CopiesDeleted).await??;
    Ok(false)
}

/// Runs the alarm. Every account call after an await of the bucket answers `DeleteCopies` once the
/// account was deleted meanwhile (a Durable Object runs other requests while it awaits R2): the run
/// then deletes the copies again, so a part it put after the deletion's own sweep never stays
/// (gate B round 2, L2).
pub async fn run_alarm(account: &impl AccountCaller, sink: &impl CopySink) -> Result<bool, WireError> {
    let manifest = match account.call(crate::account::AccountCall::Alarm).await?? {
        Answer::Backup { manifest: Some(manifest) } => manifest,
        Answer::DeleteCopies { account_id } => return delete_copies(account, sink, account_id).await,
        _ => return Ok(false),
    };
    for index in 0..manifest.part_count() {
        let call = crate::account::AccountCall::BackupPart { manifest: manifest.clone(), index };
        let body = match account.call(call).await?? {
            Answer::Octets { body } => body,
            Answer::DeleteCopies { account_id } => return delete_copies(account, sink, account_id).await,
            _ => return Err(WireError::NotFound),
        };
        sink.put(&manifest.part_name(index), body.0).await?;
    }
    match account.call(crate::account::AccountCall::BackupVerify { manifest: manifest.clone() }).await?? {
        Answer::Verified { matches: true } => {}
        Answer::DeleteCopies { account_id } => return delete_copies(account, sink, account_id).await,
        _ => return Ok(false),
    }
    let text = serde_json::to_vec(&manifest).map_err(|_| WireError::Unavailable { retry_after_s: 1 })?;
    sink.put(&manifest.manifest_name(), text).await?;
    match account.call(crate::account::AccountCall::BackupDone).await?? {
        Answer::DeleteCopies { account_id } => delete_copies(account, sink, account_id).await,
        _ => Ok(true),
    }
}
