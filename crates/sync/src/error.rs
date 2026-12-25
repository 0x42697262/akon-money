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
    /// The passphrase has fewer code points than `min` after NFC (§13).
    PassphraseTooShort { min: u32 },
    /// The passphrase has more code points than `max` after NFC (§13).
    PassphraseTooLong { max: u32 },
    /// The passphrase is on the blocklist or is a context word (§13).
    PassphraseBlocklisted,
    /// The meter estimates fewer than 10^10 guesses (§13).
    PassphraseWeak,
    /// The account name has fewer than `min` or more than `max` code points after
    /// normalization (§2).
    AccountNameInvalid { min: u32, max: u32 },
    /// OPAQUE login failed: a wrong passphrase or an unknown account, one code for both (§14.3).
    LoginFailed,
    /// The server's OPAQUE key is not the pinned one (§6, §14.3).
    ServerKeyMismatch,
    /// A server reset below this device's passphrase-generation mark tried to keep the login
    /// passphrase, which may be a retired one (§14.5 step 2).
    ResetPassphraseReused,
    /// A server reset keeps the login passphrase only after the user confirms the warning (§14.5).
    ResetKeepNeedsConfirmation,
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
            Self::PassphraseTooShort { .. } => "the passphrase is too short",
            Self::PassphraseTooLong { .. } => "the passphrase is too long",
            Self::PassphraseBlocklisted => "the passphrase is too common",
            Self::PassphraseWeak => "the passphrase is too easy to guess",
            Self::AccountNameInvalid { .. } => "the account name has the wrong length",
            Self::LoginFailed => "the account name or passphrase is wrong",
            Self::ServerKeyMismatch => "the server's key is not the expected one",
            Self::ResetPassphraseReused => "the reset needs a passphrase other than the one used to sign in",
            Self::ResetKeepNeedsConfirmation => "keeping the passphrase used to sign in needs a confirmation",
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
            Self::PassphraseTooShort { .. } => "SyncPassphraseTooShort",
            Self::PassphraseTooLong { .. } => "SyncPassphraseTooLong",
            Self::PassphraseBlocklisted => "SyncPassphraseBlocklisted",
            Self::PassphraseWeak => "SyncPassphraseWeak",
            Self::AccountNameInvalid { .. } => "SyncAccountNameInvalid",
            Self::LoginFailed => "SyncLoginFailed",
            Self::ServerKeyMismatch => "SyncServerKeyMismatch",
            Self::ResetPassphraseReused => "SyncResetPassphraseReused",
            Self::ResetKeepNeedsConfirmation => "SyncResetKeepNeedsConfirmation",
        }
    }
}
