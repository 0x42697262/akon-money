//! Query side: read-only views over the database. Every function takes
//! `&Connection` and never mutates state.

pub mod app_state;
pub mod backup;
pub(crate) mod backup_values;
pub mod csv_export;
pub mod currency;
pub mod expenses;
pub mod receipt_matches;
pub mod recurring;
pub mod saved_scenarios;
pub mod tag_suggestions;
pub mod tags;
pub mod usually_next;
