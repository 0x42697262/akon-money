use store::models::AppStateEntry;
use tauri::State;

use crate::error::AppError;
use crate::state::AppState;

#[tauri::command]
pub fn put_app_state(
    state: State<AppState>,
    key: String,
    value: String,
) -> Result<AppStateEntry, AppError> {
    state.log.traced(
        "DEBUG",
        "app_state",
        "put_app_state",
        || format!("key={key} value_chars={}", value.chars().count()),
        || {
            let mut conn = state.conn()?;
            Ok(store::write::app_state::put(&mut conn, &key, &value)?)
        },
    )
}
