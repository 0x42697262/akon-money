//! Backup commands: CSV/DB import (mutating) and CSV/DB file export (writes
//! to a user-chosen destination), plus the file plumbing they share.

use std::io::Write;
use std::path::Path;
use std::str::FromStr;

use rusqlite::{Connection, DatabaseName};
use store::models::CsvColumnConfig;
use tauri::{AppHandle, State};
use tauri_plugin_fs::{FilePath, FsExt, OpenOptions as FsOpenOptions};

use crate::error::AppError;
use crate::logging::base_name;
use crate::state::AppState;

#[tauri::command]
pub fn import_csv_bytes(state: State<AppState>, bytes: Vec<u8>) -> Result<usize, AppError> {
    let byte_len = bytes.len();
    state.log.traced_detail(
        "backup",
        "import_csv_bytes",
        || format!("bytes={byte_len}"),
        || {
            if bytes.is_empty() {
                return Err(AppError::Validation("CSV file is empty".into()));
            }
            let text = String::from_utf8(bytes)
                .map_err(|_| AppError::Validation("CSV must be UTF-8".into()))?;
            let rows = store::write::csv_import::expenses_from_csv(&text)?;
            let mut conn = state.conn()?;
            Ok(store::write::csv_import::import_rows(&mut conn, rows)?)
        },
        |imported| format!("{imported} rows"),
    )
}

#[tauri::command]
pub fn import_db_bytes(state: State<AppState>, bytes: Vec<u8>) -> Result<(), AppError> {
    let byte_len = bytes.len();
    state.log.traced(
        "backup",
        "import_db_bytes",
        || format!("bytes={byte_len}"),
        || {
            if bytes.is_empty() {
                return Err(AppError::Validation("backup file is empty".into()));
            }

            let import_path = Path::new(&state.db_path).with_extension("import.db");
            std::fs::write(&import_path, &bytes)?;

            let import_path = import_path.to_string_lossy().into_owned();
            let result = replace_db_from_path(&state, &import_path);
            let _ = std::fs::remove_file(&import_path);
            result
        },
    )
}

#[tauri::command]
pub fn export_csv(
    app: AppHandle,
    state: State<AppState>,
    dest: String,
    columns: Option<Vec<CsvColumnConfig>>,
) -> Result<(), AppError> {
    let columns = columns.unwrap_or_else(store::read::csv_export::default_columns);
    state.log.traced(
        "backup",
        "export_csv",
        || format!("dest={:?} columns={}", base_name(&dest), columns.len()),
        || {
            let bytes = {
                let conn = state.conn()?;
                store::read::csv_export::csv_bytes(&conn, &columns)?
            };
            write_export_bytes(Some(&app), &dest, &bytes)
        },
    )
}

#[tauri::command]
pub fn export_db(app: AppHandle, state: State<AppState>, dest: String) -> Result<(), AppError> {
    state.log.traced(
        "backup",
        "export_db",
        || format!("dest={:?}", base_name(&dest)),
        || {
            let bytes = db_snapshot_bytes(&state)?;
            write_export_bytes(Some(&app), &dest, &bytes)
        },
    )
}

// ── shared file plumbing ────────────────────────────────────────────────────

/// Make sure the chosen destination's parent directory exists before we write
/// to it — a missing directory is the usual cause of "No such file or
/// directory" (os error 2) when saving to a path the file dialog handed back.
fn ensure_parent_dir(dest: &Path) -> Result<(), AppError> {
    if let Some(parent) = dest.parent() {
        if !parent.as_os_str().is_empty() {
            std::fs::create_dir_all(parent)?;
        }
    }
    Ok(())
}

fn write_export_bytes_to_path(dest: &Path, bytes: &[u8]) -> Result<(), AppError> {
    ensure_parent_dir(dest)?;
    std::fs::write(dest, bytes)?;
    let written = std::fs::metadata(dest)?.len();
    if written != bytes.len() as u64 {
        Err(AppError::Io(format!(
            "export wrote {written} bytes, expected {}",
            bytes.len()
        )))
    } else {
        Ok(())
    }
}

/// Write export bytes to a plain path or (on Android) a content URI via the
/// fs plugin.
pub(crate) fn write_export_bytes(
    app: Option<&AppHandle>,
    dest: &str,
    bytes: &[u8],
) -> Result<(), AppError> {
    let path =
        FilePath::from_str(dest).map_err(|_| AppError::Io("invalid export path".into()))?;
    match path {
        FilePath::Path(path) => write_export_bytes_to_path(&path, bytes),
        uri @ FilePath::Url(_) => {
            let app =
                app.ok_or_else(|| AppError::Io("app handle is required for URI exports".into()))?;
            let mut options = FsOpenOptions::new();
            options.write(true).create(true).truncate(true);
            let mut file = app
                .fs()
                .open(uri, options)
                .map_err(|e| AppError::Io(e.to_string()))?;
            file.write_all(bytes)?;
            file.flush()?;
            let _ = file.sync_all();
            Ok(())
        }
    }
}

/// Validate `src`, then swap the live connection to it: point the guard at an
/// in-memory DB while the file is replaced, then reopen. This is the only
/// place the connection behind the mutex is replaced.
fn replace_db_from_path(state: &AppState, src: &str) -> Result<(), AppError> {
    store::read::backup::validate_db_file(src)?;
    {
        let mut guard = state.conn()?;
        *guard = Connection::open_in_memory().map_err(store::error::StoreError::Db)?;
        for suffix in ["-wal", "-shm"] {
            let _ = std::fs::remove_file(format!("{}{}", state.db_path, suffix));
        }
        std::fs::copy(src, &state.db_path)?;
        *guard = store::db::open(&state.db_path).map_err(store::error::StoreError::Db)?;
    }
    Ok(())
}

/// A consistent snapshot of the live database, via SQLite's online backup API.
pub(crate) fn db_snapshot_bytes(state: &AppState) -> Result<Vec<u8>, AppError> {
    let export_path = Path::new(&state.db_path).with_extension("export.db");
    let _ = std::fs::remove_file(&export_path);

    {
        let conn = state.conn()?;
        conn.backup(DatabaseName::Main, &export_path, None)
            .map_err(store::error::StoreError::Db)?;
    }

    let bytes = std::fs::read(&export_path)?;
    let _ = std::fs::remove_file(&export_path);
    if bytes.is_empty() {
        Err(AppError::Io("database export is empty".into()))
    } else {
        Ok(bytes)
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::logging::DebugLog;

    fn tmp(name: &str) -> std::path::PathBuf {
        let stamp = std::time::SystemTime::now()
            .duration_since(std::time::UNIX_EPOCH)
            .unwrap()
            .as_nanos();
        std::env::temp_dir().join(format!(
            "akon_money_{}_{}_{}",
            std::process::id(),
            stamp,
            name
        ))
    }

    #[test]
    fn db_snapshot_bytes_returns_valid_non_empty_database() {
        let db_path = tmp("snapshot.db");
        let exported_path = tmp("snapshot-exported.db");
        let db_path_str = db_path.to_string_lossy().into_owned();
        let conn = store::db::open(&db_path_str).unwrap();
        let state = AppState::new(
            db_path_str,
            conn,
            DebugLog::new(
                tmp("snapshot.log").to_string_lossy().into_owned(),
                tmp("snapshot.debug.on").to_string_lossy().into_owned(),
            ),
        );

        let bytes = db_snapshot_bytes(&state).unwrap();
        std::fs::write(&exported_path, &bytes).unwrap();

        assert!(!bytes.is_empty());
        store::read::backup::validate_db_file(exported_path.to_str().unwrap()).unwrap();

        drop(state);
        let _ = std::fs::remove_file(db_path);
        let _ = std::fs::remove_file(exported_path);
    }

    #[test]
    fn write_export_bytes_writes_all_bytes_to_regular_path() {
        let dest = tmp("export.bin");
        let dest_str = dest.to_string_lossy().into_owned();

        write_export_bytes(None, &dest_str, b"not empty").unwrap();

        assert_eq!(std::fs::read(&dest).unwrap(), b"not empty");
        let _ = std::fs::remove_file(dest);
    }

    #[test]
    fn write_export_bytes_creates_missing_parent_dirs() {
        let dir = tmp("nested");
        let dest = dir.join("deeper").join("export.bin");
        let dest_str = dest.to_string_lossy().into_owned();

        write_export_bytes(None, &dest_str, b"payload").unwrap();

        assert_eq!(std::fs::read(&dest).unwrap(), b"payload");
        let _ = std::fs::remove_dir_all(dir);
    }
}
