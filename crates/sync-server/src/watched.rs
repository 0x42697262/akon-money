//! A test-only account store that counts the writes a call makes and the envelope bytes it loads
//! (phase 4 gate B L7, L8).

use std::cell::Cell;

use uuid::Uuid;

use crate::memory::MemoryAccount;
use crate::model::{AccountRow, Bucket, DeviceRow, LoginRow, SnapshotRow, StoredOp, TokenRow};
use crate::storage::{AccountStore, BucketStore, Stored};

#[derive(Default)]
pub struct Watched {
    pub inner: MemoryAccount,
    pub writes: Cell<u32>,
    pub loaded_envelope_bytes: Cell<usize>,
}

impl Watched {
    fn wrote(&self) {
        self.writes.set(self.writes.get().saturating_add(1));
    }

    pub fn take_writes(&self) -> u32 {
        self.writes.replace(0)
    }

    pub fn take_loaded(&self) -> usize {
        self.loaded_envelope_bytes.replace(0)
    }
}

impl BucketStore for Watched {
    fn bucket(&self, key: &str) -> Stored<Option<Bucket>> {
        self.inner.bucket(key)
    }
    fn put_bucket(&mut self, bucket: &Bucket) -> Stored<()> {
        self.wrote();
        self.inner.put_bucket(bucket)
    }
    fn has_buckets_before(&self, window_start: u64) -> Stored<bool> {
        self.inner.has_buckets_before(window_start)
    }
    fn delete_buckets_before(&mut self, window_start: u64) -> Stored<()> {
        self.wrote();
        self.inner.delete_buckets_before(window_start)
    }
}

impl AccountStore for Watched {
    fn account(&self) -> Stored<Option<AccountRow>> {
        self.inner.account()
    }
    fn put_account(&mut self, row: &AccountRow) -> Stored<()> {
        self.wrote();
        self.inner.put_account(row)
    }
    fn delete_everything(&mut self) -> Stored<()> {
        self.wrote();
        self.inner.delete_everything()
    }
    fn devices(&self) -> Stored<Vec<DeviceRow>> {
        self.inner.devices()
    }
    fn put_device(&mut self, row: &DeviceRow) -> Stored<()> {
        self.wrote();
        self.inner.put_device(row)
    }
    fn op_seq(&self, op_id: Uuid) -> Stored<Option<u64>> {
        self.inner.op_seq(op_id)
    }
    fn ops_after(&self, after: u64, limit: usize) -> Stored<Vec<StoredOp>> {
        let ops = self.inner.ops_after(after, limit)?;
        let bytes = ops.iter().map(|op| op.envelope.len()).fold(0usize, usize::saturating_add);
        self.loaded_envelope_bytes.set(self.loaded_envelope_bytes.get().saturating_add(bytes));
        Ok(ops)
    }
    fn op_sizes_after(&self, after: u64, limit: usize) -> Stored<Vec<(u64, u64)>> {
        self.inner.op_sizes_after(after, limit)
    }
    fn insert_op(&mut self, op: &StoredOp) -> Stored<()> {
        self.wrote();
        self.inner.insert_op(op)
    }
    fn ops_through(&self, seq: u64) -> Stored<(Vec<(Uuid, u64)>, u64)> {
        self.inner.ops_through(seq)
    }
    fn delete_ops_through(&mut self, seq: u64) -> Stored<()> {
        self.wrote();
        self.inner.delete_ops_through(seq)
    }
    fn ops_bytes(&self) -> Stored<u64> {
        self.inner.ops_bytes()
    }
    fn snapshots(&self) -> Stored<Vec<SnapshotRow>> {
        self.inner.snapshots()
    }
    fn put_snapshot(&mut self, row: &SnapshotRow) -> Stored<()> {
        self.wrote();
        self.inner.put_snapshot(row)
    }
    fn delete_snapshot(&mut self, snapshot_id: Uuid) -> Stored<()> {
        self.wrote();
        self.inner.delete_snapshot(snapshot_id)
    }
    fn chunk(&self, snapshot_id: Uuid, index: u32) -> Stored<Option<Vec<u8>>> {
        self.inner.chunk(snapshot_id, index)
    }
    fn put_chunk(&mut self, snapshot_id: Uuid, index: u32, bytes: &[u8]) -> Stored<()> {
        self.wrote();
        self.inner.put_chunk(snapshot_id, index, bytes)
    }
    fn chunk_sizes(&self, snapshot_id: Uuid) -> Stored<Vec<(u32, u64)>> {
        self.inner.chunk_sizes(snapshot_id)
    }
    fn login(&self, nonce: &[u8]) -> Stored<Option<LoginRow>> {
        self.inner.login(nonce)
    }
    fn put_login(&mut self, row: &LoginRow) -> Stored<()> {
        self.wrote();
        self.inner.put_login(row)
    }
    fn delete_login(&mut self, nonce: &[u8]) -> Stored<()> {
        self.wrote();
        self.inner.delete_login(nonce)
    }
    fn has_logins_before(&self, created_at: u64) -> Stored<bool> {
        self.inner.has_logins_before(created_at)
    }
    fn delete_logins_before(&mut self, created_at: u64) -> Stored<()> {
        self.wrote();
        self.inner.delete_logins_before(created_at)
    }
    fn token(&self, token_hash: &[u8]) -> Stored<Option<TokenRow>> {
        self.inner.token(token_hash)
    }
    fn put_token(&mut self, row: &TokenRow) -> Stored<()> {
        self.wrote();
        self.inner.put_token(row)
    }
    fn delete_token(&mut self, token_hash: &[u8]) -> Stored<()> {
        self.wrote();
        self.inner.delete_token(token_hash)
    }
    fn has_tokens_expired(&self, now: u64) -> Stored<bool> {
        self.inner.has_tokens_expired(now)
    }
    fn delete_tokens_expired(&mut self, now: u64) -> Stored<()> {
        self.wrote();
        self.inner.delete_tokens_expired(now)
    }
    fn tokens(&self) -> Stored<Vec<TokenRow>> {
        self.inner.tokens()
    }
}
