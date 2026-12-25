//! The [`SqlBackend`] over `rusqlite` on a native host (the contract tests), with each role call in
//! one `BEGIN IMMEDIATE` transaction that rolls back on a storage failure.

use rusqlite::types::{Value, ValueRef};
use rusqlite::Connection;

use crate::sql::{SqlBackend, SqlStore, SqlValue};
use crate::storage::{StorageError, Stored};

/// A native SQLite connection.
pub struct Rusqlite(pub Connection);

impl Rusqlite {
    /// A private in-memory database.
    pub fn memory() -> Stored<Self> {
        Connection::open_in_memory().map(Self).map_err(|_| StorageError)
    }
}

fn to_value(value: &SqlValue) -> Value {
    match value {
        SqlValue::Null => Value::Null,
        SqlValue::Integer(number) => Value::Integer(*number),
        SqlValue::Real(number) => Value::Real(*number),
        SqlValue::Text(text) => Value::Text(text.clone()),
        SqlValue::Blob(bytes) => Value::Blob(bytes.clone()),
    }
}

fn from_ref(value: ValueRef<'_>) -> SqlValue {
    match value {
        ValueRef::Null => SqlValue::Null,
        ValueRef::Integer(number) => SqlValue::Integer(number),
        ValueRef::Real(number) => SqlValue::Real(number),
        ValueRef::Text(text) => SqlValue::Text(String::from_utf8_lossy(text).into_owned()),
        ValueRef::Blob(bytes) => SqlValue::Blob(bytes.to_vec()),
    }
}

impl SqlBackend for Rusqlite {
    fn execute(&mut self, sql: &str, params: &[SqlValue]) -> Stored<()> {
        let values: Vec<Value> = params.iter().map(to_value).collect();
        self.0.execute(sql, rusqlite::params_from_iter(values)).map(|_| ()).map_err(|_| StorageError)
    }

    fn query(&self, sql: &str, params: &[SqlValue]) -> Stored<Vec<Vec<SqlValue>>> {
        let values: Vec<Value> = params.iter().map(to_value).collect();
        let mut statement = self.0.prepare(sql).map_err(|_| StorageError)?;
        let columns = statement.column_count();
        let mut rows = statement.query(rusqlite::params_from_iter(values)).map_err(|_| StorageError)?;
        let mut found = Vec::new();
        while let Some(row) = rows.next().map_err(|_| StorageError)? {
            let mut values = Vec::with_capacity(columns);
            for column in 0..columns {
                values.push(from_ref(row.get_ref(column).map_err(|_| StorageError)?));
            }
            found.push(values);
        }
        Ok(found)
    }
}

/// Runs `call` in one transaction: committed if it returns `Ok`, rolled back otherwise.
pub fn atomic<T>(store: &mut SqlStore<Rusqlite>, call: impl FnOnce(&mut SqlStore<Rusqlite>) -> Stored<T>) -> Stored<T> {
    store.backend.0.execute_batch("BEGIN IMMEDIATE").map_err(|_| StorageError)?;
    match call(store) {
        Ok(value) => {
            store.backend.0.execute_batch("COMMIT").map_err(|_| StorageError)?;
            Ok(value)
        }
        Err(error) => {
            let _rolled_back = store.backend.0.execute_batch("ROLLBACK");
            Err(error)
        }
    }
}
