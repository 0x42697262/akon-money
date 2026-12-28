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
        execute(&self.0, sql, params)
    }

    fn query(&self, sql: &str, params: &[SqlValue]) -> Stored<Vec<Vec<SqlValue>>> {
        query(&self.0, sql, params)
    }
}

/// A borrowed connection: a host that keeps every role in one database (the self-hosted server)
/// opens each role call's store over the one connection it holds.
impl SqlBackend for &Connection {
    fn execute(&mut self, sql: &str, params: &[SqlValue]) -> Stored<()> {
        execute(self, sql, params)
    }

    fn query(&self, sql: &str, params: &[SqlValue]) -> Stored<Vec<Vec<SqlValue>>> {
        query(self, sql, params)
    }
}

fn execute(connection: &Connection, sql: &str, params: &[SqlValue]) -> Stored<()> {
    let values: Vec<Value> = params.iter().map(to_value).collect();
    connection.execute(sql, rusqlite::params_from_iter(values)).map(|_| ()).map_err(|_| StorageError)
}

fn query(connection: &Connection, sql: &str, params: &[SqlValue]) -> Stored<Vec<Vec<SqlValue>>> {
    let values: Vec<Value> = params.iter().map(to_value).collect();
    let mut statement = connection.prepare(sql).map_err(|_| StorageError)?;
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

/// Runs `call` in one transaction: committed if it returns `Ok`, rolled back otherwise.
pub fn atomic<T>(store: &mut SqlStore<Rusqlite>, call: impl FnOnce(&mut SqlStore<Rusqlite>) -> Stored<T>) -> Stored<T> {
    store.backend.0.execute_batch("BEGIN IMMEDIATE").map_err(|_| StorageError)?;
    let result = call(store);
    finish(&store.backend.0, result)
}

/// Runs `call` in one `BEGIN IMMEDIATE` transaction on `connection`: committed if it returns `Ok`,
/// rolled back otherwise (a host holding one connection for every role).
pub fn transaction<T>(connection: &Connection, call: impl FnOnce() -> Stored<T>) -> Stored<T> {
    connection.execute_batch("BEGIN IMMEDIATE").map_err(|_| StorageError)?;
    finish(connection, call())
}

fn finish<T>(connection: &Connection, result: Stored<T>) -> Stored<T> {
    match result {
        Ok(value) => match connection.execute_batch("COMMIT") {
            Ok(()) => Ok(value),
            Err(_) => {
                if !connection.is_autocommit() {
                    let _rolled_back = connection.execute_batch("ROLLBACK");
                }
                Err(StorageError)
            }
        },
        Err(error) => {
            let _rolled_back = connection.execute_batch("ROLLBACK");
            Err(error)
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn count(connection: &Connection) -> i64 {
        connection.query_row("SELECT COUNT(*) FROM item", [], |row| row.get(0)).unwrap()
    }

    fn connection() -> Connection {
        let connection = Connection::open_in_memory().unwrap();
        connection
            .execute_batch(
                "PRAGMA foreign_keys = ON;
                 CREATE TABLE parent (id INTEGER PRIMARY KEY);
                 CREATE TABLE item (id INTEGER PRIMARY KEY,
                   parent INTEGER REFERENCES parent (id) DEFERRABLE INITIALLY DEFERRED);",
            )
            .unwrap();
        connection
    }

    #[test]
    fn a_call_that_fails_partway_leaves_none_of_its_writes_on_the_shared_connection() {
        let connection = connection();
        let failed: Stored<()> = transaction(&connection, || {
            execute(&connection, "INSERT INTO item (id) VALUES (1)", &[])?;
            Err(StorageError)
        });
        assert_eq!(failed, Err(StorageError));
        assert_eq!(count(&connection), 0);
        assert!(connection.is_autocommit());
        transaction(&connection, || execute(&connection, "INSERT INTO item (id) VALUES (2)", &[])).unwrap();
        assert_eq!(count(&connection), 1);
    }

    #[test]
    fn a_commit_that_fails_is_rolled_back_so_the_next_call_can_begin() {
        let connection = connection();
        let failed = transaction(&connection, || execute(&connection, "INSERT INTO item VALUES (1, 99)", &[]));
        assert_eq!(failed, Err(StorageError));
        assert!(connection.is_autocommit(), "the failed commit left its transaction open");
        assert_eq!(count(&connection), 0);
        transaction(&connection, || execute(&connection, "INSERT INTO item (id) VALUES (2)", &[])).unwrap();
        assert_eq!(count(&connection), 1);
    }
}
