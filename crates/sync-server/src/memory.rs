//! In-memory storage for the roles. [`atomic`] runs a call on a copy and keeps it only when
//! no storage call failed, like a transaction.

use std::collections::BTreeMap;

use uuid::Uuid;

use crate::model::{AccountRow, Bucket, DeviceRow, InviteRow, LoginRow, NameClaim, SnapshotRow, StoredOp, TokenRow};
use crate::storage::{AccountStore, BucketStore, DirectoryStore, InviteStore, LimiterStore, Stored};

/// Runs `call` on a copy of `store` and keeps the copy only if it returned `Ok`.
pub fn atomic<S: Clone, T, E>(store: &mut S, call: impl FnOnce(&mut S) -> Result<T, E>) -> Result<T, E> {
    let mut working = store.clone();
    let result = call(&mut working)?;
    *store = working;
    Ok(result)
}

#[derive(Debug, Clone, Default)]
pub struct MemoryBuckets(BTreeMap<String, Bucket>);

impl BucketStore for MemoryBuckets {
    fn bucket(&self, key: &str) -> Stored<Option<Bucket>> {
        Ok(self.0.get(key).cloned())
    }

    fn put_bucket(&mut self, bucket: &Bucket) -> Stored<()> {
        self.0.insert(bucket.key.clone(), bucket.clone());
        Ok(())
    }

    fn delete_buckets_before(&mut self, window_start: u64) -> Stored<()> {
        self.0.retain(|_, bucket| bucket.window_start >= window_start);
        Ok(())
    }

    fn has_buckets_before(&self, window_start: u64) -> Stored<bool> {
        Ok(self.0.values().any(|bucket| bucket.window_start < window_start))
    }
}

/// One account in memory.
#[derive(Debug, Clone, Default)]
pub struct MemoryAccount {
    pub buckets: MemoryBuckets,
    pub account: Option<AccountRow>,
    pub devices: BTreeMap<Uuid, DeviceRow>,
    pub ops: BTreeMap<u64, StoredOp>,
    pub snapshots: BTreeMap<Uuid, SnapshotRow>,
    pub chunks: BTreeMap<(Uuid, u32), Vec<u8>>,
    pub logins: BTreeMap<Vec<u8>, LoginRow>,
    pub tokens: BTreeMap<Vec<u8>, TokenRow>,
}

impl BucketStore for MemoryAccount {
    fn bucket(&self, key: &str) -> Stored<Option<Bucket>> {
        self.buckets.bucket(key)
    }

    fn put_bucket(&mut self, bucket: &Bucket) -> Stored<()> {
        self.buckets.put_bucket(bucket)
    }

    fn delete_buckets_before(&mut self, window_start: u64) -> Stored<()> {
        self.buckets.delete_buckets_before(window_start)
    }

    fn has_buckets_before(&self, window_start: u64) -> Stored<bool> {
        self.buckets.has_buckets_before(window_start)
    }
}

impl AccountStore for MemoryAccount {
    fn account(&self) -> Stored<Option<AccountRow>> {
        Ok(self.account.clone())
    }

    fn put_account(&mut self, row: &AccountRow) -> Stored<()> {
        self.account = Some(row.clone());
        Ok(())
    }

    fn delete_everything(&mut self) -> Stored<()> {
        *self = Self::default();
        Ok(())
    }

    fn devices(&self) -> Stored<Vec<DeviceRow>> {
        Ok(self.devices.values().cloned().collect())
    }

    fn put_device(&mut self, row: &DeviceRow) -> Stored<()> {
        self.devices.insert(row.device_id, row.clone());
        Ok(())
    }

    fn op_seq(&self, op_id: Uuid) -> Stored<Option<u64>> {
        Ok(self.ops.values().find(|op| op.op_id == op_id).map(|op| op.seq))
    }

    fn ops_after(&self, after: u64, limit: usize) -> Stored<Vec<StoredOp>> {
        Ok(self.ops.range(after.saturating_add(1)..).take(limit).map(|(_, op)| op.clone()).collect())
    }

    fn op_sizes_after(&self, after: u64, limit: usize) -> Stored<Vec<(u64, u64)>> {
        Ok(self
            .ops
            .range(after.saturating_add(1)..)
            .take(limit)
            .map(|(seq, op)| (*seq, u64::try_from(op.envelope.len()).unwrap_or(u64::MAX)))
            .collect())
    }

    fn insert_op(&mut self, op: &StoredOp) -> Stored<()> {
        self.ops.insert(op.seq, op.clone());
        Ok(())
    }

    fn ops_through(&self, seq: u64) -> Stored<(Vec<(Uuid, u64)>, u64)> {
        let mut highest: BTreeMap<Uuid, u64> = BTreeMap::new();
        let mut bytes = 0u64;
        for op in self.ops.range(..=seq).map(|(_, op)| op) {
            let entry = highest.entry(op.device_id).or_default();
            *entry = (*entry).max(op.device_seq);
            bytes = bytes.saturating_add(u64::try_from(op.envelope.len()).unwrap_or(u64::MAX));
        }
        Ok((highest.into_iter().collect(), bytes))
    }

    fn delete_ops_through(&mut self, seq: u64) -> Stored<()> {
        self.ops.retain(|stored_seq, _| *stored_seq > seq);
        Ok(())
    }

    fn ops_bytes(&self) -> Stored<u64> {
        Ok(self
            .ops
            .values()
            .map(|op| u64::try_from(op.envelope.len()).unwrap_or(u64::MAX))
            .fold(0u64, u64::saturating_add))
    }

    fn snapshots(&self) -> Stored<Vec<SnapshotRow>> {
        Ok(self.snapshots.values().cloned().collect())
    }

    fn put_snapshot(&mut self, row: &SnapshotRow) -> Stored<()> {
        self.snapshots.insert(row.snapshot_id, row.clone());
        Ok(())
    }

    fn delete_snapshot(&mut self, snapshot_id: Uuid) -> Stored<()> {
        self.snapshots.remove(&snapshot_id);
        self.chunks.retain(|(id, _), _| *id != snapshot_id);
        Ok(())
    }

    fn chunk(&self, snapshot_id: Uuid, index: u32) -> Stored<Option<Vec<u8>>> {
        Ok(self.chunks.get(&(snapshot_id, index)).cloned())
    }

    fn put_chunk(&mut self, snapshot_id: Uuid, index: u32, bytes: &[u8]) -> Stored<()> {
        self.chunks.insert((snapshot_id, index), bytes.to_vec());
        Ok(())
    }

    fn chunk_sizes(&self, snapshot_id: Uuid) -> Stored<Vec<(u32, u64)>> {
        Ok(self
            .chunks
            .iter()
            .filter(|((id, _), _)| *id == snapshot_id)
            .map(|((_, index), bytes)| (*index, u64::try_from(bytes.len()).unwrap_or(u64::MAX)))
            .collect())
    }

    fn login(&self, nonce: &[u8]) -> Stored<Option<LoginRow>> {
        Ok(self.logins.get(nonce).cloned())
    }

    fn put_login(&mut self, row: &LoginRow) -> Stored<()> {
        self.logins.insert(row.nonce.clone(), row.clone());
        Ok(())
    }

    fn delete_login(&mut self, nonce: &[u8]) -> Stored<()> {
        self.logins.remove(nonce);
        Ok(())
    }

    fn delete_logins_before(&mut self, created_at: u64) -> Stored<()> {
        self.logins.retain(|_, row| row.created_at >= created_at);
        Ok(())
    }

    fn has_logins_before(&self, created_at: u64) -> Stored<bool> {
        Ok(self.logins.values().any(|row| row.created_at < created_at))
    }

    fn token(&self, token_hash: &[u8]) -> Stored<Option<TokenRow>> {
        Ok(self.tokens.get(token_hash).cloned())
    }

    fn put_token(&mut self, row: &TokenRow) -> Stored<()> {
        self.tokens.insert(row.token_hash.clone(), row.clone());
        Ok(())
    }

    fn delete_token(&mut self, token_hash: &[u8]) -> Stored<()> {
        self.tokens.remove(token_hash);
        Ok(())
    }

    fn delete_tokens_expired(&mut self, now: u64) -> Stored<()> {
        self.tokens.retain(|_, row| row.expires_at > now);
        Ok(())
    }

    fn has_tokens_expired(&self, now: u64) -> Stored<bool> {
        Ok(self.tokens.values().any(|row| row.expires_at <= now))
    }

    fn tokens(&self) -> Stored<Vec<TokenRow>> {
        Ok(self.tokens.values().cloned().collect())
    }
}

/// One object of the name role in memory.
#[derive(Debug, Clone, Default)]
pub struct MemoryDirectory {
    pub buckets: MemoryBuckets,
    pub claims: BTreeMap<String, NameClaim>,
}

impl BucketStore for MemoryDirectory {
    fn bucket(&self, key: &str) -> Stored<Option<Bucket>> {
        self.buckets.bucket(key)
    }

    fn put_bucket(&mut self, bucket: &Bucket) -> Stored<()> {
        self.buckets.put_bucket(bucket)
    }

    fn delete_buckets_before(&mut self, window_start: u64) -> Stored<()> {
        self.buckets.delete_buckets_before(window_start)
    }

    fn has_buckets_before(&self, window_start: u64) -> Stored<bool> {
        self.buckets.has_buckets_before(window_start)
    }
}

impl DirectoryStore for MemoryDirectory {
    fn claim(&self, account_name: &str) -> Stored<Option<NameClaim>> {
        Ok(self.claims.get(account_name).cloned())
    }

    fn put_claim(&mut self, claim: &NameClaim) -> Stored<()> {
        self.claims.insert(claim.account_name.clone(), claim.clone());
        Ok(())
    }

    fn delete_claim(&mut self, account_name: &str) -> Stored<()> {
        self.claims.remove(account_name);
        Ok(())
    }

    fn claims(&self) -> Stored<Vec<NameClaim>> {
        Ok(self.claims.values().cloned().collect())
    }
}

/// One client address in memory.
#[derive(Debug, Clone, Default)]
pub struct MemoryLimiter(pub MemoryBuckets);

impl BucketStore for MemoryLimiter {
    fn bucket(&self, key: &str) -> Stored<Option<Bucket>> {
        self.0.bucket(key)
    }

    fn put_bucket(&mut self, bucket: &Bucket) -> Stored<()> {
        self.0.put_bucket(bucket)
    }

    fn delete_buckets_before(&mut self, window_start: u64) -> Stored<()> {
        self.0.delete_buckets_before(window_start)
    }

    fn has_buckets_before(&self, window_start: u64) -> Stored<bool> {
        self.0.has_buckets_before(window_start)
    }
}

impl LimiterStore for MemoryLimiter {}

/// The registration role in memory.
#[derive(Debug, Clone, Default)]
pub struct MemoryInvites(pub BTreeMap<Vec<u8>, InviteRow>);

impl InviteStore for MemoryInvites {
    fn invite(&self, key: &[u8]) -> Stored<Option<InviteRow>> {
        Ok(self.0.get(key).cloned())
    }

    fn put_invite(&mut self, row: &InviteRow) -> Stored<()> {
        self.0.insert(row.key.clone(), row.clone());
        Ok(())
    }

    fn delete_invite(&mut self, key: &[u8]) -> Stored<()> {
        self.0.remove(key);
        Ok(())
    }

    fn delete_invites_expired(&mut self, now: u64) -> Stored<()> {
        self.0.retain(|_, row| row.expires_at > now);
        Ok(())
    }

    fn has_invites_expired(&self, now: u64) -> Stored<bool> {
        Ok(self.0.values().any(|row| row.expires_at <= now))
    }

    fn invites(&self) -> Stored<Vec<InviteRow>> {
        Ok(self.0.values().cloned().collect())
    }
}
