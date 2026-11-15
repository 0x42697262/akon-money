//! Local persistence + domain logic for the akon-money MVP, organized
//! CQRS-style:
//!
//! - [`write`] — commands. Every mutation takes `&mut Connection` and runs in
//!   a transaction (expense/tag CRUD, CSV import).
//! - [`read`]  — queries. Read-only views over `&Connection` (get/list, CSV
//!   export, db stats, import validation).
//! - [`models`] — the serde shapes crossing the Tauri boundary, split into
//!   `models::write` inputs and `models::read` outputs.
//! - [`db`] — schema, repeatable migrations, seed data.
//!
//! Naming: store functions drop the noun (the module carries it —
//! `read::tags::most_used`), Tauri command names spell it out
//! (`most_used_tags`).
//!
//! Kept separate from the Tauri shell (`src-tauri`) so all of it is
//! unit-testable with plain `cargo test` — no GUI/webkit stack required.

pub mod currency;
pub mod db;
pub mod error;
pub mod expression;
pub mod models;
pub mod money;
pub mod read;
pub mod write;
