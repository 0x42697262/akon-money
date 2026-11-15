//! Backup commands: CSV/DB import (mutating) and CSV/DB file export (writes
//! to a user-chosen destination), plus the file plumbing they share.

use std::io::Write;
use std::path::Path;
use std::str::FromStr;
use std::time::{SystemTime, UNIX_EPOCH};

use store::models::CsvColumnConfig;
use tauri::{AppHandle, State};
use tauri_plugin_fs::{FilePath, FsExt, OpenOptions as FsOpenOptions};

use crate::error::AppError;
use crate::state::AppState;

#[tauri::command]
pub fn import_csv_bytes(state: State<AppState>, bytes: Vec<u8>) -> Result<usize, AppError> {
    let byte_len = bytes.len();
    state.log.traced_detail(
        "INFO",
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
        "INFO",
        "backup",
        "import_db_bytes",
        || format!("bytes={byte_len}"),
        || {
            if bytes.is_empty() {
                return Err(AppError::Validation("backup file is empty".into()));
            }

            let nonce = SystemTime::now()
                .duration_since(UNIX_EPOCH)
                .unwrap_or_default()
                .as_nanos();
            let import_path = Path::new(&state.db_path).with_extension(format!(
                "import-{}-{nonce}.db",
                std::process::id()
            ));
            std::fs::write(&import_path, &bytes)?;

            let result = replace_db_from_path(&state, &import_path.to_string_lossy());
            remove_db_files(&import_path);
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
    state.log.traced_detail(
        "INFO",
        "backup",
        "export_csv",
        || {
            let configured = columns
                .iter()
                .map(|c| {
                    format!(
                        "{:?}:tag_ids={}:minor_divided={}:date_only={}",
                        c.key, c.tags_as_ids, c.amount_minor_divided, c.spent_at_date_only
                    )
                })
                .collect::<Vec<_>>()
                .join(",");
            format!(
                "dest_kind={} columns={} config=[{configured}]",
                destination_kind(&dest),
                columns.len()
            )
        },
        || {
            let bytes = {
                let conn = state.conn()?;
                store::read::csv_export::csv_bytes(&conn, &columns)?
            };
            let byte_len = bytes.len();
            write_export_bytes(Some(&app), &dest, &bytes)?;
            Ok(byte_len)
        },
        |bytes| format!("{bytes} bytes"),
    )
    .map(|_| ())
}

#[tauri::command]
pub fn export_db(app: AppHandle, state: State<AppState>, dest: String) -> Result<(), AppError> {
    state.log.traced_detail(
        "INFO",
        "backup",
        "export_db",
        || format!("dest_kind={}", destination_kind(&dest)),
        || {
            let bytes = db_snapshot_bytes(&state)?;
            let byte_len = bytes.len();
            write_export_bytes(Some(&app), &dest, &bytes)?;
            Ok(byte_len)
        },
        |bytes| format!("{bytes} bytes"),
    )
    .map(|_| ())
}

// ── shared file plumbing ────────────────────────────────────────────────────

pub(crate) fn destination_kind(dest: &str) -> &'static str {
    match FilePath::from_str(dest) {
        Ok(FilePath::Path(_)) => "path",
        Ok(FilePath::Url(_)) => "uri",
        Err(_) => "invalid",
    }
}

fn remove_db_files(path: &Path) {
    let _ = std::fs::remove_file(path);
    for suffix in ["-wal", "-shm"] {
        let _ = std::fs::remove_file(format!("{}{suffix}", path.display()));
    }
}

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

/// Migrate and validate `src`, then transactionally copy it into the live
/// connection. SQLite rolls back the destination if the backup is interrupted.
fn replace_db_from_path(state: &AppState, src: &str) -> Result<(), AppError> {
    let mut conn = state.conn()?;
    Ok(store::write::backup::restore_from_file(&mut conn, src)?)
}

/// A consistent snapshot of the live database, via SQLite's online backup API.
pub(crate) fn db_snapshot_bytes(state: &AppState) -> Result<Vec<u8>, AppError> {
    let export_path = Path::new(&state.db_path).with_extension("export.db");
    let _ = std::fs::remove_file(&export_path);

    {
        let conn = state.conn()?;
        store::read::backup::snapshot_to_file(&conn, export_path.to_str().ok_or_else(|| {
            AppError::Io("database path is not valid UTF-8".into())
        })?)?;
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

    fn insert_expense(conn: &rusqlite::Connection, notes: &str) {
        conn.execute(
            "INSERT INTO expenses (
                amount_minor, currency_code, currency_exponent, notes,
                spent_at, created_at, updated_at
             ) VALUES (100, 'PHP', 2, ?1, '2026-01-01', '2026-01-01', '2026-01-01')",
            [notes],
        )
        .unwrap();
    }

    fn expense_notes(state: &AppState) -> Vec<String> {
        let conn = state.conn().unwrap();
        let mut stmt = conn
            .prepare("SELECT notes FROM expenses ORDER BY id")
            .unwrap();
        let notes = stmt
            .query_map([], |row| row.get(0))
            .unwrap()
            .collect::<Result<Vec<_>, _>>()
            .unwrap();
        notes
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

    fn state_at(name: &str) -> (AppState, std::path::PathBuf) {
        let path = tmp(name);
        let path_str = path.to_string_lossy().into_owned();
        let conn = store::db::open(&path_str).unwrap();
        let state = AppState::new(
            path_str,
            conn,
            DebugLog::new(
                tmp(&format!("{name}.log")).to_string_lossy().into_owned(),
                tmp(&format!("{name}.debug.on")).to_string_lossy().into_owned(),
            ),
        );
        (state, path)
    }

    #[test]
    fn backup_round_trip_carries_app_state() {
        let (source, source_path) = state_at("app-state-source.db");
        {
            let mut conn = source.conn().unwrap();
            store::write::app_state::put(&mut conn, "akon-money:income:v1", r#"{"before":"1","now":"2"}"#)
                .unwrap();
            store::write::app_state::put(&mut conn, "akon-money.categories", r#"["Food"]"#).unwrap();
        }
        let backup_path = tmp("app-state-backup.db");
        std::fs::write(&backup_path, db_snapshot_bytes(&source).unwrap()).unwrap();

        let (target, target_path) = state_at("app-state-target.db");
        replace_db_from_path(&target, backup_path.to_str().unwrap()).unwrap();

        let restored = store::read::app_state::list(&target.conn().unwrap()).unwrap();
        let expected = store::read::app_state::list(&source.conn().unwrap()).unwrap();
        assert_eq!(restored, expected);
        assert_eq!(restored.len(), 2);

        drop(source);
        drop(target);
        remove_db_files(&source_path);
        remove_db_files(&target_path);
        remove_db_files(&backup_path);
    }

    #[test]
    fn replace_db_migrates_an_older_backup_before_import() {
        let live_path = tmp("replace-live.db");
        let candidate_path = tmp("replace-v4.db");
        let live_path_str = live_path.to_string_lossy().into_owned();
        let candidate_path_str = candidate_path.to_string_lossy().into_owned();

        let live = store::db::open(&live_path_str).unwrap();
        insert_expense(&live, "live data");
        let state = AppState::new(
            live_path_str,
            live,
            DebugLog::new(
                tmp("replace.log").to_string_lossy().into_owned(),
                tmp("replace.debug.on").to_string_lossy().into_owned(),
            ),
        );

        let candidate = store::db::open(&candidate_path_str).unwrap();
        insert_expense(&candidate, "imported data");
        candidate
            .execute_batch(
                "DROP TABLE app_state; DROP TABLE exchange_rates;
                 ALTER TABLE expenses DROP COLUMN main_amount_minor; ALTER TABLE expenses DROP COLUMN main_currency_code;
                 ALTER TABLE expenses DROP COLUMN exchange_rate; ALTER TABLE expenses DROP COLUMN rate_source;
                 ALTER TABLE expenses DROP COLUMN rate_date;
                 ALTER TABLE tags DROP COLUMN is_transfer; PRAGMA user_version=4;",
            )
            .unwrap();
        drop(candidate);

        replace_db_from_path(&state, &candidate_path_str).unwrap();

        assert_eq!(expense_notes(&state), vec!["imported data"]);
        let conn = state.conn().unwrap();
        let transfer_column: i64 = conn
            .query_row(
                "SELECT COUNT(*) FROM pragma_table_info('tags') WHERE name='is_transfer'",
                [],
                |row| row.get(0),
            )
            .unwrap();
        assert_eq!(transfer_column, 1);
        drop(conn);

        drop(state);
        remove_db_files(&live_path);
        remove_db_files(&candidate_path);
    }

    #[test]
    fn invalid_candidate_does_not_change_live_data() {
        let live_path = tmp("invalid-live.db");
        let candidate_path = tmp("invalid-candidate.db");
        let live_path_str = live_path.to_string_lossy().into_owned();
        let candidate_path_str = candidate_path.to_string_lossy().into_owned();

        let live = store::db::open(&live_path_str).unwrap();
        insert_expense(&live, "must survive");
        let state = AppState::new(
            live_path_str,
            live,
            DebugLog::new(
                tmp("invalid.log").to_string_lossy().into_owned(),
                tmp("invalid.debug.on").to_string_lossy().into_owned(),
            ),
        );

        let candidate = rusqlite::Connection::open(&candidate_path).unwrap();
        candidate
            .execute_batch(
                "CREATE TABLE expenses (id INTEGER PRIMARY KEY);
                 CREATE TABLE tags (id INTEGER PRIMARY KEY);
                 CREATE TABLE expense_tags (expense_id INTEGER, tag_id INTEGER);
                 PRAGMA user_version=5;",
            )
            .unwrap();
        drop(candidate);

        assert!(matches!(
            replace_db_from_path(&state, &candidate_path_str),
            Err(AppError::Validation(_))
        ));
        assert_eq!(expense_notes(&state), vec!["must survive"]);

        drop(state);
        remove_db_files(&live_path);
        remove_db_files(&candidate_path);
    }

    #[test]
    fn failed_backup_copy_rolls_back_live_data() {
        let live_path = tmp("rollback-live.db");
        let candidate_path = tmp("rollback-candidate.db");
        let live_path_str = live_path.to_string_lossy().into_owned();
        let candidate_path_str = candidate_path.to_string_lossy().into_owned();

        let live = store::db::open(&live_path_str).unwrap();
        insert_expense(&live, "must survive");
        let state = AppState::new(
            live_path_str,
            live,
            DebugLog::new(
                tmp("rollback.log").to_string_lossy().into_owned(),
                tmp("rollback.debug.on").to_string_lossy().into_owned(),
            ),
        );

        // SQLite rejects backup into a WAL database when page sizes differ.
        let candidate = rusqlite::Connection::open(&candidate_path).unwrap();
        candidate.pragma_update(None, "page_size", 8192).unwrap();
        candidate.execute_batch("VACUUM; PRAGMA foreign_keys=ON;").unwrap();
        store::db::migrate(&candidate).unwrap();
        insert_expense(&candidate, "should not import");
        drop(candidate);

        assert!(replace_db_from_path(&state, &candidate_path_str).is_err());
        assert_eq!(expense_notes(&state), vec!["must survive"]);

        drop(state);
        remove_db_files(&live_path);
        remove_db_files(&candidate_path);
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
