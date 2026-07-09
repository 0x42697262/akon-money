//! Tauri command layer over the `store` crate plus an opt-in **debug log**.
//!
//! The debug log is a plain-text file, separate from the SQLite DB, aimed at
//! power users and developers who need to trace what the app did. When enabled
//! it records every backend command call — the arguments, the outcome (ok/err),
//! and how long it took. It is **disabled by default** (an absent/empty log
//! costs nothing) and is toggled from Settings; the on/off choice is persisted
//! in a small marker file so it survives restarts.
//!
//! One bounded line per event, no timezone in the stamp:
//! ```text
//! 2026-07-09 14:23:01.123  INFO   expense    create_expense amount=1234 → ok (1.2ms)
//! └─────── stamp ────────┘  └lvl┘  └service┘  └──────────────── message ─────────────┘
//! ```

use std::fs::OpenOptions as StdOpenOptions;
use std::io::Write;
use std::path::Path;
use std::str::FromStr;
use std::sync::atomic::{AtomicBool, Ordering};
use std::sync::Mutex;
use std::time::Instant;

use rusqlite::{Connection, DatabaseName};
use serde::Serialize;
use tauri::{AppHandle, Manager, State};
use tauri_plugin_fs::{FilePath, FsExt, OpenOptions as FsOpenOptions};

use store::backup::DbStats;
use store::dashboard::DashboardMetrics;
use store::models::{ExpenseQuery, ExpenseRecord, NewExpense, Page, Tag};

struct AppState {
    db_path: String,
    log_path: String,
    /// Marker file whose presence means "debug logging is on".
    debug_flag_path: String,
    debug_enabled: AtomicBool,
    conn: Mutex<Connection>,
}

/// Timestamp for a log line: `YYYY-MM-DD HH:MM:SS.mmm`, no timezone suffix.
/// (UTC underneath — reliable everywhere including Android, which has no
/// `/etc/localtime` — but the offset is intentionally not printed.)
fn now_stamp() -> String {
    chrono::Utc::now()
        .format("%Y-%m-%d %H:%M:%S%.3f")
        .to_string()
}

/// One aligned, greppable line: `STAMP  LEVEL  SERVICE  MESSAGE`.
fn format_log_line(stamp: &str, level: &str, service: &str, message: &str) -> String {
    format!("{stamp}  {level:<5}  {service:<9}  {message}")
}

/// Just the file name of a path, for tidy log lines (full paths can be long and
/// leak directory structure).
fn base_name(path: &str) -> String {
    Path::new(path)
        .file_name()
        .map(|s| s.to_string_lossy().into_owned())
        .unwrap_or_else(|| path.to_string())
}

impl AppState {
    fn conn(&self) -> Result<std::sync::MutexGuard<'_, Connection>, String> {
        self.conn.lock().map_err(|e| e.to_string())
    }

    fn debug_enabled(&self) -> bool {
        self.debug_enabled.load(Ordering::Relaxed)
    }

    /// Enable/disable debug logging and persist the choice. When turning **off**
    /// we record the transition before flipping the flag (so the line still
    /// lands); when turning **on** we flip first so the "enabled" line is kept.
    fn set_debug_enabled(&self, on: bool) -> Result<(), String> {
        if on {
            std::fs::write(&self.debug_flag_path, b"1").map_err(|e| e.to_string())?;
            self.debug_enabled.store(true, Ordering::Relaxed);
            self.record("INFO", "log", "debug logging enabled");
        } else {
            self.record("INFO", "log", "debug logging disabled");
            self.debug_enabled.store(false, Ordering::Relaxed);
            if let Err(e) = std::fs::remove_file(&self.debug_flag_path) {
                if e.kind() != std::io::ErrorKind::NotFound {
                    return Err(e.to_string());
                }
            }
        }
        Ok(())
    }

    /// Append one formatted line. A no-op unless debug logging is enabled; write
    /// failures are ignored (logging must never break a user action).
    fn record(&self, level: &str, service: &str, message: &str) {
        if !self.debug_enabled() {
            return;
        }
        let line = format_log_line(&now_stamp(), level, service, message);
        if let Ok(mut f) = StdOpenOptions::new()
            .create(true)
            .append(true)
            .open(&self.log_path)
        {
            let _ = writeln!(f, "{line}");
        }
    }

    /// Run a backend command closure, recording the call, its outcome and how
    /// long it took as a single trace line. All the timing/formatting work is
    /// skipped when debug logging is off (the common case).
    fn traced<T, F>(&self, service: &str, call: &str, args: &str, f: F) -> Result<T, String>
    where
        F: FnOnce() -> Result<T, String>,
    {
        self.traced_detail(service, call, args, f, |_| String::new())
    }

    /// Like [`traced`], but `detail` turns a successful value into extra context
    /// (row/byte counts, etc.) appended after `ok`.
    fn traced_detail<T, F, D>(
        &self,
        service: &str,
        call: &str,
        args: &str,
        f: F,
        detail: D,
    ) -> Result<T, String>
    where
        F: FnOnce() -> Result<T, String>,
        D: FnOnce(&T) -> String,
    {
        if !self.debug_enabled() {
            return f();
        }
        let start = Instant::now();
        let result = f();
        let ms = start.elapsed().as_secs_f64() * 1000.0;
        let (level, outcome) = match &result {
            Ok(value) => {
                let extra = detail(value);
                let outcome = if extra.is_empty() {
                    "ok".to_string()
                } else {
                    format!("ok {extra}")
                };
                ("INFO", outcome)
            }
            Err(e) => ("ERROR", format!("err: {e}")),
        };
        let space = if args.is_empty() { "" } else { " " };
        self.record(
            level,
            service,
            &format!("{call}{space}{args} → {outcome} ({ms:.1}ms)"),
        );
        result
    }
}

#[derive(Serialize)]
struct LogInfo {
    size_bytes: u64,
    entries: u64,
    enabled: bool,
}

// ── expenses ──────────────────────────────────────────────────────────────────

#[tauri::command]
fn create_expense(state: State<AppState>, expense: NewExpense) -> Result<ExpenseRecord, String> {
    let args = format!(
        "amount={} tags={:?} notes_len={}",
        expense.amount_minor,
        expense.tag_ids,
        expense.notes.len()
    );
    state.traced("expense", "create_expense", &args, || {
        let conn = state.conn()?;
        store::expenses::create_expense(&conn, &expense).map_err(|e| e.to_string())
    })
}

#[tauri::command]
fn update_expense(
    state: State<AppState>,
    id: i64,
    expense: NewExpense,
) -> Result<ExpenseRecord, String> {
    let args = format!("id={id} amount={} tags={:?}", expense.amount_minor, expense.tag_ids);
    state.traced("expense", "update_expense", &args, || {
        let conn = state.conn()?;
        store::expenses::update_expense(&conn, id, &expense).map_err(|e| e.to_string())
    })
}

#[tauri::command]
fn delete_expense(state: State<AppState>, id: i64) -> Result<(), String> {
    state.traced("expense", "delete_expense", &format!("id={id}"), || {
        let conn = state.conn()?;
        store::expenses::delete_expense(&conn, id).map_err(|e| e.to_string())
    })
}

#[tauri::command]
fn get_expense(state: State<AppState>, id: i64) -> Result<ExpenseRecord, String> {
    state.traced("expense", "get_expense", &format!("id={id}"), || {
        let conn = state.conn()?;
        store::expenses::get_expense(&conn, id).map_err(|e| e.to_string())
    })
}

#[tauri::command]
fn list_expenses(
    state: State<AppState>,
    query: ExpenseQuery,
) -> Result<Page<ExpenseRecord>, String> {
    let args = format!(
        "page={} size={} sort={:?} search={:?} tags={:?}",
        query.page, query.page_size, query.sort, query.search, query.tag_ids
    );
    state.traced_detail(
        "expense",
        "list_expenses",
        &args,
        || {
            let conn = state.conn()?;
            store::expenses::list_expenses(&conn, &query).map_err(|e| e.to_string())
        },
        |page| format!("{}/{} rows", page.items.len(), page.total),
    )
}

// ── tags ──────────────────────────────────────────────────────────────────────

#[tauri::command]
fn list_tags(state: State<AppState>) -> Result<Vec<Tag>, String> {
    state.traced_detail(
        "tag",
        "list_tags",
        "",
        || {
            let conn = state.conn()?;
            store::tags::list_tags(&conn).map_err(|e| e.to_string())
        },
        |tags| format!("{} tags", tags.len()),
    )
}

#[tauri::command]
fn create_tag(
    state: State<AppState>,
    name: String,
    color: String,
    category: String,
    is_transfer: bool,
) -> Result<Tag, String> {
    let args = format!("name={name:?} category={category:?} transfer={is_transfer}");
    state.traced("tag", "create_tag", &args, || {
        let conn = state.conn()?;
        store::tags::create_tag(&conn, &name, &color, &category, is_transfer)
            .map_err(|e| e.to_string())
    })
}

#[tauri::command]
fn create_tag_with_id(
    state: State<AppState>,
    id: i64,
    name: String,
    color: String,
    category: String,
    is_transfer: bool,
) -> Result<Tag, String> {
    let args = format!("id={id} name={name:?} category={category:?} transfer={is_transfer}");
    state.traced("tag", "create_tag_with_id", &args, || {
        let conn = state.conn()?;
        store::tags::create_tag_with_id(&conn, id, &name, &color, &category, is_transfer)
            .map_err(|e| e.to_string())
    })
}

#[tauri::command]
fn update_tag(
    state: State<AppState>,
    id: i64,
    name: String,
    color: String,
    category: String,
    is_transfer: bool,
) -> Result<Tag, String> {
    let args = format!("id={id} name={name:?} category={category:?} transfer={is_transfer}");
    state.traced("tag", "update_tag", &args, || {
        let conn = state.conn()?;
        store::tags::update_tag(&conn, id, &name, &color, &category, is_transfer)
            .map_err(|e| e.to_string())
    })
}

#[tauri::command]
fn update_tag_with_id(
    state: State<AppState>,
    id: i64,
    new_id: i64,
    name: String,
    color: String,
    category: String,
    is_transfer: bool,
) -> Result<Tag, String> {
    let args = format!("id={id}→{new_id} name={name:?} category={category:?} transfer={is_transfer}");
    state.traced("tag", "update_tag_with_id", &args, || {
        let conn = state.conn()?;
        store::tags::update_tag_with_id(&conn, id, new_id, &name, &color, &category, is_transfer)
            .map_err(|e| e.to_string())
    })
}

#[tauri::command]
fn delete_tag(state: State<AppState>, id: i64) -> Result<(), String> {
    state.traced("tag", "delete_tag", &format!("id={id}"), || {
        let conn = state.conn()?;
        store::tags::delete_tag(&conn, id).map_err(|e| e.to_string())
    })
}

#[tauri::command]
fn most_used_tags(state: State<AppState>, limit: u32) -> Result<Vec<Tag>, String> {
    state.traced("tag", "most_used_tags", &format!("limit={limit}"), || {
        let conn = state.conn()?;
        store::tags::most_used(&conn, limit).map_err(|e| e.to_string())
    })
}

// ── dashboard + settings ───────────────────────────────────────────────────────

#[tauri::command]
fn dashboard_metrics(state: State<AppState>) -> Result<DashboardMetrics, String> {
    state.traced("dashboard", "dashboard_metrics", "", || {
        let conn = state.conn()?;
        store::dashboard::metrics(&conn).map_err(|e| e.to_string())
    })
}

#[tauri::command]
fn db_stats(state: State<AppState>) -> Result<DbStats, String> {
    state.traced("db", "db_stats", "", || {
        let conn = state.conn()?;
        store::backup::stats(&conn, &state.db_path).map_err(|e| e.to_string())
    })
}

// ── debug log ──────────────────────────────────────────────────────────────────

/// Size + entry count of the debug log, and whether logging is currently on.
/// Drives the storage-usage readout in Settings.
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
        enabled: state.debug_enabled(),
    }
}

#[tauri::command]
fn debug_logging_enabled(state: State<AppState>) -> bool {
    state.debug_enabled()
}

#[tauri::command]
fn set_debug_logging(state: State<AppState>, enabled: bool) -> Result<(), String> {
    state.set_debug_enabled(enabled)
}

/// The full debug-log text, for viewing inside the app.
#[tauri::command]
fn log_content(state: State<AppState>) -> String {
    std::fs::read_to_string(&state.log_path).unwrap_or_default()
}

fn clear_log_path(log_path: &str) -> Result<(), String> {
    StdOpenOptions::new()
        .create(true)
        .write(true)
        .truncate(true)
        .open(log_path)
        .map(|_| ())
        .map_err(|e| e.to_string())
}

#[tauri::command]
fn clear_log(state: State<AppState>) -> Result<(), String> {
    clear_log_path(&state.log_path)
}

/// Append a frontend-supplied event (a notification, error or UI action) as a
/// trace line. Newlines are flattened and the text capped so one event stays a
/// single bounded line. A no-op when debug logging is off (`record` gates it).
#[tauri::command]
fn log_event(state: State<AppState>, level: String, service: String, message: String) {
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
    state.record(level, service, &message);
}

// ── export / import ────────────────────────────────────────────────────────────

/// Make sure the chosen destination's parent directory exists before we write to
/// it — a missing directory is the usual cause of "No such file or directory"
/// (os error 2) when saving to a path the file dialog handed back.
fn ensure_parent_dir(dest: &Path) -> Result<(), String> {
    if let Some(parent) = dest.parent() {
        if !parent.as_os_str().is_empty() {
            std::fs::create_dir_all(parent).map_err(|e| e.to_string())?;
        }
    }
    Ok(())
}

fn write_export_bytes_to_path(dest: &Path, bytes: &[u8]) -> Result<(), String> {
    ensure_parent_dir(dest)?;
    std::fs::write(dest, bytes).map_err(|e| e.to_string())?;
    let written = std::fs::metadata(dest).map_err(|e| e.to_string())?.len();
    if written != bytes.len() as u64 {
        Err(format!(
            "export wrote {written} bytes, expected {}",
            bytes.len()
        ))
    } else {
        Ok(())
    }
}

fn write_export_bytes(app: Option<&AppHandle>, dest: &str, bytes: &[u8]) -> Result<(), String> {
    let path = FilePath::from_str(dest).map_err(|_| "invalid export path".to_string())?;
    match path {
        FilePath::Path(path) => write_export_bytes_to_path(&path, bytes),
        uri @ FilePath::Url(_) => {
            let app = app.ok_or_else(|| "app handle is required for URI exports".to_string())?;
            let mut options = FsOpenOptions::new();
            options.write(true).create(true).truncate(true);
            let mut file = app.fs().open(uri, options).map_err(|e| e.to_string())?;
            file.write_all(bytes).map_err(|e| e.to_string())?;
            file.flush().map_err(|e| e.to_string())?;
            let _ = file.sync_all();
            Ok(())
        }
    }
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
    Ok(())
}

fn db_snapshot_bytes(state: &AppState) -> Result<Vec<u8>, String> {
    let export_path = std::path::Path::new(&state.db_path).with_extension("export.db");
    let _ = std::fs::remove_file(&export_path);

    {
        let conn = state.conn()?;
        conn.backup(DatabaseName::Main, &export_path, None)
            .map_err(|e| e.to_string())?;
    }

    let bytes = std::fs::read(&export_path).map_err(|e| e.to_string())?;
    let _ = std::fs::remove_file(&export_path);
    if bytes.is_empty() {
        Err("database export is empty".into())
    } else {
        Ok(bytes)
    }
}

fn csv_export_data(
    conn: &Connection,
    columns: &[store::csv::CsvColumnConfig],
) -> Result<String, String> {
    let rows = store::expenses::all(conn).map_err(|e| e.to_string())?;
    store::csv::expenses_to_csv_with_columns(&rows, columns)
}

fn csv_export_bytes(
    conn: &Connection,
    columns: &[store::csv::CsvColumnConfig],
) -> Result<Vec<u8>, String> {
    let csv = csv_export_data(conn, columns)?;
    let mut bytes = Vec::with_capacity(3 + csv.len());
    bytes.extend_from_slice(b"\xEF\xBB\xBF");
    bytes.extend_from_slice(csv.as_bytes());
    if bytes.len() == 3 {
        Err("CSV export is empty".into())
    } else {
        Ok(bytes)
    }
}

fn default_csv_columns() -> Vec<store::csv::CsvColumnConfig> {
    store::csv::default_columns()
}

fn resolve_csv_import_tag_ids(all_tags: &[Tag], values: &[String]) -> Result<Vec<i64>, String> {
    let mut tag_ids = Vec::new();
    for value in values {
        let value = value.trim();
        if value.is_empty() {
            continue;
        }
        let id = if let Ok(id) = value.parse::<i64>() {
            if all_tags.iter().any(|tag| tag.id == id) {
                id
            } else {
                return Err(format!("unknown tag ID '{id}'"));
            }
        } else {
            all_tags
                .iter()
                .find(|tag| tag.name.eq_ignore_ascii_case(value))
                .map(|tag| tag.id)
                .ok_or_else(|| format!("unknown tag '{value}'"))?
        };
        if !tag_ids.contains(&id) {
            tag_ids.push(id);
        }
    }
    Ok(tag_ids)
}

fn import_csv_rows(
    conn: &Connection,
    rows: Vec<store::csv::CsvImportExpense>,
) -> Result<usize, String> {
    let all_tags = store::tags::list_tags(conn).map_err(|e| e.to_string())?;
    let mut imported = 0;
    for row in rows {
        let tag_ids = resolve_csv_import_tag_ids(&all_tags, &row.tags)?;
        let expense = NewExpense {
            amount_minor: row.amount_minor,
            notes: row.notes,
            spent_at: row.spent_at,
            tag_ids,
        };
        store::expenses::create_expense(conn, &expense).map_err(|e| e.to_string())?;
        imported += 1;
    }
    Ok(imported)
}

#[tauri::command]
fn csv_export_columns() -> Vec<store::csv::CsvColumnConfig> {
    default_csv_columns()
}

#[tauri::command]
fn export_csv_data(
    state: State<AppState>,
    columns: Option<Vec<store::csv::CsvColumnConfig>>,
) -> Result<String, String> {
    let columns = columns.unwrap_or_else(default_csv_columns);
    state.traced_detail(
        "backup",
        "export_csv_data",
        &format!("columns={}", columns.len()),
        || {
            let conn = state.conn()?;
            csv_export_data(&conn, &columns)
        },
        |csv| format!("{} chars", csv.len()),
    )
}

#[tauri::command]
fn export_csv_size(
    state: State<AppState>,
    columns: Vec<store::csv::CsvColumnConfig>,
) -> Result<usize, String> {
    state.traced_detail(
        "backup",
        "export_csv_size",
        &format!("columns={}", columns.len()),
        || {
            let conn = state.conn()?;
            Ok(csv_export_bytes(&conn, &columns)?.len())
        },
        |n| format!("{n} bytes"),
    )
}

#[tauri::command]
fn export_db_bytes(state: State<AppState>) -> Result<Vec<u8>, String> {
    state.traced_detail(
        "backup",
        "export_db_bytes",
        "",
        || db_snapshot_bytes(state.inner()),
        |bytes| format!("{} bytes", bytes.len()),
    )
}

#[tauri::command]
fn export_csv(
    app: AppHandle,
    state: State<AppState>,
    dest: String,
    columns: Option<Vec<store::csv::CsvColumnConfig>>,
) -> Result<(), String> {
    let columns = columns.unwrap_or_else(default_csv_columns);
    let args = format!("dest={:?} columns={}", base_name(&dest), columns.len());
    state.traced("backup", "export_csv", &args, || {
        let bytes = {
            let conn = state.conn()?;
            csv_export_bytes(&conn, &columns)?
        };
        write_export_bytes(Some(&app), &dest, &bytes)
    })
}

#[tauri::command]
fn import_csv_bytes(state: State<AppState>, bytes: Vec<u8>) -> Result<usize, String> {
    state.traced_detail(
        "backup",
        "import_csv_bytes",
        &format!("bytes={}", bytes.len()),
        || {
            if bytes.is_empty() {
                return Err("CSV file is empty".into());
            }
            let text = String::from_utf8(bytes).map_err(|_| "CSV must be UTF-8".to_string())?;
            let rows = store::csv::expenses_from_csv(&text)?;
            let conn = state.conn()?;
            import_csv_rows(&conn, rows)
        },
        |imported| format!("{imported} rows"),
    )
}

#[tauri::command]
fn export_db(app: AppHandle, state: State<AppState>, dest: String) -> Result<(), String> {
    state.traced("backup", "export_db", &format!("dest={:?}", base_name(&dest)), || {
        let bytes = db_snapshot_bytes(state.inner())?;
        write_export_bytes(Some(&app), &dest, &bytes)
    })
}

#[tauri::command]
fn export_log(app: AppHandle, state: State<AppState>, dest: String) -> Result<(), String> {
    // Not traced: exporting the log shouldn't append a line to the very file
    // being exported.
    let bytes = std::fs::read(&state.log_path).unwrap_or_default();
    write_export_bytes(Some(&app), &dest, &bytes)
}

#[tauri::command]
fn validate_import(state: State<AppState>, src: String) -> Result<(), String> {
    state.traced("backup", "validate_import", &format!("src={:?}", base_name(&src)), || {
        store::backup::validate_db_file(&src).map_err(|e| e.to_string())
    })
}

#[tauri::command]
fn validate_import_bytes(state: State<AppState>, bytes: Vec<u8>) -> Result<(), String> {
    state.traced("backup", "validate_import_bytes", &format!("bytes={}", bytes.len()), || {
        if bytes.is_empty() {
            return Err("backup file is empty".into());
        }

        let import_path = std::path::Path::new(&state.db_path).with_extension("validate.db");
        std::fs::write(&import_path, bytes).map_err(|e| e.to_string())?;

        let import_path = import_path.to_string_lossy().into_owned();
        let result = store::backup::validate_db_file(&import_path).map_err(|e| e.to_string());
        let _ = std::fs::remove_file(&import_path);
        result
    })
}

#[tauri::command]
fn import_db(state: State<AppState>, src: String) -> Result<(), String> {
    state.traced("backup", "import_db", &format!("src={:?}", base_name(&src)), || {
        replace_db_from_path(state.inner(), &src)
    })
}

#[tauri::command]
fn import_db_bytes(state: State<AppState>, bytes: Vec<u8>) -> Result<(), String> {
    state.traced("backup", "import_db_bytes", &format!("bytes={}", bytes.len()), || {
        if bytes.is_empty() {
            return Err("backup file is empty".into());
        }

        let import_path = std::path::Path::new(&state.db_path).with_extension("import.db");
        std::fs::write(&import_path, bytes).map_err(|e| e.to_string())?;

        let import_path = import_path.to_string_lossy().into_owned();
        let result = replace_db_from_path(state.inner(), &import_path);
        let _ = std::fs::remove_file(&import_path);
        result
    })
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
            let debug_flag_path = dir.join("akon-money.debug.on").to_string_lossy().into_owned();
            let conn = store::db::open(&db_path).expect("failed to open database");
            let debug_enabled = Path::new(&debug_flag_path).exists();
            let state = AppState {
                db_path,
                log_path,
                debug_flag_path,
                debug_enabled: AtomicBool::new(debug_enabled),
                conn: Mutex::new(conn),
            };
            state.record(
                "INFO",
                "app",
                &format!(
                    "app started (debug logging {})",
                    if debug_enabled { "on" } else { "off" }
                ),
            );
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
            debug_logging_enabled,
            set_debug_logging,
            log_content,
            clear_log,
            log_event,
            csv_export_columns,
            export_csv_data,
            export_csv_size,
            export_db_bytes,
            export_csv,
            import_csv_bytes,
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

#[cfg(test)]
mod tests {
    use super::*;
    use std::time::{SystemTime, UNIX_EPOCH};

    fn tmp(name: &str) -> std::path::PathBuf {
        let stamp = SystemTime::now()
            .duration_since(UNIX_EPOCH)
            .unwrap()
            .as_nanos();
        std::env::temp_dir().join(format!(
            "akon_money_{}_{}_{}",
            std::process::id(),
            stamp,
            name
        ))
    }

    fn mem_conn() -> Connection {
        let conn = Connection::open_in_memory().unwrap();
        conn.execute_batch("PRAGMA foreign_keys=ON;").unwrap();
        store::db::migrate(&conn).unwrap();
        conn
    }

    #[test]
    fn csv_export_data_contains_header_and_rows() {
        let conn = mem_conn();
        store::expenses::create_expense(
            &conn,
            &store::models::NewExpense {
                amount_minor: 1234,
                notes: "Lunch".into(),
                spent_at: "2026-07-07T12:00:00+08:00".into(),
                tag_ids: vec![],
            },
        )
        .unwrap();

        let columns = default_csv_columns();
        let csv = csv_export_data(&conn, &columns).unwrap();

        assert!(csv.starts_with("id,amount_display,amount_minor"));
        assert!(csv.contains("Lunch"));
        assert!(csv.len() > "id,amount_display,amount_minor\r\n".len());
    }

    #[test]
    fn csv_export_bytes_are_utf8_bom_prefixed_and_non_empty() {
        let conn = mem_conn();
        store::expenses::create_expense(
            &conn,
            &store::models::NewExpense {
                amount_minor: 1234,
                notes: "Lunch".into(),
                spent_at: "2026-07-07T12:00:00+08:00".into(),
                tag_ids: vec![],
            },
        )
        .unwrap();

        let columns = default_csv_columns();
        let bytes = csv_export_bytes(&conn, &columns).unwrap();

        assert!(bytes.starts_with(b"\xEF\xBB\xBFid,amount_display,amount_minor"));
        assert!(bytes.windows(b"Lunch".len()).any(|window| window == b"Lunch"));
        assert!(bytes.len() > 3);
    }

    #[test]
    fn csv_export_bytes_use_selected_columns_and_custom_headers() {
        let conn = mem_conn();
        store::expenses::create_expense(
            &conn,
            &store::models::NewExpense {
                amount_minor: 1234,
                notes: "Lunch".into(),
                spent_at: "2026-07-07T12:00:00+08:00".into(),
                tag_ids: vec![],
            },
        )
        .unwrap();
        let columns = vec![
            store::csv::CsvColumnConfig {
                key: store::csv::CsvColumnKey::SpentAt,
                header: "Date".into(),
                tags_as_ids: false,
                amount_minor_divided: false,
                spent_at_date_only: false,
            },
            store::csv::CsvColumnConfig {
                key: store::csv::CsvColumnKey::AmountDisplay,
                header: "Amount".into(),
                tags_as_ids: false,
                amount_minor_divided: false,
                spent_at_date_only: false,
            },
            store::csv::CsvColumnConfig {
                key: store::csv::CsvColumnKey::Notes,
                header: "Memo".into(),
                tags_as_ids: false,
                amount_minor_divided: false,
                spent_at_date_only: false,
            },
        ];

        let bytes = csv_export_bytes(&conn, &columns).unwrap();
        let csv = std::str::from_utf8(&bytes[3..]).unwrap();
        let lines: Vec<&str> = csv.lines().collect();
        let expected = format!("2026-07-07T12:00:00+08:00,{}12.34,Lunch", "\u{20B1}");

        assert_eq!(lines[0], "Date,Amount,Memo");
        assert_eq!(lines[1], expected.as_str());
    }

    #[test]
    fn import_csv_rows_accepts_required_columns_in_any_order() {
        let conn = mem_conn();
        let rows = store::csv::expenses_from_csv(
            "tags,spent_at,notes,amount_minor\r\n\"0,3\",2026/07/07,Lunch,12.34\r\n",
        )
        .unwrap();

        let imported = import_csv_rows(&conn, rows).unwrap();
        let all = store::expenses::all(&conn).unwrap();

        assert_eq!(imported, 1);
        assert_eq!(all[0].amount_minor, 1234);
        assert_eq!(all[0].spent_at, "2026-07-07");
        assert_eq!(all[0].tags.iter().map(|tag| tag.id).collect::<Vec<_>>(), vec![0, 3]);
    }

    #[test]
    fn write_export_bytes_writes_full_csv_bytes_to_regular_path() {
        let conn = mem_conn();
        store::expenses::create_expense(
            &conn,
            &store::models::NewExpense {
                amount_minor: 1234,
                notes: "Lunch".into(),
                spent_at: "2026-07-07T12:00:00+08:00".into(),
                tag_ids: vec![],
            },
        )
        .unwrap();
        let columns = default_csv_columns();
        let bytes = csv_export_bytes(&conn, &columns).unwrap();
        let dest = tmp("expenses.csv");
        let dest_str = dest.to_string_lossy().into_owned();

        write_export_bytes(None, &dest_str, &bytes).unwrap();

        assert_eq!(std::fs::read(&dest).unwrap(), bytes);
        let _ = std::fs::remove_file(dest);
    }

    #[test]
    fn db_snapshot_bytes_returns_valid_non_empty_database() {
        let db_path = tmp("snapshot.db");
        let exported_path = tmp("snapshot-exported.db");
        let log_path = tmp("snapshot.log");
        let db_path_str = db_path.to_string_lossy().into_owned();
        let log_path_str = log_path.to_string_lossy().into_owned();
        let conn = store::db::open(&db_path_str).unwrap();
        let state = AppState {
            db_path: db_path_str.clone(),
            log_path: log_path_str,
            debug_flag_path: tmp("snapshot.debug.on").to_string_lossy().into_owned(),
            debug_enabled: AtomicBool::new(false),
            conn: Mutex::new(conn),
        };

        let bytes = db_snapshot_bytes(&state).unwrap();
        std::fs::write(&exported_path, &bytes).unwrap();

        assert!(!bytes.is_empty());
        store::backup::validate_db_file(exported_path.to_str().unwrap()).unwrap();

        drop(state);
        let _ = std::fs::remove_file(db_path);
        let _ = std::fs::remove_file(exported_path);
        let _ = std::fs::remove_file(log_path);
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
    fn clear_log_path_truncates_existing_log() {
        let log_path = tmp("activity.log");
        let log_path_str = log_path.to_string_lossy().into_owned();
        std::fs::write(&log_path, "one\ntwo\n").unwrap();

        clear_log_path(&log_path_str).unwrap();

        assert_eq!(std::fs::read_to_string(&log_path).unwrap(), "");
        let _ = std::fs::remove_file(log_path);
    }

    /// An `AppState` backed by temp files, with no real DB connection (tests here
    /// only exercise the debug-log machinery, never the connection).
    fn log_state(enabled: bool) -> (AppState, std::path::PathBuf, std::path::PathBuf) {
        let log_path = tmp("debug.log");
        let flag_path = tmp("debug.on");
        let state = AppState {
            db_path: tmp("unused.db").to_string_lossy().into_owned(),
            log_path: log_path.to_string_lossy().into_owned(),
            debug_flag_path: flag_path.to_string_lossy().into_owned(),
            debug_enabled: AtomicBool::new(enabled),
            conn: Mutex::new(Connection::open_in_memory().unwrap()),
        };
        (state, log_path, flag_path)
    }

    #[test]
    fn format_log_line_is_aligned_and_untimezoned() {
        let line = format_log_line("2026-07-09 14:23:01.123", "INFO", "expense", "create_expense → ok");
        assert_eq!(
            line,
            "2026-07-09 14:23:01.123  INFO   expense    create_expense → ok"
        );
        assert!(!line.contains('+'), "no timezone offset in the stamp");
        assert!(!line.contains('Z'), "no zulu marker in the stamp");
    }

    #[test]
    fn now_stamp_has_no_timezone() {
        let stamp = now_stamp();
        // "YYYY-MM-DD HH:MM:SS.mmm" — 23 chars, no offset/Z.
        assert_eq!(stamp.len(), 23, "unexpected stamp: {stamp}");
        assert!(!stamp.contains('+') && !stamp.ends_with('Z'));
    }

    #[test]
    fn record_writes_nothing_when_disabled() {
        let (state, log_path, flag_path) = log_state(false);
        state.record("INFO", "test", "should not appear");
        assert!(
            std::fs::read_to_string(&log_path).unwrap_or_default().is_empty(),
            "disabled logging must not write"
        );
        let _ = std::fs::remove_file(log_path);
        let _ = std::fs::remove_file(flag_path);
    }

    #[test]
    fn record_appends_formatted_line_when_enabled() {
        let (state, log_path, flag_path) = log_state(true);
        state.record("WARN", "test", "hello world");
        let contents = std::fs::read_to_string(&log_path).unwrap();
        assert!(contents.contains("WARN"));
        assert!(contents.contains("test"));
        assert!(contents.trim_end().ends_with("hello world"));
        assert_eq!(contents.lines().count(), 1);
        let _ = std::fs::remove_file(log_path);
        let _ = std::fs::remove_file(flag_path);
    }

    #[test]
    fn traced_records_outcome_and_is_transparent_to_result() {
        let (state, log_path, flag_path) = log_state(true);
        let ok: Result<i32, String> = state.traced("test", "do_thing", "n=1", || Ok(42));
        assert_eq!(ok.unwrap(), 42);
        let err: Result<i32, String> = state.traced("test", "do_thing", "", || Err("boom".into()));
        assert_eq!(err.unwrap_err(), "boom");

        let contents = std::fs::read_to_string(&log_path).unwrap();
        assert!(contents.contains("do_thing n=1 → ok"));
        assert!(contents.contains("do_thing → err: boom"));
        assert!(contents.contains("ERROR"));
        let _ = std::fs::remove_file(log_path);
        let _ = std::fs::remove_file(flag_path);
    }

    #[test]
    fn set_debug_enabled_persists_and_toggles_the_marker() {
        let (state, log_path, flag_path) = log_state(false);
        assert!(!state.debug_enabled());

        state.set_debug_enabled(true).unwrap();
        assert!(state.debug_enabled());
        assert!(flag_path.exists(), "marker file created when enabled");

        state.set_debug_enabled(false).unwrap();
        assert!(!state.debug_enabled());
        assert!(!flag_path.exists(), "marker file removed when disabled");
        // Turning off is itself recorded (before the flag flips).
        assert!(std::fs::read_to_string(&log_path)
            .unwrap()
            .contains("debug logging disabled"));

        let _ = std::fs::remove_file(log_path);
        let _ = std::fs::remove_file(flag_path);
    }
}
