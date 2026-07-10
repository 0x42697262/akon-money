//! Backup queries: db stats, export preview (columns/size), and import
//! validation — nothing here changes the live database.

use std::path::Path;

use store::models::{CsvColumnConfig, DbStats};
use tauri::State;

use crate::error::AppError;
use crate::state::AppState;

#[tauri::command]
pub fn db_stats(state: State<AppState>) -> Result<DbStats, AppError> {
    state.log.traced("db", "db_stats", String::new, || {
        let conn = state.conn()?;
        Ok(store::read::backup::stats(&conn, &state.db_path)?)
    })
}

#[tauri::command]
pub fn csv_export_columns() -> Vec<CsvColumnConfig> {
    store::read::csv_export::default_columns()
}

#[tauri::command]
pub fn export_csv_size(
    state: State<AppState>,
    columns: Vec<CsvColumnConfig>,
) -> Result<usize, AppError> {
    let column_count = columns.len();
    state.log.traced_detail(
        "backup",
        "export_csv_size",
        || format!("columns={column_count}"),
        || {
            let conn = state.conn()?;
            Ok(store::read::csv_export::csv_bytes(&conn, &columns)?.len())
        },
        |n| format!("{n} bytes"),
    )
}

/// Validate a candidate backup without touching the live DB: the bytes are
/// written to a scratch file, checked, and deleted.
#[tauri::command]
pub fn validate_import_bytes(state: State<AppState>, bytes: Vec<u8>) -> Result<(), AppError> {
    let byte_len = bytes.len();
    state.log.traced(
        "backup",
        "validate_import_bytes",
        || format!("bytes={byte_len}"),
        || {
            if bytes.is_empty() {
                return Err(AppError::Validation("backup file is empty".into()));
            }

            let scratch = Path::new(&state.db_path).with_extension("validate.db");
            std::fs::write(&scratch, &bytes)?;

            let scratch = scratch.to_string_lossy().into_owned();
            let result = store::read::backup::validate_db_file(&scratch);
            let _ = std::fs::remove_file(&scratch);
            Ok(result?)
        },
    )
}
