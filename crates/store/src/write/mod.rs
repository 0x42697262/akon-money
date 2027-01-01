//! Command side: every mutation of the database.
//!
//! Write functions take `&mut Connection` and run inside a [`rusqlite::Transaction`],
//! so a multi-statement mutation (expense row + its tag links, a whole CSV
//! import) either fully lands or fully rolls back.

pub mod app_state;
pub mod backup;
pub mod csv_import;
pub mod currency;
pub mod expenses;
pub mod saved_scenarios;
pub mod tags;
pub mod usually_next;
