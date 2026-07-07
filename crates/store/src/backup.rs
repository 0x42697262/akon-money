//! Database stats + import validation for the Settings screen.

use std::fs;

use rusqlite::Connection;
use serde::Serialize;

use crate::error::RepoError;

#[derive(Debug, Clone, Serialize)]
pub struct DbStats {
    pub size_bytes: u64,
    pub expense_count: u64,
    pub tag_count: u64,
}

/// Size of the on-disk DB file + row counts.
pub fn stats(conn: &Connection, db_path: &str) -> Result<DbStats, RepoError> {
    let size_bytes = fs::metadata(db_path).map(|m| m.len()).unwrap_or(0);
    let expense_count: i64 = conn.query_row("SELECT COUNT(*) FROM expenses", [], |r| r.get(0))?;
    let tag_count: i64 = conn.query_row("SELECT COUNT(*) FROM tags", [], |r| r.get(0))?;
    Ok(DbStats {
        size_bytes,
        expense_count: expense_count as u64,
        tag_count: tag_count as u64,
    })
}

/// Validate a candidate SQLite file before it replaces the live DB. Rejects
/// non-SQLite files and databases missing our tables — so import never
/// silently destroys data with a bad file.
pub fn validate_db_file(path: &str) -> Result<(), RepoError> {
    let conn = Connection::open(path)?;
    for table in ["expenses", "tags", "expense_tags"] {
        let n: i64 = conn
            .query_row(
                "SELECT COUNT(*) FROM sqlite_master WHERE type='table' AND name=?1",
                [table],
                |r| r.get(0),
            )
            .map_err(|_| RepoError::Validation("not a valid akon-money database".into()))?;
        if n != 1 {
            return Err(RepoError::Validation(format!(
                "invalid backup: missing '{table}' table"
            )));
        }
    }
    Ok(())
}

#[cfg(test)]
mod tests {
    use super::*;

    fn tmp(name: &str) -> std::path::PathBuf {
        std::env::temp_dir().join(format!("akon_{}_{}", std::process::id(), name))
    }

    #[test]
    fn stats_and_validation_accept_a_real_db() {
        let path = tmp("ok.db");
        let p = path.to_str().unwrap();
        let conn = crate::db::open(p).unwrap();
        let s = stats(&conn, p).unwrap();
        assert!(s.tag_count >= 40);
        assert!(s.size_bytes > 0);
        validate_db_file(p).unwrap();
        drop(conn);
        let _ = fs::remove_file(&path);
    }

    #[test]
    fn validation_rejects_a_non_database() {
        let path = tmp("bad.txt");
        fs::write(&path, b"definitely not sqlite").unwrap();
        assert!(matches!(
            validate_db_file(path.to_str().unwrap()),
            Err(RepoError::Validation(_))
        ));
        let _ = fs::remove_file(&path);
    }
}
