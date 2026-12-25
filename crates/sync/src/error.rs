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
}

impl std::fmt::Display for SyncError {
    fn fmt(&self, formatter: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
        let text = match self {
            Self::ClockPoisoned => "an entity's clock is too far in the future; rotate keys",
            Self::DeviceClockWrong => "this device's clock is too far in the future",
            Self::ValueTooLarge { .. } => "a value is too large to sync",
            Self::AppTooOld => "this app is too old for the account's data",
        };
        formatter.write_str(text)
    }
}

impl std::error::Error for SyncError {}
