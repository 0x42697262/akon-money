//! The self-hosted sync server (ADR 0031): `akon-sync serve` answers the sync protocol
//! (`docs/sync-protocol.md` §15) through `sync_server::gateway`, the rules the Cloudflare Worker
//! runs too, with every role in one SQLite file under one lock; the other subcommands are the
//! owner's admin tools. No rule lives here: this crate parses configuration, moves bytes between
//! HTTP and the gateway, keeps the database, and never logs a body, a token or an invite.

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

pub mod admin;
pub mod clock;
pub mod config;
pub mod constants;
pub mod database;
pub mod host;
pub mod http;
pub mod listen;
