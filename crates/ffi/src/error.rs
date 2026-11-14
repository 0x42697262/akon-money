use store::error::StoreError;

#[derive(Debug, thiserror::Error, uniffi::Error)]
pub enum FfiError {
    #[error("{message}")]
    Validation { message: String },
    #[error("{message}")]
    NotFound { message: String },
    #[error("{message}")]
    Storage { message: String },
}

impl From<StoreError> for FfiError {
    fn from(error: StoreError) -> Self {
        let message = error.to_string();
        match error {
            StoreError::Validation(_) => FfiError::Validation { message },
            StoreError::NotFound => FfiError::NotFound { message },
            StoreError::Db(_) => FfiError::Storage { message },
        }
    }
}

#[cfg(test)]
mod tests {
    use store::error::StoreError;

    use crate::error::FfiError;

    #[test]
    fn validation_keeps_the_user_facing_text() {
        let mapped = FfiError::from(StoreError::Validation("amount must be positive".into()));
        assert!(matches!(mapped, FfiError::Validation { ref message } if message == "amount must be positive"));
    }

    #[test]
    fn not_found_and_db_errors_map_to_their_kinds() {
        assert!(matches!(FfiError::from(StoreError::NotFound), FfiError::NotFound { .. }));
        let db = StoreError::Db(rusqlite::Error::InvalidQuery);
        assert!(matches!(FfiError::from(db), FfiError::Storage { .. }));
    }
}
