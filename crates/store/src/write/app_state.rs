use chrono::{DateTime, Utc};
use rusqlite::{params, Connection};

use crate::error::{ErrorCode, StoreError};
use crate::models::{AppStateEntry, APP_STATE_ROW_VERSION};
use crate::read;

pub fn put(conn: &mut Connection, key: &str, value: &str, now: DateTime<Utc>) -> Result<AppStateEntry, StoreError> {
    let tx = conn.transaction()?;
    let entry = put_in(&tx, key, value, now)?;
    crate::sync::capture::flush(&tx, now)?;
    tx.commit()?;
    Ok(entry)
}

/// Deletes the setting `key` (a key no screen reads any more, removed before sign-up so the
/// sign-up is not blocked by a value too large to sync, §8). Missing keys are not an error.
pub fn remove(conn: &mut Connection, key: &str, now: DateTime<Utc>) -> Result<(), StoreError> {
    let tx = conn.transaction()?;
    tx.execute("DELETE FROM app_state WHERE key = ?1", params![key])?;
    crate::sync::capture::flush(&tx, now)?;
    tx.commit()?;
    Ok(())
}

pub(crate) fn put_in(
    conn: &Connection,
    key: &str,
    value: &str,
    now: DateTime<Utc>,
) -> Result<AppStateEntry, StoreError> {
    if key.trim().is_empty() {
        return Err(StoreError::Validation(ErrorCode::AppStateKeyBlank));
    }
    let now = now.to_rfc3339();
    conn.execute(
        "INSERT INTO app_state (key, version, value, updated_at) VALUES (?1, ?2, ?3, ?4)
         ON CONFLICT(key) DO UPDATE SET version = excluded.version, value = excluded.value, updated_at = excluded.updated_at",
        params![key, APP_STATE_ROW_VERSION, value, now],
    )?;
    read::app_state::get(conn, key)
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::test_clock::{fixed_now, FIXED_NOW};

    fn mem() -> Connection {
        let conn = Connection::open_in_memory().unwrap();
        conn.execute_batch("PRAGMA foreign_keys=ON;").unwrap();
        crate::db::migrate(&conn, fixed_now()).unwrap();
        conn
    }

    #[test]
    fn put_stores_the_exact_value_with_the_row_version() {
        let mut conn = mem();
        let entry = put(&mut conn, "akon-money:income:v1", r#"{"before":"","now":"52000"}"#, fixed_now()).unwrap();

        assert_eq!(entry.key, "akon-money:income:v1");
        assert_eq!(entry.value, r#"{"before":"","now":"52000"}"#);
        assert_eq!(entry.version, APP_STATE_ROW_VERSION);
        assert!(!entry.updated_at.is_empty());
    }

    #[test]
    fn put_stamps_the_clock_it_is_given() {
        let mut conn = mem();
        let later = fixed_now() + chrono::Duration::hours(1);
        assert_eq!(put(&mut conn, "akon-money:income:v1", "{}", fixed_now()).unwrap().updated_at, FIXED_NOW);
        assert_eq!(put(&mut conn, "akon-money:income:v1", "[]", later).unwrap().updated_at, later.to_rfc3339());
    }

    #[test]
    fn put_replaces_an_existing_key() {
        let mut conn = mem();
        put(&mut conn, "akon-money.showTransactionIds", "0", fixed_now()).unwrap();
        put(&mut conn, "akon-money.showTransactionIds", "1", fixed_now()).unwrap();

        let all = read::app_state::list(&conn).unwrap();
        assert_eq!(all.len(), 1);
        assert_eq!(all[0].value, "1");
    }

    #[test]
    fn put_keeps_raw_non_json_strings_and_empty_values() {
        let mut conn = mem();
        put(&mut conn, "akon-money:metrics:projection-method:v1", "trailing", fixed_now()).unwrap();
        put(&mut conn, "akon-money:empty", "", fixed_now()).unwrap();

        assert_eq!(read::app_state::get(&conn, "akon-money:metrics:projection-method:v1").unwrap().value, "trailing");
        assert_eq!(read::app_state::get(&conn, "akon-money:empty").unwrap().value, "");
    }

    #[test]
    fn put_rejects_a_blank_key() {
        let mut conn = mem();
        assert!(matches!(put(&mut conn, "  ", "1", fixed_now()), Err(StoreError::Validation(_))));
        assert!(read::app_state::list(&conn).unwrap().is_empty());
    }
}
