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

#[cfg(test)]
mod tests {
    use super::*;
    use serde_json::{json, to_value};

    // The frontend's `lib/errors.ts` parses rejections as `{ kind, message? }`.
    // These tests pin that wire contract.
    #[test]
    fn serializes_as_kind_message() {
        assert_eq!(
            to_value(AppError::Validation("amount must be positive".into())).unwrap(),
            json!({ "kind": "validation", "message": "amount must be positive" })
        );
        assert_eq!(
            to_value(AppError::Storage("database error: locked".into())).unwrap(),
            json!({ "kind": "storage", "message": "database error: locked" })
        );
        assert_eq!(
            to_value(AppError::Io("permission denied".into())).unwrap(),
            json!({ "kind": "io", "message": "permission denied" })
        );
    }

    #[test]
    fn not_found_serializes_without_a_message() {
        assert_eq!(
            to_value(AppError::NotFound).unwrap(),
            json!({ "kind": "not_found" })
        );
    }

    #[test]
    fn maps_store_errors_preserving_user_facing_text() {
        let v: AppError = StoreError::Validation("tag name is required".into()).into();
        assert_eq!(v.to_string(), "tag name is required");
        assert!(matches!(v, AppError::Validation(_)));

        let nf: AppError = StoreError::NotFound.into();
        assert_eq!(nf.to_string(), "not found");
        assert!(matches!(nf, AppError::NotFound));

        // The store's Display prefix for SQLite errors is baked into the message.
        let db: AppError = StoreError::Db(rusqlite::Error::InvalidQuery).into();
        assert!(matches!(&db, AppError::Storage(m) if m.starts_with("database error: ")));
    }
}
