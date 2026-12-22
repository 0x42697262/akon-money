//! Store error type. The Tauri layer converts it into its serializable
//! `AppError` at the command boundary.

use thiserror::Error;

#[derive(Debug, Error)]
pub enum StoreError {
    /// Input failed a domain rule; the message is user-facing.
    #[error("{0}")]
    Validation(String),
    /// No row matched.
    #[error("not found")]
    NotFound,
    /// Underlying SQLite error.
    #[error("database error: {0}")]
    Db(#[from] rusqlite::Error),
    /// A stored expense has a `spent_at` value that is not a readable date.
    #[error("expense {expense_id} has an unreadable date")]
    UnreadableDate { expense_id: i64 },
    /// Filesystem failure while reading or writing a backup file.
    #[error("file error: {0}")]
    Io(#[from] std::io::Error),
}
