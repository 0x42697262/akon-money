//! Expense commands: create / update / delete.

use store::models::{ExpenseRecord, NewExpense};
use tauri::State;

use crate::error::AppError;
use crate::state::AppState;

#[tauri::command]
pub fn create_expense(
    state: State<AppState>,
    expense: NewExpense,
) -> Result<ExpenseRecord, AppError> {
    state.log.traced(
        "expense",
        "create_expense",
        || {
            format!(
                "amount={} tags={:?} notes_len={}",
                expense.amount_minor,
                expense.tag_ids,
                expense.notes.len()
            )
        },
        || {
            let mut conn = state.conn()?;
            Ok(store::write::expenses::create(&mut conn, &expense)?)
        },
    )
}

#[tauri::command]
pub fn update_expense(
    state: State<AppState>,
    id: i64,
    expense: NewExpense,
) -> Result<ExpenseRecord, AppError> {
    state.log.traced(
        "expense",
        "update_expense",
        || format!("id={id} amount={} tags={:?}", expense.amount_minor, expense.tag_ids),
        || {
            let mut conn = state.conn()?;
            Ok(store::write::expenses::update(&mut conn, id, &expense)?)
        },
    )
}

#[tauri::command]
pub fn delete_expense(state: State<AppState>, id: i64) -> Result<(), AppError> {
    state.log.traced(
        "expense",
        "delete_expense",
        || format!("id={id}"),
        || {
            let mut conn = state.conn()?;
            Ok(store::write::expenses::delete(&mut conn, id)?)
        },
    )
}
