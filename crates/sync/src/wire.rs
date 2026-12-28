//! The wire format of the sync endpoints (`docs/sync-protocol.md` §15, §16): the paths, the
//! headers, every JSON request and response body and the error codes. One definition, used by the
//! app's transport seam (`transport`) and by the server (`crates/sync-server`), so the two never
//! drift. Binary fields are base64url without padding; their `Debug` shows only the length.

use base64ct::{Base64UrlUnpadded, Encoding};
use serde::{Deserialize, Deserializer, Serialize, Serializer};
use uuid::Uuid;

/// Every path starts with this.
pub const API_PREFIX: &str = "/v1";

/// The request paths of §15, without [`API_PREFIX`]'s parameters.
pub mod path {
    pub const REGISTER_START: &str = "/v1/register/start";
    pub const REGISTER_FINISH: &str = "/v1/register/finish";
    pub const LOGIN_START: &str = "/v1/login/start";
    pub const LOGIN_FINISH: &str = "/v1/login/finish";
    pub const RECOVERY_START: &str = "/v1/recovery/start";
    pub const RECOVERY_FINISH: &str = "/v1/recovery/finish";
    pub const REAUTH_START: &str = "/v1/reauth/start";
    pub const REAUTH_FINISH: &str = "/v1/reauth/finish";
    pub const HEAD: &str = "/v1/head";
    pub const OPS: &str = "/v1/ops";
    pub const SNAPSHOTS: &str = "/v1/snapshots";
    pub const SNAPSHOT_CURRENT: &str = "/v1/snapshots/current";
    pub const DEVICES: &str = "/v1/devices";
    pub const PASSPHRASE_START: &str = "/v1/passphrase/start";
    pub const PASSPHRASE: &str = "/v1/passphrase";
    pub const RECOVERY_KEY: &str = "/v1/recovery-key";
    pub const RECOVERY_KEY_CONFIRM: &str = "/v1/recovery-key/confirm";
    pub const KEYS_ROTATE: &str = "/v1/keys/rotate";
    pub const ACCOUNT: &str = "/v1/account";
    /// The segments of `/v1/snapshots/{id}/chunks/{index}` and `/v1/snapshots/{id}/commit`.
    pub const CHUNKS_SEGMENT: &str = "chunks";
    pub const COMMIT_SEGMENT: &str = "commit";
    /// The query parameters of `GET /v1/ops`.
    pub const QUERY_AFTER: &str = "after";
    pub const QUERY_LIMIT: &str = "limit";
}

/// Header names (lowercase, as HTTP/2 sends them).
pub mod header {
    pub const AUTHORIZATION: &str = "authorization";
    /// The account a token belongs to, on every request that carries a device, reauth or recovery
    /// token, so the host can route it to the account's single writer (phase 4).
    pub const ACCOUNT: &str = "x-akon-account";
    /// The `reauth_token` of a privileged request (§14.6), next to the device token.
    pub const REAUTH: &str = "x-akon-reauth";
    /// The `recovery_token` of `/passphrase/start` during a recovery (phase 4).
    pub const RECOVERY: &str = "x-akon-recovery";
    /// The invite code of `/register/start` and `/register/finish` on a server whose registration
    /// is `invite` (ADR 0031).
    pub const INVITE: &str = "x-akon-invite";
    pub const REQUEST_ID: &str = "x-request-id";
    pub const CONTENT_TYPE: &str = "content-type";
    pub const RETRY_AFTER: &str = "retry-after";
    /// The client address the host saw (Cloudflare sets it).
    pub const CLIENT_IP: &str = "cf-connecting-ip";
    pub const BEARER_PREFIX: &str = "Bearer ";
    pub const JSON: &str = "application/json";
    pub const OCTET_STREAM: &str = "application/octet-stream";
}

/// Binary bytes on the wire: base64url without padding. `Debug` shows only the length, so a
/// token, a wrap or an OPAQUE message never reaches a log.
#[derive(Clone, PartialEq, Eq, Default)]
pub struct Bytes(pub Vec<u8>);

impl Bytes {
    pub fn encode(bytes: &[u8]) -> String {
        Base64UrlUnpadded::encode_string(bytes)
    }

    pub fn decode(text: &str) -> Option<Vec<u8>> {
        Base64UrlUnpadded::decode_vec(text).ok()
    }
}

impl From<Vec<u8>> for Bytes {
    fn from(bytes: Vec<u8>) -> Self {
        Self(bytes)
    }
}

impl std::fmt::Debug for Bytes {
    fn fmt(&self, formatter: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
        write!(formatter, "<{} bytes>", self.0.len())
    }
}

impl Serialize for Bytes {
    fn serialize<S: Serializer>(&self, serializer: S) -> Result<S::Ok, S::Error> {
        serializer.serialize_str(&Self::encode(&self.0))
    }
}

impl<'de> Deserialize<'de> for Bytes {
    fn deserialize<D: Deserializer<'de>>(deserializer: D) -> Result<Self, D::Error> {
        let text = String::deserialize(deserializer)?;
        Self::decode(&text).map(Self).ok_or_else(|| serde::de::Error::custom("not base64url"))
    }
}

/// Why a login runs (§14.3, §14.5).
#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "snake_case")]
pub enum LoginIntent {
    SignIn,
    Reset,
}

/// Why a recovery runs (§14.4, §14.5).
#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "snake_case")]
pub enum RecoveryIntent {
    Recover,
    Reset,
}

/// The device a sign-in creates: its id and its name sealed under `K_name`.
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct DeviceInfo {
    pub device_id: Uuid,
    pub name: Bytes,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct RegisterStartRequest {
    pub account_name: String,
    pub registration_request: Bytes,
}

/// The answer of every registration start (`/register/start`, `/passphrase/start`).
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct RegistrationStartResponse {
    pub registration_response: Bytes,
    pub ksf_version: u32,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct RegisterFinishRequest {
    pub account_id: Uuid,
    pub account_name: String,
    pub registration_upload: Bytes,
    pub wrap_p: Bytes,
    pub wrap_r: Bytes,
    pub recovery_auth_hash: Bytes,
    pub ksf_version: u32,
    pub device: DeviceInfo,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct RegisterFinishResponse {
    pub device_token: Bytes,
    pub key_epoch: u32,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct LoginStartRequest {
    pub account_name: String,
    pub credential_request: Bytes,
    pub intent: LoginIntent,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub prior_device_token: Option<Bytes>,
}

/// The answer of every login start (`/login/start`, `/reauth/start`).
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct LoginStartResponse {
    pub login_id: Bytes,
    pub credential_response: Bytes,
    pub ksf_version: u32,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct LoginFinishRequest {
    pub login_id: Bytes,
    pub credential_finalization: Bytes,
    pub device: DeviceInfo,
}

/// The recovery-key state every device sees (§14.1).
#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
pub struct RecoveryKeyState {
    pub wrap_r_version: u32,
    pub wrap_r_created_by: Uuid,
    pub recovery_key_confirmed_version: u32,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct LoginFinishResponse {
    pub account_id: Uuid,
    pub device_token: Bytes,
    pub key_epoch: u32,
    /// `W_p`; its version and generation are in the blob (§6).
    pub wrap_p: Bytes,
    #[serde(flatten)]
    pub recovery_key: RecoveryKeyState,
    /// Only for `intent: reset`.
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub reauth_token: Option<Bytes>,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct RecoveryStartRequest {
    pub account_name: String,
    pub recovery_auth: Bytes,
    pub intent: RecoveryIntent,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub prior_device_token: Option<Bytes>,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct RecoveryStartResponse {
    pub recovery_token: Bytes,
    pub account_id: Uuid,
    pub wrap_r: Bytes,
    pub wrap_p_version: u32,
    pub wrap_p_generation: u32,
    pub key_epoch: u32,
    pub ksf_version: u32,
}

/// `/recovery/finish`: the new registration and `W_p` for `intent: recover`; with
/// `intent: reset` both are left out, and the reset sends them with `/keys/rotate` (phase 4).
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct RecoveryFinishRequest {
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub registration_upload: Option<Bytes>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub wrap_p: Option<Bytes>,
    pub device: DeviceInfo,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct RecoveryFinishResponse {
    pub device_token: Bytes,
    pub key_epoch: u32,
    /// Only for `intent: reset`.
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub reauth_token: Option<Bytes>,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct ReauthStartRequest {
    pub credential_request: Bytes,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct ReauthFinishRequest {
    pub login_id: Bytes,
    pub credential_finalization: Bytes,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct ReauthFinishResponse {
    pub reauth_token: Bytes,
    pub wrap_p: Bytes,
    #[serde(flatten)]
    pub recovery_key: RecoveryKeyState,
    pub key_epoch: u32,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct HeadResponse {
    pub head_seq: u64,
    pub snapshot_id: Option<Uuid>,
    pub snapshot_base_seq: u64,
    pub key_epoch: u32,
    pub min_format: u16,
    pub max_format: u16,
    #[serde(flatten)]
    pub recovery_key: RecoveryKeyState,
    /// The server's clock, for the device-clock check before a rotation or a reset (§14.5).
    pub server_time_ms: u64,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct AppendRequest {
    pub base_seq: u64,
    pub envelopes: Vec<Bytes>,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
pub struct Accepted {
    pub op_id: Uuid,
    pub seq: Option<u64>,
    pub duplicate: bool,
    pub compacted: bool,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct AppendResponse {
    pub accepted: Vec<Accepted>,
    pub head_seq: u64,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct PulledOp {
    pub seq: u64,
    pub envelope: Bytes,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct PullResponse {
    pub ops: Vec<PulledOp>,
    pub head_seq: u64,
    pub more: bool,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
pub struct StageSnapshotRequest {
    pub key_epoch: u32,
    pub base_seq: u64,
    pub chunk_count: u32,
    pub total_bytes: u64,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
pub struct StageSnapshotResponse {
    pub snapshot_id: Uuid,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
pub struct CommitSnapshotRequest {
    /// The nil UUID when the account has no snapshot yet.
    pub prev_snapshot_id: Uuid,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
pub struct CommitSnapshotResponse {
    pub snapshot_id: Uuid,
    pub base_seq: u64,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
pub struct CurrentSnapshotResponse {
    pub snapshot_id: Uuid,
    pub key_epoch: u32,
    pub base_seq: u64,
    pub chunk_count: u32,
    pub total_bytes: u64,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct DeviceListing {
    pub device_id: Uuid,
    pub name: Bytes,
    pub created_at: u64,
    pub last_seen_at: Option<u64>,
    pub current: bool,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct DevicesResponse {
    pub devices: Vec<DeviceListing>,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct PassphraseStartRequest {
    pub registration_request: Bytes,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct PassphraseRequest {
    pub registration_upload: Bytes,
    pub wrap_p: Bytes,
    pub sign_out_others: bool,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct RecoveryKeyRequest {
    pub wrap_r: Bytes,
    pub recovery_auth_hash: Bytes,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
pub struct RecoveryKeyConfirmRequest {
    pub wrap_r_version: u32,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct RotateRequest {
    pub expected_epoch: u32,
    pub new_epoch: u32,
    pub reset: bool,
    pub epoch_mark: u32,
    pub wrap_p: Bytes,
    pub wrap_r: Bytes,
    pub recovery_auth_hash: Bytes,
    pub snapshot_id: Uuid,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub registration_upload: Option<Bytes>,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
pub struct RotateResponse {
    pub key_epoch: u32,
}

/// A wire error (§16): `{"code": "...", ...values}`. Values never include secrets.
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(tag = "code")]
pub enum WireError {
    Malformed { field: String },
    Unauthenticated,
    LoginFailed,
    RecoveryFailed,
    DeviceRevoked,
    NotFound,
    ReauthRequired,
    HeadMoved { head_seq: u64 },
    DeviceSeqConflict { device_seq: u64 },
    SnapshotConflict { snapshot_id: Option<Uuid>, base_seq: u64 },
    KeyEpochStale { key_epoch: u32 },
    WrapVersionStale { wrap_version: u32 },
    DeviceLimitReached { max: u32 },
    AccountNameTaken,
    /// A sign-up on a server whose registration is `invite` without a valid invite code: missing,
    /// unknown, expired or already used, one code for all of them (ADR 0031).
    InviteInvalid,
    /// A sign-up on a server that takes no new accounts (`closed`, or `first-account` once it has
    /// one).
    RegistrationClosed,
    CursorCompacted { snapshot_id: Option<Uuid>, base_seq: u64 },
    AccountDeleted,
    TooLarge { limit: u64 },
    DeviceSeqGap { expected: u64 },
    BadPadding,
    AppTooOld { min_format: u16 },
    RateLimited { retry_after_s: u64 },
    QuotaExceeded { limit_bytes: u64 },
    Unavailable { retry_after_s: u64 },
}

impl WireError {
    /// A `Malformed` error naming the field (a static name, never a value).
    pub fn malformed(field: &str) -> Self {
        Self::Malformed { field: field.to_string() }
    }

    /// The HTTP status of the code (§16).
    pub fn status(&self) -> u16 {
        match self {
            Self::Malformed { .. } => 400,
            Self::Unauthenticated | Self::LoginFailed | Self::RecoveryFailed => 401,
            Self::DeviceRevoked | Self::ReauthRequired | Self::InviteInvalid | Self::RegistrationClosed => 403,
            Self::NotFound => 404,
            Self::HeadMoved { .. }
            | Self::DeviceSeqConflict { .. }
            | Self::SnapshotConflict { .. }
            | Self::KeyEpochStale { .. }
            | Self::WrapVersionStale { .. }
            | Self::DeviceLimitReached { .. }
            | Self::AccountNameTaken => 409,
            Self::CursorCompacted { .. } | Self::AccountDeleted => 410,
            Self::TooLarge { .. } => 413,
            Self::DeviceSeqGap { .. } | Self::BadPadding => 422,
            Self::AppTooOld { .. } => 426,
            Self::RateLimited { .. } => 429,
            Self::QuotaExceeded { .. } => 507,
            Self::Unavailable { .. } => 503,
        }
    }

    /// The code name (the debug log and server logs record only this).
    pub fn code_name(&self) -> &'static str {
        match self {
            Self::Malformed { .. } => "Malformed",
            Self::Unauthenticated => "Unauthenticated",
            Self::LoginFailed => "LoginFailed",
            Self::RecoveryFailed => "RecoveryFailed",
            Self::DeviceRevoked => "DeviceRevoked",
            Self::NotFound => "NotFound",
            Self::ReauthRequired => "ReauthRequired",
            Self::HeadMoved { .. } => "HeadMoved",
            Self::DeviceSeqConflict { .. } => "DeviceSeqConflict",
            Self::SnapshotConflict { .. } => "SnapshotConflict",
            Self::KeyEpochStale { .. } => "KeyEpochStale",
            Self::WrapVersionStale { .. } => "WrapVersionStale",
            Self::DeviceLimitReached { .. } => "DeviceLimitReached",
            Self::AccountNameTaken => "AccountNameTaken",
            Self::InviteInvalid => "InviteInvalid",
            Self::RegistrationClosed => "RegistrationClosed",
            Self::CursorCompacted { .. } => "CursorCompacted",
            Self::AccountDeleted => "AccountDeleted",
            Self::TooLarge { .. } => "TooLarge",
            Self::DeviceSeqGap { .. } => "DeviceSeqGap",
            Self::BadPadding => "BadPadding",
            Self::AppTooOld { .. } => "AppTooOld",
            Self::RateLimited { .. } => "RateLimited",
            Self::QuotaExceeded { .. } => "QuotaExceeded",
            Self::Unavailable { .. } => "Unavailable",
        }
    }

    /// Seconds to wait, for the `retry-after` header of a 429 or a 503.
    pub fn retry_after_s(&self) -> Option<u64> {
        match self {
            Self::RateLimited { retry_after_s } | Self::Unavailable { retry_after_s } => Some(*retry_after_s),
            _ => None,
        }
    }
}
