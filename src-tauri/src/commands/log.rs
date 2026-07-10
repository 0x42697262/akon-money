//! Debug-log commands: toggle, clear, frontend events, and file export.

use tauri::{AppHandle, State};

use crate::commands::backup::write_export_bytes;
use crate::error::AppError;
use crate::state::AppState;

#[tauri::command]
pub fn set_debug_logging(state: State<AppState>, enabled: bool) -> Result<(), AppError> {
    state.log.set_enabled(enabled)
}

#[tauri::command]
pub fn clear_log(state: State<AppState>) -> Result<(), AppError> {
    state.log.clear()
}

/// Append a frontend-supplied event (a notification, error or UI action) as a
/// trace line. Newlines are flattened and the text capped so one event stays a
/// single bounded line. A no-op when debug logging is off (`record` gates it).
#[tauri::command]
pub fn log_event(state: State<AppState>, level: String, service: String, message: String) {
    let cleaned = message.replace(['\n', '\r'], " ");
    let cleaned = cleaned.trim();
    if cleaned.is_empty() {
        return;
    }
    let message: String = cleaned.chars().take(300).collect();
    let level = match level.to_ascii_uppercase().as_str() {
        "ERROR" => "ERROR",
        "WARN" => "WARN",
        _ => "INFO",
    };
    let service = if service.trim().is_empty() {
        "ui"
    } else {
        service.trim()
    };
    state.log.record(level, service, &message);
}

#[tauri::command]
pub fn export_log(app: AppHandle, state: State<AppState>, dest: String) -> Result<(), AppError> {
    // Not traced: exporting the log shouldn't append a line to the very file
    // being exported.
    let bytes = std::fs::read(state.log.path()).unwrap_or_default();
    write_export_bytes(Some(&app), &dest, &bytes)
}
