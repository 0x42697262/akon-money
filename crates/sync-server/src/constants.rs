//! The server's named constants (`docs/sync-protocol.md` §17) and the limits a deployment may
//! tune ([`Limits`]); tests use the constants, never the literals.

use sync::constants::{MAX_OP_PLAINTEXT_BYTES, SNAPSHOT_CHUNK_BYTES};
use sync::envelope::{HEADER_BYTES, NONCE_BYTES, TAG_BYTES};

pub const MS_PER_SECOND: u64 = 1_000;
pub const MS_PER_MINUTE: u64 = 60_000;
pub const MS_PER_HOUR: u64 = 3_600_000;
pub const MS_PER_DAY: u64 = 86_400_000;

/// Ops and bytes per `POST /ops` (§17).
pub const MAX_BATCH_OPS: usize = 500;
pub const MAX_BATCH_BYTES: usize = 1 << 20;
/// Ops per pulled page (§17), and the bytes a page stops at (shared with the app's transport).
pub const PULL_PAGE_MAX: usize = 1_000;
pub use sync::constants::PULL_PAGE_MAX_BYTES;
/// The largest envelope: a header plus the largest padded body and its tag.
pub const MAX_ENVELOPE_BYTES: usize = HEADER_BYTES + MAX_OP_PLAINTEXT_BYTES + TAG_BYTES;
/// The largest snapshot chunk on the wire: a nonce, a full chunk and its tag (§11).
pub const MAX_CHUNK_BYTES: usize = NONCE_BYTES + SNAPSHOT_CHUNK_BYTES + TAG_BYTES;
/// Staged snapshot bytes (§17).
pub use sync::constants::MAX_SNAPSHOT_BYTES;
pub const SNAPSHOT_STAGING_TTL_MS: u64 = MS_PER_HOUR;
/// How often the daily copy runs (§11).
pub const SERVER_BACKUP_INTERVAL_MS: u64 = 24 * MS_PER_HOUR;
pub const MAX_DEVICES: u32 = 6;
pub const DEVICE_ACTIVATION_TTL_MS: u64 = MS_PER_HOUR;
pub const ACCOUNT_QUOTA_BYTES: u64 = 256 << 20;
pub const DELETED_ACCOUNT_NOTICE_DAYS: u64 = 90;
pub const MAX_OPS_PER_DAY: u64 = 100_000;
/// `LOGIN_RATE`: per minute, per account, per IP and per prior device token (§17).
pub const LOGIN_RATE: u32 = 10;
pub const LOGIN_RATE_WINDOW_MS: u64 = MS_PER_MINUTE;
/// `REAUTH_RATE`: per minute per device token (§17).
pub const REAUTH_RATE: u32 = 10;
pub const REAUTH_RATE_WINDOW_MS: u64 = MS_PER_MINUTE;
/// Failed re-auths (and failed prior-token logins) per account per hour before each further
/// failure waits twice as long as the last, up to `REAUTH_DELAY_MAX_S` (§17).
pub const REAUTH_FAILS_BEFORE_DELAY: u32 = 5;
pub const REAUTH_FAILS_WINDOW_MS: u64 = MS_PER_HOUR;
pub const REAUTH_DELAY_MAX_S: u64 = 60;
/// `REGISTER_RATE` per IP and `RECOVERY_RATE` per account and per IP, per hour (§17).
pub const REGISTER_RATE: u32 = 5;
pub const RECOVERY_RATE: u32 = 5;
pub const HOURLY_WINDOW_MS: u64 = MS_PER_HOUR;
/// Reauth and recovery tokens, reset device rows and OPAQUE login states live this long (§17).
pub const REAUTH_TTL_MS: u64 = 5 * MS_PER_MINUTE;
pub const MAX_RESET_EPOCH_JUMP: u32 = 16;
/// The op formats the server accepts (§12).
pub const SERVER_MIN_FORMAT: u16 = 1;
pub const SERVER_MAX_FORMAT: u16 = 1;

/// Shape limits of fields the spec leaves open (phase 4): the sealed device name, a wrap blob,
/// an account name in bytes, and the whole request body.
pub const MAX_DEVICE_NAME_BYTES: usize = 512;
pub const MAX_WRAP_BYTES: usize = 256;
pub const MAX_ACCOUNT_NAME_BYTES: usize = 256;
pub const MAX_REQUEST_BODY_BYTES: usize = 2 << 20;
/// A device, reauth or recovery token: 16 random bytes, then a 16-byte tag that binds them to the
/// token's account under the server secret, so the gateway refuses a made-up token before it calls
/// any account (gate A M1). Only the token's hash is stored.
pub const BOUND_NONCE_BYTES: usize = 16;
pub const BOUND_TAG_BYTES: usize = 16;
pub const TOKEN_BYTES: usize = BOUND_NONCE_BYTES + BOUND_TAG_BYTES;
pub const RECOVERY_AUTH_HASH_BYTES: usize = 32;
/// A `login_id`: the 16-byte account id it routes to, 16 random bytes, then a tag that binds them
/// and says whether the login ran against a real account or the stand-in of an unknown name.
pub const LOGIN_ID_ACCOUNT_BYTES: usize = 16;
pub const LOGIN_ID_NONCE_BYTES: usize = BOUND_NONCE_BYTES;
pub const LOGIN_ID_BYTES: usize = LOGIN_ID_ACCOUNT_BYTES + LOGIN_ID_NONCE_BYTES + BOUND_TAG_BYTES;
/// The labels of the tags above.
pub const TOKEN_TAG_LABEL: &str = "akon-money/v1/server/token";
pub const LOGIN_ID_TAG_LABEL: &str = "akon-money/v1/server/login-id";
pub const STAND_IN_LOGIN_ID_TAG_LABEL: &str = "akon-money/v1/server/stand-in-login-id";
/// The label of the HKDF that derives the stable stand-in account id of an unknown name, so a
/// login for it routes like a real one and its `login_id` does not change between attempts.
pub const DUMMY_ACCOUNT_LABEL: &str = "akon-money/v1/server/dummy-account";
/// The label of the dummy `recovery_auth_hash` an unknown account is compared against.
pub const DUMMY_RECOVERY_LABEL: &str = "akon-money/v1/server/dummy-recovery";
/// How many objects the name role and the address role are spread over: a request that is not yet
/// authenticated only ever touches one of this fixed set, never an object of its own.
pub const ROLE_SHARDS: usize = 16;
/// How stale a device's `last_seen_at` may get before a request writes it again, so a poll is not a
/// write (gate B L8); its first use is always written (`DEVICE_ACTIVATION_TTL`).
pub const LAST_SEEN_INTERVAL_MS: u64 = MS_PER_HOUR;
/// Seconds a 503 asks the client to wait after a storage failure.
pub const UNAVAILABLE_RETRY_S: u64 = 1;

/// How long a minted invite stays valid unless the owner picks another expiry (ADR 0031).
pub const INVITE_TTL_DAYS: u64 = 7;
/// The longest expiry an invite may get, and the shortest.
pub const INVITE_TTL_MAX_DAYS: u64 = 30;
pub const INVITE_TTL_MIN_DAYS: u64 = 1;

/// The limits a deployment may tune; the defaults are the protocol constants.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub struct Limits {
    pub account_quota_bytes: u64,
    pub max_ops_per_day: u64,
    pub max_devices: u32,
    pub max_snapshot_bytes: u64,
}

impl Default for Limits {
    fn default() -> Self {
        Self {
            account_quota_bytes: ACCOUNT_QUOTA_BYTES,
            max_ops_per_day: MAX_OPS_PER_DAY,
            max_devices: MAX_DEVICES,
            max_snapshot_bytes: MAX_SNAPSHOT_BYTES,
        }
    }
}
