//! The structured error every command returns. Serialized across the Tauri
//! boundary as `{ kind, message? }` so the frontend can branch on `kind`
//! instead of parsing strings.

use std::fmt;

use serde::Serialize;
use store::error::StoreError;

#[derive(Debug, Serialize)]
#[serde(tag = "kind", content = "message", rename_all = "snake_case")]
pub enum AppError {
    /// Input failed a domain rule; the message is user-facing.
    Validation(String),
    /// No row matched.
    NotFound,
    /// Database-level failure (SQLite error, poisoned lock).
    Storage(String),
    /// Filesystem failure during export/import.
    Io(String),
}

impl fmt::Display for AppError {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        match self {
            AppError::Validation(m) | AppError::Storage(m) | AppError::Io(m) => write!(f, "{m}"),
            AppError::NotFound => write!(f, "not found"),
        }
    }
}

impl From<StoreError> for AppError {
    fn from(e: StoreError) -> Self {
        match e {
            StoreError::Validation(m) => AppError::Validation(m),
            StoreError::NotFound => AppError::NotFound,
            // Keep the store's Display prefix so logs and toasts stay familiar.
            StoreError::Db(e) => AppError::Storage(format!("database error: {e}")),
        }
    }
}

impl From<std::io::Error> for AppError {
    fn from(e: std::io::Error) -> Self {
        AppError::Io(e.to_string())
    }
}
