//! Tauri shell over the `store` crate, organized CQRS-style:
//!
//! - [`commands`] — writes (expense/tag CRUD, imports, exports, log control)
//! - [`queries`]  — reads (get/list, stats, export previews, log views)
//! - [`state`]    — the shared `AppState` (one `Mutex<Connection>` + debug log)
//! - [`error`]    — the serializable `AppError` every command returns
//! - [`logging`]  — the opt-in debug-log tracer wrapping each command

mod commands;
mod error;
mod logging;
mod queries;
mod state;

use tauri::Manager;

use crate::logging::DebugLog;
use crate::state::AppState;

#[cfg_attr(mobile, tauri::mobile_entry_point)]
pub fn run() {
    tauri::Builder::default()
        .plugin(tauri_plugin_fs::init())
        .plugin(tauri_plugin_dialog::init())
        .setup(|app| {
            let dir = app.path().app_data_dir().expect("no app data dir");
            std::fs::create_dir_all(&dir).ok();
            let db_path = dir.join("akon-money.db").to_string_lossy().into_owned();
            let log_path = dir.join("akon-money.log").to_string_lossy().into_owned();
            let flag_path = dir.join("akon-money.debug.on").to_string_lossy().into_owned();
            let log = DebugLog::new(log_path, flag_path);
            let conn = log
                .traced(
                    "INFO",
                    "db",
                    "open_database",
                    || "file=akon-money.db migrate=true".into(),
                    || Ok(store::db::open(&db_path)?),
                )
                .expect("failed to open database");
            log.record(
                "INFO",
                "app",
                &format!(
                    "app_started debug_logging={}",
                    log.enabled()
                ),
            );
            app.manage(AppState::new(db_path, conn, log));
            Ok(())
        })
        .invoke_handler(tauri::generate_handler![
            commands::expenses::create_expense,
            commands::expenses::update_expense,
            commands::expenses::delete_expense,
            commands::tags::create_tag,
            commands::tags::update_tag,
            commands::tags::delete_tag,
            commands::app_state::put_app_state,
            commands::backup::import_csv_bytes,
            commands::backup::import_db_bytes,
            commands::backup::export_csv,
            commands::backup::export_db,
            commands::log::set_debug_logging,
            commands::log::clear_log,
            commands::log::log_event,
            commands::log::export_log,
            queries::expenses::get_expense,
            queries::expenses::list_expenses,
            queries::tags::list_tags,
            queries::tags::most_used_tags,
            queries::app_state::list_app_state,
            queries::backup::db_stats,
            queries::backup::csv_export_columns,
            queries::backup::export_csv_size,
            queries::backup::validate_import_bytes,
            queries::log::log_info,
            queries::log::log_content,
        ])
        .run(tauri::generate_context!())
        .expect("error while running tauri application");
}
