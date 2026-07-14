//! Debug-log queries: size/entry stats and the full text.

use serde::Serialize;
use tauri::State;

use crate::error::AppError;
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
pub fn log_info(state: State<AppState>) -> Result<LogInfo, AppError> {
    // Deliberately untraced: reading log statistics must not change them.
    let text = state.log.read_string()?;
    Ok(LogInfo {
        size_bytes: text.len() as u64,
        entries: text.lines().count() as u64,
        enabled: state.log.enabled(),
    })
}

/// The full debug-log text, for viewing inside the app.
#[tauri::command]
pub fn log_content(state: State<AppState>) -> Result<String, AppError> {
    // Deliberately untraced: opening or refreshing the viewer must not append.
    state.log.read_string()
}
