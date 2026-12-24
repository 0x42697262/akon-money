//! The saved what-ifs of `akon-money:metrics:saved-scenarios:v1`.

use rusqlite::{params, Connection, OptionalExtension};

use crate::error::{ErrorCode, StoreError};
use crate::models::SavedScenario;
use crate::scenario_json;

pub const KEY: &str = "akon-money:metrics:saved-scenarios:v1";

/// The raw stored value, `None` when the key is absent.
pub(crate) fn raw(conn: &Connection) -> Result<Option<String>, StoreError> {
    Ok(conn.query_row("SELECT value FROM app_state WHERE key = ?1", params![KEY], |row| row.get(0)).optional()?)
}

/// The saved what-ifs, empty when none were saved; `SavedScenariosUnreadable` when the stored
/// value is not exactly the old app's format.
pub fn list(conn: &Connection) -> Result<Vec<SavedScenario>, StoreError> {
    match raw(conn)? {
        None => Ok(Vec::new()),
        Some(raw) => scenario_json::decode(&raw).ok_or(StoreError::Validation(ErrorCode::SavedScenariosUnreadable)),
    }
}
