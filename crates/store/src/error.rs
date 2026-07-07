//! Repository error type. Converts to a plain string at the Tauri boundary.

use std::fmt;

#[derive(Debug)]
pub enum RepoError {
    /// Input failed a domain rule (reused from `ledger_core::Expense`).
    Validation(String),
    /// No row matched.
    NotFound,
    /// Underlying SQLite error.
    Db(rusqlite::Error),
}

impl fmt::Display for RepoError {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        match self {
            RepoError::Validation(m) => write!(f, "{m}"),
            RepoError::NotFound => write!(f, "not found"),
            RepoError::Db(e) => write!(f, "database error: {e}"),
        }
    }
}

impl std::error::Error for RepoError {}

impl From<rusqlite::Error> for RepoError {
    fn from(e: rusqlite::Error) -> Self {
        RepoError::Db(e)
    }
}
