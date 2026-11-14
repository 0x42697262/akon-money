use std::sync::{Mutex, MutexGuard};

use rusqlite::Connection;

use crate::error::FfiError;

const POISONED_MESSAGE: &str = "database connection is unavailable after an earlier failure";

#[derive(uniffi::Object)]
pub struct Store {
    conn: Mutex<Connection>,
}

#[uniffi::export]
impl Store {
    #[uniffi::constructor]
    pub fn open(path: String) -> Result<Self, FfiError> {
        let conn = store::db::open(&path)?;
        Ok(Self { conn: Mutex::new(conn) })
    }

    pub fn schema_version(&self) -> Result<i64, FfiError> {
        let conn = self.conn()?;
        conn.pragma_query_value(None, "user_version", |row| row.get(0))
            .map_err(|error| FfiError::from(store::error::StoreError::Db(error)))
    }
}

impl Store {
    pub(crate) fn conn(&self) -> Result<MutexGuard<'_, Connection>, FfiError> {
        self.conn.lock().map_err(|_| FfiError::Storage { message: POISONED_MESSAGE.into() })
    }
}

#[cfg(test)]
mod tests {
    use crate::store_object::Store;

    #[test]
    fn opens_a_fresh_database_at_the_current_schema() {
        let path = std::env::temp_dir().join(format!("akon_ffi_{}.db", std::process::id()));
        let store = Store::open(path.to_string_lossy().into_owned()).unwrap();
        assert_eq!(store.schema_version().unwrap(), 6);
        drop(store);
        let _ = std::fs::remove_file(&path);
    }
}
