//! Tauri command layer over the `store` crate + a lightweight app activity log.
//! The log is a plain text file separate from the SQLite DB and records *events*
//! (an expense was created/updated/deleted, a backup happened) — never the
//! contents of any transaction.

use std::fs::OpenOptions;
use std::io::Write;
use std::sync::Mutex;

use rusqlite::Connection;
use serde::Serialize;
use tauri::{Manager, State};

use store::backup::DbStats;
use store::dashboard::DashboardMetrics;
use store::models::{ExpenseQuery, ExpenseRecord, NewExpense, Page, Tag};

struct AppState {
    db_path: String,
    log_path: String,
    conn: Mutex<Connection>,
}

impl AppState {
    fn conn(&self) -> Result<std::sync::MutexGuard<'_, Connection>, String> {
        self.conn.lock().map_err(|e| e.to_string())
    }

    /// Append a timestamped event to the activity log. No transaction contents;
    /// failures are ignored (logging must never break a user action).
    fn log(&self, event: &str) {
        if let Ok(mut f) = OpenOptions::new()
            .create(true)
            .append(true)
            .open(&self.log_path)
        {
            let _ = writeln!(f, "{}  {}", chrono::Utc::now().to_rfc3339(), event);
        }
    }
}

#[derive(Serialize)]
struct LogInfo {
    size_bytes: u64,
    entries: u64,
}

// ── expenses ──────────────────────────────────────────────────────────────────

#[tauri::command]
fn create_expense(state: State<AppState>, expense: NewExpense) -> Result<ExpenseRecord, String> {
    let rec = {
        let conn = state.conn()?;
        store::expenses::create_expense(&conn, &expense).map_err(|e| e.to_string())?
    };
    state.log("expense.created");
    Ok(rec)
}

#[tauri::command]
fn update_expense(
    state: State<AppState>,
    id: i64,
    expense: NewExpense,
) -> Result<ExpenseRecord, String> {
    let rec = {
        let conn = state.conn()?;
        store::expenses::update_expense(&conn, id, &expense).map_err(|e| e.to_string())?
    };
    state.log("expense.updated");
    Ok(rec)
}

#[tauri::command]
fn delete_expense(state: State<AppState>, id: i64) -> Result<(), String> {
    {
        let conn = state.conn()?;
        store::expenses::delete_expense(&conn, id).map_err(|e| e.to_string())?;
    }
    state.log("expense.deleted");
    Ok(())
}

#[tauri::command]
fn get_expense(state: State<AppState>, id: i64) -> Result<ExpenseRecord, String> {
    let conn = state.conn()?;
    store::expenses::get_expense(&conn, id).map_err(|e| e.to_string())
}

#[tauri::command]
fn list_expenses(
    state: State<AppState>,
    query: ExpenseQuery,
) -> Result<Page<ExpenseRecord>, String> {
    let conn = state.conn()?;
    store::expenses::list_expenses(&conn, &query).map_err(|e| e.to_string())
}

// ── tags ──────────────────────────────────────────────────────────────────────

#[tauri::command]
fn list_tags(state: State<AppState>) -> Result<Vec<Tag>, String> {
    let conn = state.conn()?;
    store::tags::list_tags(&conn).map_err(|e| e.to_string())
}

#[tauri::command]
fn create_tag(
    state: State<AppState>,
    name: String,
    color: String,
    category: String,
) -> Result<Tag, String> {
    let tag = {
        let conn = state.conn()?;
        store::tags::create_tag(&conn, &name, &color, &category).map_err(|e| e.to_string())?
    };
    state.log("tag.created");
    Ok(tag)
}

#[tauri::command]
fn create_tag_with_id(
    state: State<AppState>,
    id: i64,
    name: String,
    color: String,
    category: String,
) -> Result<Tag, String> {
    let tag = {
        let conn = state.conn()?;
        store::tags::create_tag_with_id(&conn, id, &name, &color, &category)
            .map_err(|e| e.to_string())?
    };
    state.log("tag.created");
    Ok(tag)
}

#[tauri::command]
fn update_tag(
    state: State<AppState>,
    id: i64,
    name: String,
    color: String,
    category: String,
) -> Result<Tag, String> {
    let tag = {
        let conn = state.conn()?;
        store::tags::update_tag(&conn, id, &name, &color, &category).map_err(|e| e.to_string())?
    };
    state.log("tag.updated");
    Ok(tag)
}

#[tauri::command]
fn update_tag_with_id(
    state: State<AppState>,
    id: i64,
    new_id: i64,
    name: String,
    color: String,
    category: String,
) -> Result<Tag, String> {
    let tag = {
        let conn = state.conn()?;
        store::tags::update_tag_with_id(&conn, id, new_id, &name, &color, &category)
            .map_err(|e| e.to_string())?
    };
    state.log("tag.updated");
    Ok(tag)
}

#[tauri::command]
fn delete_tag(state: State<AppState>, id: i64) -> Result<(), String> {
    {
        let conn = state.conn()?;
        store::tags::delete_tag(&conn, id).map_err(|e| e.to_string())?;
    }
    state.log("tag.deleted");
    Ok(())
}

#[tauri::command]
fn most_used_tags(state: State<AppState>, limit: u32) -> Result<Vec<Tag>, String> {
    let conn = state.conn()?;
    store::tags::most_used(&conn, limit).map_err(|e| e.to_string())
}

// ── dashboard + settings ───────────────────────────────────────────────────────

#[tauri::command]
fn dashboard_metrics(state: State<AppState>) -> Result<DashboardMetrics, String> {
    let conn = state.conn()?;
    store::dashboard::metrics(&conn).map_err(|e| e.to_string())
}

#[tauri::command]
fn db_stats(state: State<AppState>) -> Result<DbStats, String> {
    let conn = state.conn()?;
    store::backup::stats(&conn, &state.db_path).map_err(|e| e.to_string())
}

#[tauri::command]
fn log_info(state: State<AppState>) -> LogInfo {
    let size_bytes = std::fs::metadata(&state.log_path)
        .map(|m| m.len())
        .unwrap_or(0);
    let entries = std::fs::read_to_string(&state.log_path)
        .map(|s| s.lines().count() as u64)
        .unwrap_or(0);
    LogInfo {
        size_bytes,
        entries,
    }
}

/// The full activity-log text, for viewing inside the app.
#[tauri::command]
fn log_content(state: State<AppState>) -> String {
    std::fs::read_to_string(&state.log_path).unwrap_or_default()
}

// ── export / import ────────────────────────────────────────────────────────────

/// Make sure the chosen destination's parent directory exists before we write to
/// it — a missing directory is the usual cause of "No such file or directory"
/// (os error 2) when saving to a path the file dialog handed back.
fn ensure_parent_dir(dest: &str) -> Result<(), String> {
    if let Some(parent) = std::path::Path::new(dest).parent() {
        if !parent.as_os_str().is_empty() {
            std::fs::create_dir_all(parent).map_err(|e| e.to_string())?;
        }
    }
    Ok(())
}

fn checkpoint_db(state: &AppState) -> Result<(), String> {
    let conn = state.conn()?;
    conn.execute_batch("PRAGMA wal_checkpoint(TRUNCATE);")
        .map_err(|e| e.to_string())
}

fn replace_db_from_path(state: &AppState, src: &str) -> Result<(), String> {
    store::backup::validate_db_file(src).map_err(|e| e.to_string())?;
    {
        let mut guard = state.conn()?;
        *guard = Connection::open_in_memory().map_err(|e| e.to_string())?;
        for suffix in ["-wal", "-shm"] {
            let _ = std::fs::remove_file(format!("{}{}", state.db_path, suffix));
        }
        std::fs::copy(src, &state.db_path).map_err(|e| e.to_string())?;
        *guard = store::db::open(&state.db_path).map_err(|e| e.to_string())?;
    }
    state.log("db.imported");
    Ok(())
}

#[tauri::command]
fn export_csv_data(state: State<AppState>) -> Result<String, String> {
    let csv = {
        let conn = state.conn()?;
        let rows = store::expenses::all(&conn).map_err(|e| e.to_string())?;
        store::csv::expenses_to_csv(&rows)
    };
    state.log("csv.exported");
    Ok(csv)
}

#[tauri::command]
fn export_db_bytes(state: State<AppState>) -> Result<Vec<u8>, String> {
    checkpoint_db(state.inner())?;
    let bytes = std::fs::read(&state.db_path).map_err(|e| e.to_string())?;
    state.log("db.exported");
    Ok(bytes)
}

#[tauri::command]
fn export_csv(state: State<AppState>, dest: String) -> Result<(), String> {
    ensure_parent_dir(&dest)?;
    {
        let conn = state.conn()?;
        let rows = store::expenses::all(&conn).map_err(|e| e.to_string())?;
        std::fs::write(&dest, store::csv::expenses_to_csv(&rows)).map_err(|e| e.to_string())?;
    }
    state.log("csv.exported");
    Ok(())
}

#[tauri::command]
fn export_db(state: State<AppState>, dest: String) -> Result<(), String> {
    ensure_parent_dir(&dest)?;
    checkpoint_db(state.inner())?;
    std::fs::copy(&state.db_path, &dest).map_err(|e| e.to_string())?;
    state.log("db.exported");
    Ok(())
}

#[tauri::command]
fn export_log(state: State<AppState>, dest: String) -> Result<(), String> {
    ensure_parent_dir(&dest)?;
    std::fs::copy(&state.log_path, &dest)
        .map(|_| ())
        .map_err(|e| e.to_string())
}

#[tauri::command]
fn validate_import(src: String) -> Result<(), String> {
    store::backup::validate_db_file(&src).map_err(|e| e.to_string())
}

#[tauri::command]
fn validate_import_bytes(state: State<AppState>, bytes: Vec<u8>) -> Result<(), String> {
    if bytes.is_empty() {
        return Err("backup file is empty".into());
    }

    let import_path = std::path::Path::new(&state.db_path).with_extension("validate.db");
    std::fs::write(&import_path, bytes).map_err(|e| e.to_string())?;

    let import_path = import_path.to_string_lossy().into_owned();
    let result = store::backup::validate_db_file(&import_path).map_err(|e| e.to_string());
    let _ = std::fs::remove_file(&import_path);
    result
}

#[tauri::command]
fn import_db(state: State<AppState>, src: String) -> Result<(), String> {
    replace_db_from_path(state.inner(), &src)
}

#[tauri::command]
fn import_db_bytes(state: State<AppState>, bytes: Vec<u8>) -> Result<(), String> {
    if bytes.is_empty() {
        return Err("backup file is empty".into());
    }

    let import_path = std::path::Path::new(&state.db_path).with_extension("import.db");
    std::fs::write(&import_path, bytes).map_err(|e| e.to_string())?;

    let import_path = import_path.to_string_lossy().into_owned();
    let result = replace_db_from_path(state.inner(), &import_path);
    let _ = std::fs::remove_file(&import_path);
    result
}

// ── app entry ──────────────────────────────────────────────────────────────────

#[cfg_attr(mobile, tauri::mobile_entry_point)]
pub fn run() {
    tauri::Builder::default()
        .plugin(tauri_plugin_opener::init())
        .plugin(tauri_plugin_fs::init())
        .plugin(tauri_plugin_dialog::init())
        .setup(|app| {
            let dir = app.path().app_data_dir().expect("no app data dir");
            std::fs::create_dir_all(&dir).ok();
            let db_path = dir.join("akon-money.db").to_string_lossy().into_owned();
            let log_path = dir.join("akon-money.log").to_string_lossy().into_owned();
            let conn = store::db::open(&db_path).expect("failed to open database");
            let state = AppState {
                db_path,
                log_path,
                conn: Mutex::new(conn),
            };
            state.log("app.started");
            app.manage(state);
            Ok(())
        })
        .invoke_handler(tauri::generate_handler![
            create_expense,
            update_expense,
            delete_expense,
            get_expense,
            list_expenses,
            list_tags,
            create_tag,
            create_tag_with_id,
            update_tag,
            update_tag_with_id,
            delete_tag,
            most_used_tags,
            dashboard_metrics,
            db_stats,
            log_info,
            log_content,
            export_csv_data,
            export_db_bytes,
            export_csv,
            export_db,
            export_log,
            validate_import,
            validate_import_bytes,
            import_db,
            import_db_bytes,
        ])
        .run(tauri::generate_context!())
        .expect("error while running tauri application");
}
