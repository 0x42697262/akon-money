//! Debug-log commands: toggle, clear, frontend events, and file export.

use tauri::{AppHandle, State};

use crate::commands::backup::{destination_kind, write_export_bytes};
use crate::error::AppError;
use crate::state::AppState;

#[tauri::command]
pub fn set_debug_logging(state: State<AppState>, enabled: bool) -> Result<(), AppError> {
    state.log.set_enabled(enabled)
}

#[tauri::command]
pub fn clear_log(state: State<AppState>) -> Result<(), AppError> {
    // A successful clear must leave the file empty. Only a failure gets a
    // best-effort event, which will usually fail for the same I/O reason.
    match state.log.clear() {
        Ok(()) => Ok(()),
        Err(error) => {
            state.log.record(
                error.log_level(),
                "log",
                &format!("clear_log outcome=err kind={}", error.kind()),
            );
            Err(error)
        }
    }
}

/// Append a structured frontend event. `record` centrally normalizes level,
/// service and line bounds, and gates the write when logging is disabled.
#[tauri::command]
pub fn log_event(
    state: State<AppState>,
    level: String,
    service: String,
    message: String,
) -> Result<(), AppError> {
    state.log.record(&level, &service, &message);
    Ok(())
}

#[tauri::command]
pub fn export_log(app: AppHandle, state: State<AppState>, dest: String) -> Result<(), AppError> {
    // The file is read inside the closure before the trace is appended, so the
    // exported snapshot never contains its own export event.
    state
        .log
        .traced_detail(
            "INFO",
            "log",
            "export_log",
            || format!("dest_kind={}", destination_kind(&dest)),
            || {
                let bytes = state.log.read_bytes()?;
                let byte_len = bytes.len();
                write_export_bytes(Some(&app), &dest, &bytes)?;
                Ok(byte_len)
            },
            |bytes| format!("{bytes} bytes"),
        )
        .map(|_| ())
}
