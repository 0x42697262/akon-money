//! Shared app state: the SQLite connection behind one process-wide mutex,
//! plus the debug log.

use std::sync::{Mutex, MutexGuard};

use rusqlite::Connection;

use crate::error::AppError;
use crate::logging::DebugLog;

pub struct AppState {
    pub db_path: String,
    /// Single-user local app: every command serializes on this one connection.
    /// `import_db_bytes` swaps the connection in place behind the guard.
    pub conn: Mutex<Connection>,
    pub log: DebugLog,
}

impl AppState {
    pub fn new(db_path: String, conn: Connection, log: DebugLog) -> Self {
        Self {
            db_path,
            conn: Mutex::new(conn),
            log,
        }
    }

    pub fn conn(&self) -> Result<MutexGuard<'_, Connection>, AppError> {
        self.conn
            .lock()
            .map_err(|_| AppError::Storage("database lock poisoned".into()))
    }
}
