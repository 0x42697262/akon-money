//! Expense queries: get one / list a page.

use store::models::{ExpenseQuery, ExpenseRecord, Page};
use tauri::State;

use crate::error::AppError;
use crate::state::AppState;

#[tauri::command]
pub fn get_expense(state: State<AppState>, id: i64) -> Result<ExpenseRecord, AppError> {
    state.log.traced(
        "expense",
        "get_expense",
        || format!("id={id}"),
        || {
            let conn = state.conn()?;
            Ok(store::read::expenses::get(&conn, id)?)
        },
    )
}

#[tauri::command]
pub fn list_expenses(
    state: State<AppState>,
    query: ExpenseQuery,
) -> Result<Page<ExpenseRecord>, AppError> {
    state.log.traced_detail(
        "expense",
        "list_expenses",
        || {
            format!(
                "page={} size={} sort={:?} search={:?} tags={:?} excl={:?}",
                query.page,
                query.page_size,
                query.sort,
                query.search,
                query.tag_ids,
                query.exclude_tag_ids
            )
        },
        || {
            let conn = state.conn()?;
            Ok(store::read::expenses::list(&conn, &query)?)
        },
        |page| format!("{}/{} rows", page.items.len(), page.total),
    )
}
