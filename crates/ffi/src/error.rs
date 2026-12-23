use store::error::StoreError;

#[derive(Debug, thiserror::Error, uniffi::Error)]
pub enum FfiError {
    #[error("{detail}")]
    Validation { detail: String },
    #[error("{detail}")]
    NotFound { detail: String },
    #[error("{detail}")]
    Storage { detail: String },
}

impl From<StoreError> for FfiError {
    fn from(error: StoreError) -> Self {
        let message = error.to_string();
        match error {
            StoreError::Validation(_) => FfiError::Validation { detail: message },
            StoreError::NotFound => FfiError::NotFound { detail: message },
            StoreError::Db(_) | StoreError::Io(_) | StoreError::UnreadableDate { .. } => FfiError::Storage { detail: message },
        }
    }
}

#[cfg(test)]
mod tests {
    use store::error::StoreError;

    use crate::error::FfiError;

    #[test]
    fn validation_keeps_the_user_facing_text() {
        let mapped = FfiError::from(StoreError::Validation(store::error::ErrorCode::AmountNotPositive));
        assert!(matches!(mapped, FfiError::Validation { ref detail } if detail == "amount must be positive"));
    }

    #[test]
    fn not_found_and_db_errors_map_to_their_kinds() {
        assert!(matches!(FfiError::from(StoreError::NotFound), FfiError::NotFound { .. }));
        let db = StoreError::Db(rusqlite::Error::InvalidQuery);
        assert!(matches!(FfiError::from(db), FfiError::Storage { .. }));
        let unreadable = FfiError::from(StoreError::UnreadableDate { expense_id: 7 });
        assert!(matches!(unreadable, FfiError::Storage { ref detail } if detail == "expense 7 has an unreadable date"));
    }
}
