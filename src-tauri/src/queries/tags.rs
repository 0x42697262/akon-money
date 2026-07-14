//! Tag queries: full list / most used.

use store::models::Tag;
use tauri::State;

use crate::error::AppError;
use crate::state::AppState;

#[tauri::command]
pub fn list_tags(state: State<AppState>) -> Result<Vec<Tag>, AppError> {
    state.log.traced_detail(
        "DEBUG",
        "tag",
        "list_tags",
        String::new,
        || {
            let conn = state.conn()?;
            Ok(store::read::tags::list(&conn)?)
        },
        |tags| format!("{} tags", tags.len()),
    )
}

#[tauri::command]
pub fn most_used_tags(state: State<AppState>, limit: u32) -> Result<Vec<Tag>, AppError> {
    state.log.traced_detail(
        "DEBUG",
        "tag",
        "most_used_tags",
        || format!("limit={limit}"),
        || {
            let conn = state.conn()?;
            Ok(store::read::tags::most_used(&conn, limit)?)
        },
        |tags| format!("{} tags", tags.len()),
    )
}
