//! Tauri command layer: thin wrappers over the `store` crate. Holds one SQLite
//! connection (behind a Mutex) opened in the app data dir at startup.

use std::sync::Mutex;

use rusqlite::Connection;
use tauri::{Manager, State};

use store::backup::DbStats;
use store::dashboard::DashboardMetrics;
use store::models::{ExpenseQuery, ExpenseRecord, NewExpense, Page, Tag};

struct AppState {
    db_path: String,
    conn: Mutex<Connection>,
}

impl AppState {
    fn conn(&self) -> Result<std::sync::MutexGuard<'_, Connection>, String> {
        self.conn.lock().map_err(|e| e.to_string())
    }
}

// ── expenses ─────────────────────────────────────────────────────────────────

#[tauri::command]
fn create_expense(state: State<AppState>, expense: NewExpense) -> Result<ExpenseRecord, String> {
    let conn = state.conn()?;
    store::expenses::create_expense(&conn, &expense).map_err(|e| e.to_string())
}

#[tauri::command]
fn update_expense(
    state: State<AppState>,
    id: i64,
    expense: NewExpense,
) -> Result<ExpenseRecord, String> {
    let conn = state.conn()?;
    store::expenses::update_expense(&conn, id, &expense).map_err(|e| e.to_string())
}

#[tauri::command]
fn delete_expense(state: State<AppState>, id: i64) -> Result<(), String> {
    let conn = state.conn()?;
    store::expenses::delete_expense(&conn, id).map_err(|e| e.to_string())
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

// ── tags ─────────────────────────────────────────────────────────────────────

#[tauri::command]
fn list_tags(state: State<AppState>) -> Result<Vec<Tag>, String> {
    let conn = state.conn()?;
    store::tags::list_tags(&conn).map_err(|e| e.to_string())
}

#[tauri::command]
fn create_tag(state: State<AppState>, name: String, color: String) -> Result<Tag, String> {
    let conn = state.conn()?;
    store::tags::create_tag(&conn, &name, &color).map_err(|e| e.to_string())
}

#[tauri::command]
fn update_tag(
    state: State<AppState>,
    id: i64,
    name: String,
    color: String,
) -> Result<Tag, String> {
    let conn = state.conn()?;
    store::tags::update_tag(&conn, id, &name, &color).map_err(|e| e.to_string())
}

#[tauri::command]
fn delete_tag(state: State<AppState>, id: i64) -> Result<(), String> {
    let conn = state.conn()?;
    store::tags::delete_tag(&conn, id).map_err(|e| e.to_string())
}

// ── dashboard + settings ──────────────────────────────────────────────────────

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

// ── export / import ───────────────────────────────────────────────────────────

#[tauri::command]
fn export_csv(state: State<AppState>, dest: String) -> Result<(), String> {
    let conn = state.conn()?;
    let rows = store::expenses::all(&conn).map_err(|e| e.to_string())?;
    let csv = store::csv::expenses_to_csv(&rows);
    std::fs::write(&dest, csv).map_err(|e| e.to_string())
}

#[tauri::command]
fn export_db(state: State<AppState>, dest: String) -> Result<(), String> {
    let conn = state.conn()?;
    // Fold the WAL into the main file so the copy is a complete database.
    conn.execute_batch("PRAGMA wal_checkpoint(TRUNCATE);")
        .map_err(|e| e.to_string())?;
    drop(conn);
    std::fs::copy(&state.db_path, &dest).map_err(|e| e.to_string())?;
    Ok(())
}

#[tauri::command]
fn validate_import(src: String) -> Result<(), String> {
    store::backup::validate_db_file(&src).map_err(|e| e.to_string())
}

#[tauri::command]
fn import_db(state: State<AppState>, src: String) -> Result<(), String> {
    // Validate BEFORE touching the live DB, so a bad file never destroys data.
    store::backup::validate_db_file(&src).map_err(|e| e.to_string())?;
    let mut guard = state.conn()?;
    // Close the live connection (swap in a throwaway) so its file is unlocked.
    *guard = Connection::open_in_memory().map_err(|e| e.to_string())?;
    for suffix in ["-wal", "-shm"] {
        let _ = std::fs::remove_file(format!("{}{}", state.db_path, suffix));
    }
    std::fs::copy(&src, &state.db_path).map_err(|e| e.to_string())?;
    *guard = store::db::open(&state.db_path).map_err(|e| e.to_string())?;
    Ok(())
}

// ── app entry ─────────────────────────────────────────────────────────────────

#[cfg_attr(mobile, tauri::mobile_entry_point)]
pub fn run() {
    tauri::Builder::default()
        .plugin(tauri_plugin_opener::init())
        .plugin(tauri_plugin_dialog::init())
        .setup(|app| {
            let dir = app.path().app_data_dir().expect("no app data dir");
            std::fs::create_dir_all(&dir).ok();
            let db_path = dir.join("akon-money.db").to_string_lossy().into_owned();
            let conn = store::db::open(&db_path).expect("failed to open database");
            app.manage(AppState {
                db_path,
                conn: Mutex::new(conn),
            });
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
            update_tag,
            delete_tag,
            dashboard_metrics,
            db_stats,
            export_csv,
            export_db,
            validate_import,
            import_db,
        ])
        .run(tauri::generate_context!())
        .expect("error while running tauri application");
}
