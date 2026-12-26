//! What the sync facade returns to Kotlin. Secrets (the recovery key) cross as bytes, which the
//! data layer wipes after use; nothing here is ever logged.

use store::error::ErrorCode;

/// Where this device stands (§8 identity check on open).
#[derive(Debug, Clone, PartialEq, Eq, uniffi::Enum)]
pub enum SyncStateOut {
    /// Never signed in, or signed out.
    SignedOut,
    /// Signed in; sync runs.
    SignedIn,
    /// A sign-in was interrupted after its identity file was written; the next sync finishes it.
    Resuming,
    /// The sync identity cannot be read (a keystore key the OS invalidated, an unseal error) while
    /// the sync data stays: nothing syncs until the user signs in again; edits keep being captured.
    IdentityUnknown,
    /// A sign-out stopped after its database step: offer to finish it.
    SignOutUnfinished,
}

/// What a device must do about the account's recovery key (§14.1).
#[derive(Debug, Clone, Copy, PartialEq, Eq, uniffi::Enum)]
pub enum RecoveryKeyNoticeOut {
    /// Confirmed, or not known yet.
    None,
    /// This device made the key and it was never confirmed: create a new one.
    ReplaceUnconfirmed,
    /// Another device made the key and it was never confirmed: show the notice only.
    NeverConfirmed,
}

#[derive(Debug, Clone, PartialEq, Eq, uniffi::Record)]
pub struct SyncStatusOut {
    pub state: SyncStateOut,
    /// Edits waiting to be pushed.
    pub unpushed: u64,
    pub key_epoch: u32,
    pub pulled_seq: u64,
    pub recovery_key: RecoveryKeyNoticeOut,
    /// The account name this device last signed in with (not secret), for the sign-in screen.
    pub account_name: Option<String>,
    /// Why background sync stopped until the user signs in again (a revoked device, a deleted
    /// account, a key epoch this device has no key for, a lost first-snapshot race); `None` when
    /// it runs.
    #[uniffi(default = None)]
    pub stopped: Option<ErrorCode>,
}

/// The meter's label (§13).
#[derive(Debug, Clone, Copy, PartialEq, Eq, uniffi::Enum)]
pub enum PassphraseStrengthOut {
    Weak,
    Fair,
    Strong,
}

/// The passphrase policy and meter for what the user typed so far: the refusal (too short, too
/// long, blocklisted, weak) as a code, and the meter whenever the length allows one.
#[derive(Debug, Clone, PartialEq, uniffi::Record)]
pub struct PassphraseAssessmentOut {
    pub refusal: Option<ErrorCode>,
    pub strength: PassphraseStrengthOut,
    pub guesses_log10: f64,
    pub offline_seconds: f64,
}

/// A sign-up's result: the recovery key to show once (UTF-8, groups joined by `-`).
#[derive(uniffi::Record)]
pub struct SignedUpOut {
    pub recovery_key: Vec<u8>,
    pub strength: PassphraseStrengthOut,
}

/// The user's answers to the warnings a sign-in may need (§14.2, §14.3).
#[derive(Debug, Clone, Copy, Default, PartialEq, Eq, uniffi::Record)]
pub struct SignInConfirmations {
    /// "This phone's data will be replaced by the account's data. A backup is saved first."
    pub replace_local_data: bool,
    /// "This account has no data yet; this device's data becomes the account's."
    pub become_account_data: bool,
}

/// What a sign-in or a recovery did.
#[derive(uniffi::Enum)]
pub enum SignInOut {
    /// The account's data replaced this device's (a backup was written first when it held data).
    Joined { backup_path: Option<String> },
    /// This device signed in again to its account and kept its offline edits (§14.3 step 4).
    Rejoined { kept: u64, replaced: u64, clamped: u64 },
    /// The account was empty: this device's data became the account's, with a new recovery key to
    /// show and confirm.
    CompletedEmptyAccount { recovery_key: Vec<u8> },
}

/// What one sync run did.
#[derive(Debug, Clone, Default, PartialEq, Eq, uniffi::Record)]
pub struct SyncRunOut {
    pub pulled: u64,
    pub pushed: u64,
    pub snapshot_written: bool,
    /// Automatic writes a limit refused (their codes; the debug log records only the names).
    pub skipped: Vec<ErrorCode>,
}

#[derive(Debug, Clone, PartialEq, Eq, uniffi::Record)]
pub struct DeviceOut {
    pub device_id: String,
    pub created_at_ms: u64,
    pub last_seen_at_ms: Option<u64>,
    pub current: bool,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, uniffi::Enum)]
pub enum AutomaticBackupKind {
    /// Before a join replaced the data; never deleted automatically.
    BeforeSignIn,
    /// Before a re-join; the newest three under 90 days are kept.
    BeforeRejoin,
    /// Before a setting was removed for a sign-up (§8); never deleted automatically.
    BeforeSignUp,
}

/// A value too large to sync, which blocks a sign-up until it is trimmed or removed (§21 L13).
#[derive(Debug, Clone, PartialEq, Eq, uniffi::Record)]
pub struct OversizedValueOut {
    pub kind: sync::kind::EntityKind,
    /// The `app_state` key when the value is a setting.
    pub setting_key: Option<String>,
    /// Whether the setting is one no screen reads any more, so it may be removed after a backup.
    #[uniffi(default = false)]
    pub removable: bool,
}

#[derive(Debug, Clone, PartialEq, Eq, uniffi::Record)]
pub struct AutomaticBackupOut {
    pub path: String,
    pub file_name: String,
    pub kind: AutomaticBackupKind,
    pub bytes: u64,
}

/// The configuration a build carries: the pinned OPAQUE server key (32 bytes) and the
/// directories (the no-backup directory for the sealed files, app-private storage for the
/// automatic backups), plus the device's time zone for rebases.
#[derive(Debug, Clone, uniffi::Record)]
pub struct SyncConfig {
    pub server_key: Vec<u8>,
    pub identity_dir: String,
    pub backup_dir: String,
    pub zone_id: String,
}
