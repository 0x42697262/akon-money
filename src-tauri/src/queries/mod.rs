//! Query side of the Tauri IPC surface: read-only views over the database,
//! the log, and export previews. Nothing here mutates state.

pub mod app_state;
pub mod backup;
pub mod expenses;
pub mod log;
pub mod tags;
