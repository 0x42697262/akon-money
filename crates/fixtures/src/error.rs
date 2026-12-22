use thiserror::Error;

#[derive(Debug, Error)]
pub enum FixtureError {
    #[error("store: {0}")]
    Store(#[from] store::error::StoreError),
    #[error("sqlite: {0}")]
    Db(#[from] rusqlite::Error),
    #[error("io: {0}")]
    Io(#[from] std::io::Error),
    #[error("time: {0}")]
    Time(#[from] chrono::ParseError),
    #[error("invalid fixture day: {0:?}")]
    InvalidDay(crate::constants::Day),
    #[error("invalid fixture zone: {0}")]
    InvalidZone(&'static str),
    #[error("json: {0}")]
    Json(#[from] serde_json::Error),
}
