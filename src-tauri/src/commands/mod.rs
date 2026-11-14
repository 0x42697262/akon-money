//! Command side of the Tauri IPC surface: everything that mutates the
//! database, the log, or the filesystem.

pub mod app_state;
pub mod backup;
pub mod expenses;
pub mod log;
pub mod tags;
