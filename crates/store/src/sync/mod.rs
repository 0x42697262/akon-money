//! The store side of sync (`docs/sync-protocol.md` §7, §8, §11, §14): the register and outbox in
//! SQLite, local capture, applying ops, materialization, snapshots and restore as a row diff. The
//! protocol rules themselves live in the host-neutral `sync` crate.

use chrono::{DateTime, Utc};

pub mod account;
pub mod apply;
pub(crate) mod capture;
pub mod identity;
pub mod identity_file;
pub(crate) mod materialize;
pub mod outbox;
pub(crate) mod register;
pub mod rejoin;
pub(crate) mod restore;
pub mod rotation;
pub mod rules;
pub mod snapshot;
pub(crate) mod state;

/// Unix milliseconds of `now`, the clock every HLC rule takes; a time before 1970 counts as 0.
pub(crate) fn millis(now: DateTime<Utc>) -> u64 {
    u64::try_from(now.timestamp_millis()).unwrap_or_default()
}
