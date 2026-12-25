//! Named protocol constants (`docs/sync-protocol.md` §17).

/// Largest HLC counter value; one more rolls into the next millisecond.
pub const HLC_COUNTER_MAX: u32 = 0xFFFF;
/// Remote clocks further ahead than this do not move the local clock.
pub const MAX_CLOCK_DRIFT_MS: u64 = 300_000;
/// An op whose HLC millisecond is at or above this (2^47) is malformed.
pub const HLC_MS_REJECT_AT: u64 = 1 << 47;
/// A local stamp whose millisecond would reach this (2^46) is refused.
pub const HLC_MS_LOCAL_LIMIT: u64 = 1 << 46;
/// One past the largest millisecond the 48-bit HLC field holds.
pub const HLC_MS_FIELD_END: u64 = 1 << 48;
/// Hex digits of the HLC millisecond, counter and device parts in the text form.
pub const HLC_MS_HEX_DIGITS: usize = 12;
pub const HLC_COUNTER_HEX_DIGITS: usize = 4;
pub const HLC_DEVICE_HEX_DIGITS: usize = 32;
/// Length of the HLC text form.
pub const HLC_TEXT_LENGTH: usize = 50;
/// Separator between the HLC text parts.
pub const HLC_SEPARATOR: char = '-';
/// Radix of the HLC text parts.
pub const HEX_RADIX: u32 = 16;

/// The frozen namespace of name-based entity ids (O-1).
pub const SYNC_UUID_NAMESPACE: &str = "4da72970-a35f-402b-8771-1c4b919596e5";
/// Name prefixes of the name-based entity ids (§1).
pub const SETTING_ID_PREFIX: &str = "setting:";
pub const RATE_ID_PREFIX: &str = "rate:";
pub const RATE_ID_SEPARATOR: &str = "/";
