//! Sync failures a caller may surface (`docs/sync-protocol.md` §16, client codes).

use crate::kind::EntityKind;

/// One sync failure, with the values its message needs. Never carries secrets or content.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum SyncError {
    /// A local stamp after the per-entity bump would reach `HLC_MS_LOCAL_LIMIT` (§3).
    ClockPoisoned,
    /// This device's own clock is at or beyond `HLC_MS_LOCAL_LIMIT` (§3).
    DeviceClockWrong,
    /// A captured op's padded body would exceed `MAX_OP_PLAINTEXT_BYTES` (§8).
    ValueTooLarge { kind: EntityKind },
    /// A snapshot format this app does not know (§11).
    AppTooOld,
    /// A server check failed (§10); the page's transaction is rolled back.
    TamperSuspected { check: TamperCheck },
    /// An op or head with a newer key epoch: re-join (§10, §14.3).
    KeyEpochChanged,
    /// A cryptographic operation could not run: the OS random generator failed, or a key, nonce or
    /// length was out of range. Never a failed authentication (that is a tamper or login code).
    CryptoFailed,
    /// A typed recovery key fails its checksum or format (§14.1); caught offline.
    RecoveryKeyTypo,
}

/// The client-side tamper checks of §10.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum TamperCheck {
    SeqGap,
    Rollback,
    DeviceSeq,
    OwnOps,
    Header,
    Aead,
}

impl std::fmt::Display for SyncError {
    fn fmt(&self, formatter: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
        let text = match self {
            Self::ClockPoisoned => "an entity's clock is too far in the future; rotate keys",
            Self::DeviceClockWrong => "this device's clock is too far in the future",
            Self::ValueTooLarge { .. } => "a value is too large to sync",
            Self::AppTooOld => "this app is too old for the account's data",
            Self::TamperSuspected { .. } => "the server returned data that fails a tamper check",
            Self::KeyEpochChanged => "the account's keys changed; sign in again",
            Self::CryptoFailed => "a cryptographic operation could not run",
            Self::RecoveryKeyTypo => "the recovery key has a typo",
        };
        formatter.write_str(text)
    }
}

impl std::error::Error for SyncError {}

impl SyncError {
    /// The code name the debug log records (never values or content).
    pub fn code_name(&self) -> &'static str {
        match self {
            Self::ClockPoisoned => "SyncClockPoisoned",
            Self::DeviceClockWrong => "SyncDeviceClockWrong",
            Self::ValueTooLarge { .. } => "SyncValueTooLarge",
            Self::AppTooOld => "SyncAppTooOld",
            Self::TamperSuspected { .. } => "SyncTamperSuspected",
            Self::KeyEpochChanged => "SyncKeyEpochChanged",
            Self::CryptoFailed => "SyncCryptoFailed",
            Self::RecoveryKeyTypo => "SyncRecoveryKeyTypo",
        }
    }
}
