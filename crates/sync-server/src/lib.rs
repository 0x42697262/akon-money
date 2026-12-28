//! The host-neutral sync server (`docs/sync-protocol.md` §9–§17, ADR 0029 §4–§5).
//!
//! The server is authoritative for order, identity, the device list, the key epoch, quotas and
//! limits; it checks shape (auth, seq, size, epoch, format version), never meaning, and never reads
//! a body. Every rule lives here, as pure Rust over storage traits, with no I/O and no clock:
//!
//! - [`account`]: one account's single writer (OPAQUE, devices and tokens, re-auth, the log,
//!   snapshots, epochs, recovery, quotas, deletion, the daily copy);
//! - [`directory`]: one account name (the name claim and the per-account login buckets);
//! - [`limiter`]: one client address (the per-IP buckets);
//! - [`gateway`]: the stateless router that parses requests and calls the three roles through a
//!   [`gateway::Host`], which a host implements (in process for the tests, Durable Objects on
//!   Cloudflare).
//!
//! Each role runs one call atomically against its own storage: [`memory`] in memory, [`sql`] over
//! any SQLite with the Durable Object SQL API's semantics (`rusqlite` natively, the Durable
//! Object's storage in the Worker).

#![cfg_attr(
    not(test),
    warn(
        clippy::indexing_slicing,
        clippy::string_slice,
        clippy::panic,
        clippy::unreachable,
        clippy::todo,
        clippy::unimplemented,
        clippy::arithmetic_side_effects,
    )
)]

pub mod account;
pub mod backup;
pub mod constants;
pub mod directory;
pub mod gateway;
pub mod invite;
pub mod limiter;
pub mod local;
pub mod memory;
pub mod model;
pub mod opaque;
pub mod rate;
pub mod sql;
pub mod storage;

#[cfg(feature = "rusqlite")]
pub mod sqlite;

#[cfg(test)]
mod watched;

pub use uuid::Uuid;
