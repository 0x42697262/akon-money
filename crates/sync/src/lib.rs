//! Host-neutral sync protocol rules (`docs/sync-protocol.md`): the hybrid logical clock, entity
//! ids, op payloads and their padding, validation outcomes, last-writer-wins, the tag merge rules,
//! tag-number setting rewrites, snapshots and the phase-2 plaintext envelope seam; the wire format of the endpoints and the app's
//! sans-IO transport seam (phase 4). No I/O; the
//! clock and every stored value are passed in.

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

pub mod constants;
pub mod crypto;
pub mod envelope;
pub mod error;
pub mod flows;
pub mod hlc;
pub mod identity;
pub mod invite;
pub mod ids;
pub mod keys;
pub mod kind;
pub mod marks;
pub mod merge;
pub mod opaque;
pub mod padding;
pub mod passphrase;
pub mod payload;
pub mod recovery;
pub mod rejoin;
pub mod snapshot;
pub mod snapshot_crypto;
pub mod tag_settings;
pub mod tags;
pub mod transport;
pub mod validate;
pub mod wire;

pub use uuid::Uuid;
