use rusqlite::{params, Connection, OptionalExtension};

use crate::error::StoreError;
use crate::models::AppStateEntry;

pub fn list(conn: &Connection) -> Result<Vec<AppStateEntry>, StoreError> {
    let mut stmt =
        conn.prepare("SELECT key, version, value, updated_at FROM app_state ORDER BY key")?;
    let rows = stmt.query_map([], row_to_entry)?;
    Ok(rows.collect::<rusqlite::Result<Vec<_>>>()?)
}

pub fn get(conn: &Connection, key: &str) -> Result<AppStateEntry, StoreError> {
    conn.query_row(
        "SELECT key, version, value, updated_at FROM app_state WHERE key = ?1",
        params![key],
        row_to_entry,
    )
    .optional()?
    .ok_or(StoreError::NotFound)
}

fn row_to_entry(row: &rusqlite::Row) -> rusqlite::Result<AppStateEntry> {
    Ok(AppStateEntry {
        key: row.get(0)?,
        version: row.get(1)?,
        value: row.get(2)?,
        updated_at: row.get(3)?,
    })
}

#[cfg(test)]
mod tests {
    use crate::test_clock::fixed_now;
    use super::*;
    use crate::write;

    fn mem() -> Connection {
        let conn = Connection::open_in_memory().unwrap();
        conn.execute_batch("PRAGMA foreign_keys=ON;").unwrap();
        crate::db::migrate(&conn, fixed_now()).unwrap();
        conn
    }

    #[test]
    fn list_is_empty_on_a_fresh_database() {
        assert!(list(&mem()).unwrap().is_empty());
    }

    #[test]
    fn list_orders_by_key() {
        let mut conn = mem();
        write::app_state::put(&mut conn, "akon-money:income:v1", "{}", fixed_now()).unwrap();
        write::app_state::put(&mut conn, "akon-money.categories", "[]", fixed_now()).unwrap();

        let keys: Vec<String> = list(&conn).unwrap().into_iter().map(|entry| entry.key).collect();
        assert_eq!(keys, ["akon-money.categories", "akon-money:income:v1"]);
    }

    #[test]
    fn get_reports_a_missing_key_as_not_found() {
        assert!(matches!(get(&mem(), "akon-money:nope"), Err(StoreError::NotFound)));
    }
}
