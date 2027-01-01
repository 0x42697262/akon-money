//! Local persistence and domain rules for Akon Money, organized CQRS-style:
//!
//! - [`write`]: commands. Every mutation runs in a transaction and takes the
//!   current time as `now`.
//! - [`read`]: queries. Read-only views over `&Connection`.
//! - [`models`]: the shapes the `ffi` crate maps to UniFFI records, split into
//!   `models::write` inputs and `models::read` outputs.
//! - [`db`]: schema, migrations, seed data.
//! - [`starter`]: the default tags and category order of a new database.
//!
//! Store functions drop the noun (the module carries it: `read::tags::most_used`);
//! the exported FFI methods spell it out (`most_used_tags`).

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
pub mod currency;
pub mod db;
pub mod error;
pub mod expression;
mod files;
pub mod models;
pub mod money;
pub mod read;
pub mod scenario_json;
pub mod spent_at;
pub mod starter;
pub mod sync;
pub mod usually_next_json;
pub mod write;

#[cfg(test)]
pub(crate) mod test_clock {
    use chrono::{DateTime, Utc};

    pub const FIXED_NOW: &str = "2026-11-14T03:04:05+00:00";

    pub fn fixed_now() -> DateTime<Utc> {
        FIXED_NOW.parse().unwrap()
    }
}

#[cfg(test)]
pub(crate) mod test_files {
    use std::io::ErrorKind;
    use std::path::{Path, PathBuf};
    use std::sync::atomic::{AtomicUsize, Ordering};

    static NEXT: AtomicUsize = AtomicUsize::new(0);

    pub fn scratch_path(name: &str) -> PathBuf {
        let unique = NEXT.fetch_add(1, Ordering::Relaxed);
        std::env::temp_dir().join(format!("akon_store_{}_{unique}_{name}", std::process::id()))
    }

    pub fn remove_if_present(path: impl AsRef<Path>) {
        match std::fs::remove_file(path) {
            Err(error) if error.kind() == ErrorKind::NotFound => {}
            other => other.unwrap(),
        }
    }

    pub fn remove_dir_if_present(path: impl AsRef<Path>) {
        match std::fs::remove_dir_all(path) {
            Err(error) if error.kind() == ErrorKind::NotFound => {}
            other => other.unwrap(),
        }
    }
}
