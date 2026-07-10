//! Debug-log queries: size/entry stats and the full text.

use serde::Serialize;
use tauri::State;

use crate::state::AppState;

#[derive(Serialize)]
pub struct LogInfo {
    size_bytes: u64,
    entries: u64,
    enabled: bool,
}

/// Size + entry count of the debug log, and whether logging is currently on.
/// Drives the storage-usage readout in Settings.
#[tauri::command]
pub fn log_info(state: State<AppState>) -> LogInfo {
    let size_bytes = std::fs::metadata(state.log.path())
        .map(|m| m.len())
        .unwrap_or(0);
    let entries = std::fs::read_to_string(state.log.path())
        .map(|s| s.lines().count() as u64)
        .unwrap_or(0);
    LogInfo {
        size_bytes,
        entries,
        enabled: state.log.enabled(),
    }
}

/// The full debug-log text, for viewing inside the app.
#[tauri::command]
pub fn log_content(state: State<AppState>) -> String {
    std::fs::read_to_string(state.log.path()).unwrap_or_default()
}
