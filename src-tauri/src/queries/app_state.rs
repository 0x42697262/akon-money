use store::models::AppStateEntry;
use tauri::State;

use crate::error::AppError;
use crate::state::AppState;

#[tauri::command]
pub fn list_app_state(state: State<AppState>) -> Result<Vec<AppStateEntry>, AppError> {
    state.log.traced_detail(
        "DEBUG",
        "app_state",
        "list_app_state",
        String::new,
        || {
            let conn = state.conn()?;
            Ok(store::read::app_state::list(&conn)?)
        },
        |entries| format!("{} keys", entries.len()),
    )
}
