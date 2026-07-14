//! Expense queries: get one / list a page.

use store::models::{ExpenseQuery, ExpenseRecord, Page};
use tauri::State;

use crate::error::AppError;
use crate::logging::safe_date;
use crate::state::AppState;

#[tauri::command]
pub fn get_expense(state: State<AppState>, id: i64) -> Result<ExpenseRecord, AppError> {
    state.log.traced(
        "DEBUG",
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
        "DEBUG",
        "expense",
        "list_expenses",
        || {
            format!(
                "page={} size={} sort={:?} search_present={} search_chars={} from={} to={} tags={:?} excl={:?}",
                query.page,
                query.page_size,
                query.sort,
                query.search.as_ref().is_some_and(|s| !s.is_empty()),
                query.search.as_deref().map(|s| s.chars().count()).unwrap_or(0),
                safe_date(query.from.as_deref()),
                safe_date(query.to.as_deref()),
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
