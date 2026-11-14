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
    /// Filesystem failure while reading or writing a backup file.
    #[error("file error: {0}")]
    Io(#[from] std::io::Error),
}
