//! Database stats, snapshots and backup validation.

use std::fs;
use std::path::Path;

use rusqlite::backup::Progress;
use rusqlite::{Connection, OpenFlags, MAIN_DB};

use crate::constants::{INTEGRITY_CHECK_OK, USER_VERSION_PRAGMA};
use crate::db::SCHEMA_VERSION;
use crate::error::StoreError;
use crate::files::{remove_if_present, size_if_present};
use crate::models::{BackupSummary, DbStats};

const WAL_SUFFIX: &str = "-wal";

/// Size of the database file plus its WAL file, and the row counts.
pub fn stats(conn: &Connection, db_path: &str) -> Result<DbStats, StoreError> {
    let size_bytes = fs::metadata(db_path)?
        .len()
        .saturating_add(size_if_present(Path::new(&format!("{db_path}{WAL_SUFFIX}")))?);
    let expense_count: i64 = conn.query_row("SELECT COUNT(*) FROM expenses", [], |row| row.get(0))?;
    let tag_count: i64 = conn.query_row("SELECT COUNT(*) FROM tags", [], |row| row.get(0))?;
    Ok(DbStats {
        size_bytes,
        expense_count: expense_count as u64,
        tag_count: tag_count as u64,
    })
}

pub fn snapshot_to_file(conn: &Connection, dest_path: &str) -> Result<u64, StoreError> {
    remove_if_present(Path::new(dest_path))?;
    conn.backup(MAIN_DB, dest_path, None::<fn(Progress)>)?;
    Ok(fs::metadata(dest_path)?.len())
}

/// Validate an unmigrated candidate without changing it. Older supported
/// versions are accepted here and migrated on the command side before import.
pub fn validate_db_file(path: &str) -> Result<(), StoreError> {
    let conn = Connection::open_with_flags(path, OpenFlags::SQLITE_OPEN_READ_ONLY)
        .map_err(invalid_backup)?;
    let version = validate_health(&conn)?;
    if !(1..=SCHEMA_VERSION).contains(&version) {
        return Err(StoreError::Validation(format!(
            "invalid backup: unsupported schema version {version}"
        )));
    }

    for table in ["expenses", "tags", "expense_tags"] {
        let count: i64 = conn
            .query_row(
                "SELECT COUNT(*) FROM sqlite_master WHERE type='table' AND name=?1",
                [table],
                |row| row.get(0),
            )
            .map_err(invalid_backup)?;
        if count != 1 {
            return Err(StoreError::Validation(format!(
                "invalid backup: missing '{table}' table"
            )));
        }
    }
    Ok(())
}

/// Validate an unmigrated candidate and count what a restore would bring in.
pub fn inspect_db_file(path: &str) -> Result<BackupSummary, StoreError> {
    validate_db_file(path)?;
    let conn = Connection::open_with_flags(path, OpenFlags::SQLITE_OPEN_READ_ONLY)
        .map_err(invalid_backup)?;
    let count = |table: &str| -> Result<u64, StoreError> {
        let count: i64 = conn
            .query_row(&format!("SELECT COUNT(*) FROM {table}"), [], |row| row.get(0))
            .map_err(invalid_backup)?;
        Ok(count as u64)
    };
    let schema_version = conn
        .pragma_query_value(None, USER_VERSION_PRAGMA, |row| row.get(0))
        .map_err(invalid_backup)?;
    Ok(BackupSummary {
        expense_count: count("expenses")?,
        tag_count: count("tags")?,
        schema_version,
    })
}

/// Validate a candidate after migrations have brought it to the current
/// schema. Preparing these reads verifies every column used by the app, and
/// one pass over each table refuses values the app cannot read back.
pub fn validate_current_db(conn: &Connection) -> Result<(), StoreError> {
    let version = validate_health(conn)?;
    if version != SCHEMA_VERSION {
        return Err(StoreError::Validation(format!(
            "invalid backup: expected schema version {SCHEMA_VERSION}, found {version}"
        )));
    }

    for sql in [
        "SELECT id, amount_minor, currency_code, currency_exponent, notes, spent_at, created_at, updated_at FROM expenses LIMIT 0",
        "SELECT id, name, color, category, is_transfer, created_at, updated_at FROM tags LIMIT 0",
        "SELECT expense_id, tag_id FROM expense_tags LIMIT 0",
        "SELECT key, version, value, updated_at FROM app_state LIMIT 0",
        "SELECT main_amount_minor, main_currency_code, exchange_rate, rate_source, rate_date FROM expenses LIMIT 0",
        "SELECT from_code, to_code, rate_date, rate, source, fetched_at FROM exchange_rates LIMIT 0",
    ] {
        conn.prepare(sql).map_err(invalid_backup)?;
    }
    crate::read::backup_values::validate(conn)
}

fn validate_health(conn: &Connection) -> Result<i64, StoreError> {
    let mut quick_check = conn.prepare("PRAGMA quick_check").map_err(invalid_backup)?;
    let mut rows = quick_check.query([]).map_err(invalid_backup)?;
    let mut checked = false;
    while let Some(row) = rows.next().map_err(invalid_backup)? {
        checked = true;
        let result: String = row.get(0).map_err(invalid_backup)?;
        if result != INTEGRITY_CHECK_OK {
            return Err(StoreError::Validation(format!(
                "invalid backup: integrity check failed: {result}"
            )));
        }
    }
    if !checked {
        return Err(StoreError::Validation(
            "invalid backup: integrity check returned no result".into(),
        ));
    }

    let mut foreign_key_check = conn
        .prepare("PRAGMA foreign_key_check")
        .map_err(invalid_backup)?;
    let mut rows = foreign_key_check.query([]).map_err(invalid_backup)?;
    if rows.next().map_err(invalid_backup)?.is_some() {
        return Err(StoreError::Validation(
            "invalid backup: foreign key check failed".into(),
        ));
    }

    conn.pragma_query_value(None, USER_VERSION_PRAGMA, |row| row.get(0))
        .map_err(invalid_backup)
}

pub(crate) fn invalid_backup(error: rusqlite::Error) -> StoreError {
    StoreError::Validation(format!("invalid backup: {error}"))
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::test_clock::fixed_now;
    use crate::test_files::{remove_dir_if_present, remove_if_present, scratch_path};

    fn tmp(name: &str) -> std::path::PathBuf {
        scratch_path(name)
    }

    #[test]
    fn stats_and_validation_accept_a_real_db() {
        let path = tmp("ok.db");
        let path_text = path.to_str().unwrap();
        let conn = crate::db::open(path_text, fixed_now()).unwrap();
        let db_stats = stats(&conn, path_text).unwrap();
        assert!(db_stats.tag_count >= 40);
        assert!(db_stats.size_bytes > 0);
        validate_db_file(path_text).unwrap();
        drop(conn);
        remove_if_present(&path);
    }

    #[test]
    fn stats_size_counts_the_uncheckpointed_wal() {
        let path = tmp("stats-wal.db");
        let path_text = path.to_str().unwrap();
        let mut conn = crate::db::open(path_text, fixed_now()).unwrap();
        crate::write::app_state::put(&mut conn, "akon-money:income:v1", "{}", fixed_now()).unwrap();
        let wal = fs::metadata(format!("{path_text}-wal")).map(|metadata| metadata.len()).unwrap();
        assert!(wal > 0);

        let db_stats = stats(&conn, path_text).unwrap();

        assert_eq!(db_stats.size_bytes, fs::metadata(&path).unwrap().len() + wal);
        drop(conn);
        remove_if_present(&path);
        remove_if_present(format!("{path_text}-wal"));
        remove_if_present(format!("{path_text}-shm"));
    }

    #[test]
    fn snapshot_writes_a_valid_copy_including_app_state() {
        let path = tmp("snapshot-live.db");
        let dest = tmp("snapshot-copy.db");
        let mut conn = crate::db::open(path.to_str().unwrap(), fixed_now()).unwrap();
        crate::write::app_state::put(&mut conn, "akon-money:income:v1", "{}", fixed_now()).unwrap();
        remove_if_present(&dest);

        let size = snapshot_to_file(&conn, dest.to_str().unwrap()).unwrap();

        assert_eq!(size, fs::metadata(&dest).unwrap().len());
        validate_db_file(dest.to_str().unwrap()).unwrap();
        let copy = Connection::open(&dest).unwrap();
        assert_eq!(crate::read::app_state::list(&copy).unwrap().len(), 1);
        drop(conn);
        remove_if_present(&path);
        remove_if_present(&dest);
    }

    #[test]
    fn stats_count_a_missing_wal_as_zero() {
        let path = tmp("stats-no-wal.db");
        let path_text = path.to_str().unwrap();
        let conn = crate::db::open(path_text, fixed_now()).unwrap();
        conn.query_row("PRAGMA journal_mode=DELETE", [], |row| row.get::<_, String>(0)).unwrap();
        assert!(!Path::new(&format!("{path_text}{WAL_SUFFIX}")).exists());

        let db_stats = stats(&conn, path_text).unwrap();

        assert_eq!(db_stats.size_bytes, fs::metadata(&path).unwrap().len());
        drop(conn);
        remove_if_present(&path);
    }

    #[test]
    fn stats_report_a_missing_database_file_instead_of_size_zero() {
        let conn = Connection::open_in_memory().unwrap();
        crate::db::migrate(&conn, fixed_now()).unwrap();
        let missing = tmp("stats-missing.db");
        remove_if_present(&missing);

        assert!(matches!(stats(&conn, missing.to_str().unwrap()), Err(StoreError::Io(_))));
    }

    #[test]
    fn snapshot_reports_a_destination_it_cannot_replace() {
        use std::os::unix::fs::PermissionsExt;
        let live = tmp("snapshot-locked-live.db");
        let locked = tmp("snapshot-locked-dir");
        remove_dir_if_present(&locked);
        fs::create_dir_all(&locked).unwrap();
        let dest = locked.join("copy.db");
        fs::write(&dest, b"old contents").unwrap();
        fs::set_permissions(&locked, fs::Permissions::from_mode(0o555)).unwrap();
        let conn = crate::db::open(live.to_str().unwrap(), fixed_now()).unwrap();

        let result = snapshot_to_file(&conn, dest.to_str().unwrap());

        fs::set_permissions(&locked, fs::Permissions::from_mode(0o755)).unwrap();
        assert!(matches!(result, Err(StoreError::Io(ref error)) if error.kind() == std::io::ErrorKind::PermissionDenied), "{result:?}");
        drop(conn);
        remove_dir_if_present(&locked);
        remove_if_present(&live);
    }

    #[test]
    fn snapshot_replaces_an_existing_destination() {
        let path = tmp("snapshot-replace-live.db");
        let dest = tmp("snapshot-replace-copy.db");
        fs::write(&dest, b"old contents").unwrap();
        let conn = crate::db::open(path.to_str().unwrap(), fixed_now()).unwrap();

        snapshot_to_file(&conn, dest.to_str().unwrap()).unwrap();

        validate_db_file(dest.to_str().unwrap()).unwrap();
        drop(conn);
        remove_if_present(&path);
        remove_if_present(&dest);
    }

    fn fixture(name: &str) -> String {
        format!("{}/../../tests/fixtures/{name}", env!("CARGO_MANIFEST_DIR"))
    }

    #[test]
    fn inspect_counts_the_rows_of_older_backups_without_changing_them() {
        for (name, version) in [("synthetic-v5.db", 5), ("synthetic-v6.db", 6), ("synthetic-v7.db", 7)] {
            let path = fixture(name);
            let before = fs::read(&path).unwrap();
            let summary = inspect_db_file(&path).unwrap();
            assert_eq!(
                (summary.expense_count, summary.tag_count, summary.schema_version),
                (2169, 41, version),
                "{name}"
            );
            assert_eq!(fs::read(&path).unwrap(), before, "{name}");
        }
    }

    const PATCHED_SQLITE_VERSION: i32 = 3_054_000;
    const SQLITE_MAGIC: &[u8] = b"SQLite format 3\0";
    const LEGACY_SCHEMA_FORMAT: [u8; 4] = [0, 0, 0, 4];
    const UTF8_ENCODING: [u8; 4] = [0, 0, 0, 1];
    const ROLLBACK_JOURNAL_VERSION: u8 = 1;
    const WAL_VERSION: u8 = 2;

    fn header(path: &str) -> Vec<u8> {
        fs::read(path).unwrap().into_iter().take(100).collect()
    }

    fn assert_readable_by_older_sqlite(path: &str, journal_version: u8) {
        let bytes = header(path);
        assert_eq!(&bytes[..16], SQLITE_MAGIC, "{path}");
        assert_eq!((bytes[18], bytes[19]), (journal_version, journal_version), "{path}");
        assert_eq!(bytes[20], 0, "{path}");
        assert_eq!(bytes[44..48], LEGACY_SCHEMA_FORMAT, "{path}");
        assert_eq!(bytes[56..60], UTF8_ENCODING, "{path}");
    }

    #[test]
    fn the_bundled_sqlite_has_the_wal_page_size_fix() {
        assert!(rusqlite::version_number() >= PATCHED_SQLITE_VERSION, "{}", rusqlite::version());
    }

    #[test]
    fn snapshots_and_pre_migration_copies_keep_the_format_older_sqlite_reads() {
        let live = tmp("format-live.db");
        let snapshot = tmp("format-snapshot.db");
        let old = tmp("format-old-v5.db");
        fs::copy(fixture("synthetic-v5.db"), &old).unwrap();
        let conn = crate::db::open(live.to_str().unwrap(), fixed_now()).unwrap();
        snapshot_to_file(&conn, snapshot.to_str().unwrap()).unwrap();
        drop(conn);
        drop(crate::db::open(old.to_str().unwrap(), fixed_now()).unwrap());
        let pre_migration = crate::db::pre_migration_backup_path(old.to_str().unwrap(), 5);

        assert_readable_by_older_sqlite(snapshot.to_str().unwrap(), WAL_VERSION);
        assert_readable_by_older_sqlite(&pre_migration, ROLLBACK_JOURNAL_VERSION);
        for path in [live.to_str().unwrap(), snapshot.to_str().unwrap(), old.to_str().unwrap(), &pre_migration] {
            for suffix in ["", "-wal", "-shm"] {
                remove_if_present(format!("{path}{suffix}"));
            }
        }
    }

    #[test]
    fn inspect_rejects_what_validation_rejects() {
        let path = tmp("inspect-bad.txt");
        fs::write(&path, b"not sqlite").unwrap();
        assert!(matches!(inspect_db_file(path.to_str().unwrap()), Err(StoreError::Validation(_))));
        remove_if_present(&path);
    }

    #[test]
    fn validation_rejects_a_non_database() {
        let path = tmp("bad.txt");
        fs::write(&path, b"definitely not sqlite").unwrap();
        assert!(matches!(
            validate_db_file(path.to_str().unwrap()),
            Err(StoreError::Validation(_))
        ));
        remove_if_present(&path);
    }

    #[test]
    fn validation_rejects_a_future_schema_version() {
        let path = tmp("future.db");
        let conn = crate::db::open(path.to_str().unwrap(), fixed_now()).unwrap();
        conn.pragma_update(None, "user_version", SCHEMA_VERSION + 1)
            .unwrap();
        drop(conn);

        assert!(matches!(
            validate_db_file(path.to_str().unwrap()),
            Err(StoreError::Validation(message)) if message.contains("unsupported schema version")
        ));
        remove_if_present(&path);
    }

    #[test]
    fn validation_rejects_foreign_key_violations() {
        let path = tmp("bad-foreign-key.db");
        let conn = crate::db::open(path.to_str().unwrap(), fixed_now()).unwrap();
        conn.execute_batch(
            "PRAGMA foreign_keys=OFF;
             INSERT INTO expense_tags (expense_id, tag_id) VALUES (999999, 999999);",
        )
        .unwrap();
        drop(conn);

        assert!(matches!(
            validate_db_file(path.to_str().unwrap()),
            Err(StoreError::Validation(message)) if message.contains("foreign key check failed")
        ));
        remove_if_present(&path);
    }

    #[test]
    fn current_validation_rejects_a_database_without_app_state() {
        let conn = Connection::open_in_memory().unwrap();
        crate::db::migrate(&conn, fixed_now()).unwrap();
        validate_current_db(&conn).unwrap();
        conn.execute_batch("DROP TABLE app_state;").unwrap();

        assert!(matches!(
            validate_current_db(&conn),
            Err(StoreError::Validation(_))
        ));
    }

    #[test]
    fn validation_accepts_a_v5_backup_for_migration() {
        let path = tmp("v5.db");
        let conn = crate::db::open(path.to_str().unwrap(), fixed_now()).unwrap();
        conn.execute_batch("DROP TABLE app_state; PRAGMA user_version=5;")
            .unwrap();
        drop(conn);

        validate_db_file(path.to_str().unwrap()).unwrap();
        remove_if_present(&path);
    }

    #[test]
    fn current_validation_rejects_missing_columns() {
        let conn = Connection::open_in_memory().unwrap();
        conn.execute_batch(&format!(
            "CREATE TABLE expenses (id INTEGER PRIMARY KEY);
             CREATE TABLE tags (id INTEGER PRIMARY KEY);
             CREATE TABLE expense_tags (expense_id INTEGER, tag_id INTEGER);
             PRAGMA user_version={SCHEMA_VERSION};"
        ))
        .unwrap();

        assert!(matches!(
            validate_current_db(&conn),
            Err(StoreError::Validation(_))
        ));
    }
}
