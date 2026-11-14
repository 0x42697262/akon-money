use thiserror::Error;

#[derive(Debug, Error)]
pub enum FixtureError {
    #[error("store: {0}")]
    Store(#[from] store::error::StoreError),
    #[error("sqlite: {0}")]
    Db(#[from] rusqlite::Error),
    #[error("io: {0}")]
    Io(#[from] std::io::Error),
    #[error("json: {0}")]
    Json(#[from] serde_json::Error),
}
