//! The storage traits of the three roles. A host runs each role call atomically (one transaction:
//! `BEGIN IMMEDIATE` natively, `transactionSync` in a Durable Object) and rolls it back only when a
//! storage call fails; the rules check everything before they write, so a refused request writes
//! nothing but its rate counters.

use uuid::Uuid;

use crate::model::{AccountRow, Bucket, DeviceRow, InviteRow, LoginRow, NameClaim, SnapshotRow, StoredOp, TokenRow};

/// A storage failure: the call is rolled back and answered `503 Unavailable`.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub struct StorageError;

pub type Stored<T> = Result<T, StorageError>;

/// Fixed-window rate buckets, in every role.
pub trait BucketStore {
    fn bucket(&self, key: &str) -> Stored<Option<Bucket>>;
    fn put_bucket(&mut self, bucket: &Bucket) -> Stored<()>;
    fn delete_buckets_before(&mut self, window_start: u64) -> Stored<()>;
    /// Whether any bucket's window started before `window_start` (a read, so a quiet call writes
    /// nothing; gate B L8).
    fn has_buckets_before(&self, window_start: u64) -> Stored<bool>;
}

/// One account's storage.
pub trait AccountStore: BucketStore {
    fn account(&self) -> Stored<Option<AccountRow>>;
    fn put_account(&mut self, row: &AccountRow) -> Stored<()>;
    /// Deletes the account row and everything else: the end of the deleted-account notice.
    fn delete_everything(&mut self) -> Stored<()>;

    fn devices(&self) -> Stored<Vec<DeviceRow>>;
    fn put_device(&mut self, row: &DeviceRow) -> Stored<()>;

    fn op_seq(&self, op_id: Uuid) -> Stored<Option<u64>>;
    /// Ops after `after` in seq order, at most `limit` of them.
    fn ops_after(&self, after: u64, limit: usize) -> Stored<Vec<StoredOp>>;
    /// `(seq, envelope bytes)` of the ops after `after`, at most `limit`, without loading them
    /// (gate B L7).
    fn op_sizes_after(&self, after: u64, limit: usize) -> Stored<Vec<(u64, u64)>>;
    fn insert_op(&mut self, op: &StoredOp) -> Stored<()>;
    /// Per device, the highest `device_seq` among the ops at or below `seq`, and their bytes.
    fn ops_through(&self, seq: u64) -> Stored<(Vec<(Uuid, u64)>, u64)>;
    fn delete_ops_through(&mut self, seq: u64) -> Stored<()>;
    /// Envelope bytes of every stored op.
    fn ops_bytes(&self) -> Stored<u64>;

    fn snapshots(&self) -> Stored<Vec<SnapshotRow>>;
    fn put_snapshot(&mut self, row: &SnapshotRow) -> Stored<()>;
    /// Deletes a snapshot row and its chunks.
    fn delete_snapshot(&mut self, snapshot_id: Uuid) -> Stored<()>;
    fn chunk(&self, snapshot_id: Uuid, index: u32) -> Stored<Option<Vec<u8>>>;
    fn put_chunk(&mut self, snapshot_id: Uuid, index: u32, bytes: &[u8]) -> Stored<()>;
    /// `(index, bytes)` of every stored chunk of a snapshot.
    fn chunk_sizes(&self, snapshot_id: Uuid) -> Stored<Vec<(u32, u64)>>;

    fn login(&self, nonce: &[u8]) -> Stored<Option<LoginRow>>;
    fn put_login(&mut self, row: &LoginRow) -> Stored<()>;
    fn delete_login(&mut self, nonce: &[u8]) -> Stored<()>;
    fn delete_logins_before(&mut self, created_at: u64) -> Stored<()>;
    fn has_logins_before(&self, created_at: u64) -> Stored<bool>;

    fn token(&self, token_hash: &[u8]) -> Stored<Option<TokenRow>>;
    fn put_token(&mut self, row: &TokenRow) -> Stored<()>;
    fn delete_token(&mut self, token_hash: &[u8]) -> Stored<()>;
    fn delete_tokens_expired(&mut self, now: u64) -> Stored<()>;
    fn has_tokens_expired(&self, now: u64) -> Stored<bool>;
    /// Every reauth and recovery token still kept.
    fn tokens(&self) -> Stored<Vec<TokenRow>>;
}

/// The storage of one object of the name role: the claims of its names and their buckets.
pub trait DirectoryStore: BucketStore {
    fn claim(&self, account_name: &str) -> Stored<Option<NameClaim>>;
    fn put_claim(&mut self, claim: &NameClaim) -> Stored<()>;
    fn delete_claim(&mut self, account_name: &str) -> Stored<()>;
    /// Every claim (a point-in-time copy in the tests).
    fn claims(&self) -> Stored<Vec<NameClaim>>;
}

/// The storage of one object of the address role: buckets only.
pub trait LimiterStore: BucketStore {}

/// The storage of the registration role's one object: invites and the first-account slot.
pub trait InviteStore {
    fn invite(&self, key: &[u8]) -> Stored<Option<InviteRow>>;
    fn put_invite(&mut self, row: &InviteRow) -> Stored<()>;
    fn delete_invite(&mut self, key: &[u8]) -> Stored<()>;
    /// Deletes every row whose `expires_at` is at or before `now`.
    fn delete_invites_expired(&mut self, now: u64) -> Stored<()>;
    /// Whether any row has run out (a read, so a quiet call writes nothing).
    fn has_invites_expired(&self, now: u64) -> Stored<bool>;
    /// Every row, in key order.
    fn invites(&self) -> Stored<Vec<InviteRow>>;
}
