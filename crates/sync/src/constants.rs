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

/// Op payload format version of this draft (§5, §12).
pub const FORMAT_VERSION: u16 = 1;
/// Raised whenever a value rule is loosened (§7.3).
pub const VALIDATION_VERSION: i64 = 1;
/// Snapshot document format (§11).
pub const SNAPSHOT_FORMAT: u32 = 1;
/// Plaintext bytes per encrypted snapshot chunk (§11, §17; open O-17).
pub const SNAPSHOT_CHUNK_BYTES: usize = 1 << 20;
/// The envelope bytes a pulled page stops at (phase 4: 1,000 ops of 64 KiB would not fit a
/// Worker's memory; the page ends early with `more: true`).
pub const PULL_PAGE_MAX_BYTES: usize = 4 << 20;
/// The largest snapshot, counted in sealed chunk bytes (§17); the app refuses a larger one.
pub const MAX_SNAPSHOT_BYTES: u64 = 64 << 20;
/// How often a snapshot download starts over because a newer snapshot replaced the one it was
/// reading (its chunks answer `404`, §11 Loading) before it reports `NotFound`.
pub const SNAPSHOT_DOWNLOAD_RESTARTS_MAX: u32 = 5;
/// Smallest padding bucket; every bucket doubles it up to [`MAX_OP_PLAINTEXT_BYTES`] (§4).
pub const PAD_BUCKET_MIN: usize = 1_024;
/// Largest padded op body (§17).
pub const MAX_OP_PLAINTEXT_BYTES: usize = 65_536;
/// Bytes of the big-endian length prefix of a padded body (§4).
pub const PAD_LENGTH_PREFIX_BYTES: usize = 4;
/// Invalid-value entries a snapshot's `held` list keeps at most (§11).
pub const MAX_HELD_INVALID: usize = 1_000;
/// Days after which any device rebases a mismatched expense (§7.5).
pub const REBASE_FALLBACK_DAYS: u64 = 7;
/// Milliseconds per day, for [`REBASE_FALLBACK_DAYS`].
pub const MS_PER_DAY: u64 = 86_400_000;
/// Settings that never sync (§7.6, `docs/sync-app-state.md`).
pub const DEVICE_ONLY_KEYS: [&str; 8] = [
    "akon-money:home-last-page:v1",
    "akon-money:history-last-page:v1",
    "akon-money:dynamic-color:v1",
    "akon-money:sync-schedule:v1",
    "akon-money:scan-reader:v1",
    "akon-money:add-button-style:v1",
    "akon-money:scan-progress-detail:v1",
    "akon-money:scan-review-layout:v1",
];
/// Settings the old Tauri app wrote that no screen reads any more (`docs/sync-app-state.md`): the only
/// ones a sign-up may remove when they are too large to sync (§21 L13); every other setting is
/// trimmed through its screen.
pub const RETIRED_SETTING_KEYS: [&str; 2] =
    ["akon-money:metrics:impulse-threshold:v1", "akon-money:metrics:impulse-cats:v1"];
/// Bytes of the recovery key and of its checksum (§14.1, §17).
pub const RECOVERY_KEY_BYTES: usize = 32;
pub const RECOVERY_CHECKSUM_BYTES: usize = 2;
/// Passphrase length in code points after NFC (§13): the minimum the owner decided (NIST rev 4
/// says 15) and the maximum, well above NIST's "at least 64".
pub const PASSPHRASE_MIN_CODE_POINTS: usize = 12;
pub const PASSPHRASE_MAX_CODE_POINTS: usize = 256;
/// The meter (§13): below the first is "Weak" and refused; from the second on is "Strong".
pub const PASSPHRASE_MIN_GUESSES_LOG10: f64 = 10.0;
pub const PASSPHRASE_STRONG_GUESSES_LOG10: f64 = 14.0;
/// The offline guessing rate the meter's time estimate assumes (display only).
pub const ASSUMED_OFFLINE_GUESSES_PER_SECOND: f64 = 1e6;
/// Account name length in code points after normalization (§2).
pub const ACCOUNT_NAME_MIN_CODE_POINTS: usize = 3;
pub const ACCOUNT_NAME_MAX_CODE_POINTS: usize = 64;
/// Argon2id cost inside OPAQUE (§6, §17): RFC 9106's second recommended setting.
pub const ARGON2_M_KIB: u32 = 65_536;
pub const ARGON2_T: u32 = 3;
pub const ARGON2_P: u32 = 4;
/// The key-stretching version these parameters are; a server answering another one means the
/// app must update (`SyncAppTooOld`).
pub const KSF_VERSION: u32 = 1;
/// The production server's static OPAQUE public key (§6). None until phase 4 deploys the server
/// and pins it with a known-answer test; until then every OPAQUE flow fails closed.
pub const PINNED_OPAQUE_SERVER_KEY: Option<[u8; 32]> = None;
/// The client side of a push and a pull (§9, §17): at most this many ops and bytes per batch, the
/// page size asked for, the retries of an append the head moved under, and the backoff cap.
pub const MAX_BATCH_OPS: usize = 500;
pub const MAX_BATCH_BYTES: usize = 1 << 20;
pub const PULL_PAGE_MAX: u32 = 1_000;
pub const APPEND_RETRY_MAX: u32 = 5;
pub const SYNC_BACKOFF_MAX_MS: u64 = 60_000;
/// A device writes a snapshot once this many ops or bytes follow the current one (§11, §17).
pub const SNAPSHOT_EVERY_OPS: u64 = 1_000;
pub const SNAPSHOT_EVERY_BYTES: u64 = 1 << 20;
/// Re-join backups kept, newest first, and the age past which one is deleted (§14.3, §17); join
/// backups are never deleted automatically.
pub const REJOIN_BACKUPS_KEPT: usize = 3;
pub const REJOIN_BACKUP_MAX_AGE_DAYS: u64 = 90;
