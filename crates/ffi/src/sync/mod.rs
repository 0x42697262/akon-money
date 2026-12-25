//! The sync facade for the app (ADR 0029, phase 5): account flows, sync runs, the passphrase
//! policy and the recovery key check over the sans-IO transport, with Kotlin sending the requests
//! and sealing the identity files.

pub mod client;
pub(crate) mod fail;
pub mod http;
pub mod keystore;
pub mod policy;
pub mod records;
