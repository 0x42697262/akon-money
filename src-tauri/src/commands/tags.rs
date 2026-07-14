//! Tag commands: create / update / delete. One `NewTag` payload covers plain
//! and custom-id creates, in-place edits, and id renumbering.

use store::models::{NewTag, Tag};
use tauri::State;

use crate::error::AppError;
use crate::state::AppState;

#[tauri::command]
pub fn create_tag(state: State<AppState>, tag: NewTag) -> Result<Tag, AppError> {
    state.log.traced_detail(
        "INFO",
        "tag",
        "create_tag",
        || {
            format!(
                "requested_id={:?} name_chars={} category_chars={} transfer={}",
                tag.id,
                tag.name.chars().count(),
                tag.category.chars().count(),
                tag.is_transfer
            )
        },
        || {
            let mut conn = state.conn()?;
            Ok(store::write::tags::create(&mut conn, &tag)?)
        },
        |tag| format!("id={}", tag.id),
    )
}

#[tauri::command]
pub fn update_tag(state: State<AppState>, id: i64, tag: NewTag) -> Result<Tag, AppError> {
    state.log.traced_detail(
        "INFO",
        "tag",
        "update_tag",
        || {
            format!(
                "id={id} requested_id={:?} name_chars={} category_chars={} transfer={}",
                tag.id,
                tag.name.chars().count(),
                tag.category.chars().count(),
                tag.is_transfer
            )
        },
        || {
            let mut conn = state.conn()?;
            Ok(store::write::tags::update(&mut conn, id, &tag)?)
        },
        |tag| format!("id={}", tag.id),
    )
}

#[tauri::command]
pub fn delete_tag(state: State<AppState>, id: i64) -> Result<(), AppError> {
    state.log.traced(
        "INFO",
        "tag",
        "delete_tag",
        || format!("id={id}"),
        || {
            let mut conn = state.conn()?;
            Ok(store::write::tags::delete(&mut conn, id)?)
        },
    )
}
