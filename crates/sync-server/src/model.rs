//! The rows the server stores. Nothing here is a secret: bodies and snapshots are encrypted, wraps
//! are sealed, tokens are kept only as SHA-256 hashes, and the OPAQUE record is the password file.
//! OPAQUE login states hold ephemeral server keys: they live at most `REAUTH_TTL` and never go into
//! a backup.

use serde::{Deserialize, Serialize};
use uuid::Uuid;

/// One account's state (its single row).
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct AccountRow {
    pub account_id: Uuid,
    pub account_name: String,
    pub ksf_version: u32,
    /// The serialized OPAQUE `ServerRegistration`; empty after deletion.
    pub password_file: Vec<u8>,
    pub key_epoch: u32,
    pub head_seq: u64,
    pub wrap_p: Vec<u8>,
    pub wrap_r: Vec<u8>,
    pub wrap_r_created_by: Uuid,
    pub recovery_key_confirmed_version: u32,
    pub recovery_auth_hash: Vec<u8>,
    pub snapshot_id: Option<Uuid>,
    pub snapshot_base_seq: u64,
    pub created_at: u64,
    /// Set by `DELETE /account`; the row then keeps only the id (§15).
    pub deleted_at: Option<u64>,
    /// `MAX_OPS_PER_DAY`: the UTC day number and the ops stored on it.
    pub ops_day: u64,
    pub ops_today: u64,
    /// Failed re-auths in the current hour window and the slow-down (§17).
    pub auth_failures: u32,
    pub auth_failures_since: u64,
    pub auth_blocked_until: u64,
    /// When the daily copy runs next (§11).
    pub next_backup_at: u64,
    /// A deleted account's copies are gone from the bucket (§11: `DELETE /account` deletes them).
    #[serde(default)]
    pub copies_deleted: bool,
}

/// One device row; a revoked row stays so its past ops stay valid and its token hash is still
/// recognized as a `prior_device_token`.
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct DeviceRow {
    pub device_id: Uuid,
    pub token_hash: Vec<u8>,
    pub name: Vec<u8>,
    pub created_at: u64,
    /// `None` until the token is first used (`DEVICE_ACTIVATION_TTL`).
    pub last_seen_at: Option<u64>,
    pub revoked_at: Option<u64>,
    /// A reset login's row: it expires then unless `/keys/rotate` with `reset: true` follows.
    pub reset_expires_at: Option<u64>,
    pub last_device_seq: u64,
    /// The highest `device_seq` of this device's ops a compaction deleted (§15).
    pub compacted_device_seq: u64,
}

impl DeviceRow {
    /// Live: not revoked, and not a reset row that ran out.
    pub fn is_live(&self, now: u64) -> bool {
        self.revoked_at.is_none() && self.reset_expires_at.is_none_or(|expires| now < expires)
    }
}

/// One stored op.
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct StoredOp {
    pub seq: u64,
    pub op_id: Uuid,
    pub device_id: Uuid,
    pub device_seq: u64,
    pub envelope: Vec<u8>,
}

/// A staged or the committed snapshot.
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct SnapshotRow {
    pub snapshot_id: Uuid,
    pub device_id: Uuid,
    pub key_epoch: u32,
    pub base_seq: u64,
    pub chunk_count: u32,
    pub total_bytes: u64,
    pub created_at: u64,
    pub committed: bool,
}

/// What an OPAQUE login state is for.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
#[serde(tag = "purpose", rename_all = "snake_case")]
pub enum LoginPurpose {
    SignIn,
    Reset,
    Reauth { device_id: Uuid },
}

/// An OPAQUE login between its start and its finish.
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct LoginRow {
    pub nonce: Vec<u8>,
    pub state: Vec<u8>,
    pub purpose: LoginPurpose,
    /// The login presented a recognized prior device token: a failure counts toward the slow-down.
    pub prior_token: bool,
    pub created_at: u64,
}

/// What a short-lived token grants.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
#[serde(tag = "kind", rename_all = "snake_case")]
pub enum TokenGrant {
    Reauth { device_id: Uuid },
    Recover,
    Reset,
}

/// A reauth or recovery token, kept as its hash.
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct TokenRow {
    pub token_hash: Vec<u8>,
    pub grant: TokenGrant,
    pub expires_at: u64,
}

/// A fixed-window rate bucket.
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct Bucket {
    pub key: String,
    pub window_start: u64,
    pub count: u32,
}

/// One registration slot (ADR 0031): an invite, kept as the hash of its code, or the single
/// first-account slot. A redeemed row names the account that took it.
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct InviteRow {
    pub key: Vec<u8>,
    pub created_at: u64,
    /// The row is deleted at this time, redeemed or not (`u64::MAX` for the first-account slot).
    pub expires_at: u64,
    pub redeemed_by: Option<Uuid>,
    pub redeemed_at: Option<u64>,
}

/// An account name's claim.
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct NameClaim {
    pub account_name: String,
    pub account_id: Uuid,
    pub claimed_at: u64,
}
