//! Local persistence + domain logic for the akon-money MVP: SQLite schema,
//! migrations, seed data, money rendering, the expense/tag repositories,
//! dashboard aggregation, CSV export, and backup/import validation.
//!
//! Kept separate from the Tauri shell (`src-tauri`) so all of it is
//! unit-testable with plain `cargo test` — no GUI/webkit stack required.

pub mod backup;
pub mod csv;
pub mod dashboard;
pub mod db;
pub mod error;
pub mod expenses;
pub mod models;
pub mod money;
pub mod tags;
