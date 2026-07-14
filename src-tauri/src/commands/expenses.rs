//! Expense commands: create / update / delete.

use store::models::{ExpenseRecord, NewExpense};
use tauri::State;

use crate::error::AppError;
use crate::logging::safe_timestamp;
use crate::state::AppState;

#[tauri::command]
pub fn create_expense(
    state: State<AppState>,
    expense: NewExpense,
) -> Result<ExpenseRecord, AppError> {
    state.log.traced_detail(
        "INFO",
        "expense",
        "create_expense",
        || {
            format!(
                "spent_at={} tag_count={} tag_ids={:?} notes_chars={}",
                safe_timestamp(&expense.spent_at),
                expense.tag_ids.len(),
                expense.tag_ids,
                expense.notes.chars().count()
            )
        },
        || {
            let mut conn = state.conn()?;
            Ok(store::write::expenses::create(&mut conn, &expense)?)
        },
        |record| format!("id={}", record.id),
    )
}

#[tauri::command]
pub fn update_expense(
    state: State<AppState>,
    id: i64,
    expense: NewExpense,
) -> Result<ExpenseRecord, AppError> {
    state.log.traced_detail(
        "INFO",
        "expense",
        "update_expense",
        || {
            format!(
                "id={id} spent_at={} tag_count={} tag_ids={:?} notes_chars={}",
                safe_timestamp(&expense.spent_at),
                expense.tag_ids.len(),
                expense.tag_ids,
                expense.notes.chars().count()
            )
        },
        || {
            let mut conn = state.conn()?;
            Ok(store::write::expenses::update(&mut conn, id, &expense)?)
        },
        |record| format!("id={}", record.id),
    )
}

#[tauri::command]
pub fn delete_expense(state: State<AppState>, id: i64) -> Result<(), AppError> {
    state.log.traced(
        "INFO",
        "expense",
        "delete_expense",
        || format!("id={id}"),
        || {
            let mut conn = state.conn()?;
            Ok(store::write::expenses::delete(&mut conn, id)?)
        },
    )
}
