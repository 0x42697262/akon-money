use std::collections::BTreeSet;
use std::time::Duration;

use chrono::{DateTime, Utc};
use rusqlite::backup::Backup;
use rusqlite::{params, Connection};

use crate::db::UUID4_SQL;
use crate::error::StoreError;
use crate::models::RestoreOutcome;
use crate::spent_at::repaired;

const BACKUP_PAGES_PER_STEP: i32 = 128;
const BACKUP_PAUSE_MILLIS: u64 = 10;
const TEXT_TYPE: &str = "text";

pub fn restore_from_file(
    live: &mut Connection,
    candidate_path: &str,
    now: DateTime<Utc>,
) -> Result<RestoreOutcome, StoreError> {
    crate::read::backup::validate_db_file(candidate_path)?;
    let mut candidate = crate::db::open_without_backup(candidate_path, now).map_err(|error| match error {
        StoreError::Db(cause) => crate::read::backup::invalid_backup(cause),
        other => other,
    })?;
    crate::read::backup::validate_current_db(&candidate)?;
    let repaired_dates = repair_dates(&mut candidate)?;
    normalize_entity_ids(&candidate)?;
    if crate::sync::account::load(live)?.is_some() {
        crate::sync::restore::restore_as_diff(live, &candidate, now)?;
        return Ok(RestoreOutcome { repaired_dates });
    }
    crate::sync::snapshot::clear_sync_tables(&candidate)?;

    let backup = Backup::new(&candidate, live)?;
    backup.run_to_completion(BACKUP_PAGES_PER_STEP, Duration::from_millis(BACKUP_PAUSE_MILLIS), None)?;
    Ok(RestoreOutcome { repaired_dates })
}

/// Every entity id in the candidate ends as lowercase hyphenated text, unique per table (§2): any
/// other text form of a UUID is rewritten; a missing, non-text or unreadable id, or one that repeats
/// another row's id once normalized, gets a fresh UUIDv4, so it counts as a new entity.
fn normalize_entity_ids(candidate: &Connection) -> Result<(), StoreError> {
    for table in ENTITY_TABLES {
        candidate.execute(&format!("UPDATE {table} SET uuid = NULL WHERE typeof(uuid) NOT IN ('text', 'null')"), [])?;
        let rows: Vec<(i64, String)> = {
            let mut statement =
                candidate.prepare(&format!("SELECT id, uuid FROM {table} WHERE uuid IS NOT NULL ORDER BY id"))?;
            let rows = statement.query_map([], |row| Ok((row.get(0)?, row.get(1)?)))?;
            rows.collect::<rusqlite::Result<_>>()?
        };
        let mut taken: BTreeSet<String> = rows
            .iter()
            .filter(|(_, text)| sync::ids::parse_canonical(text).is_some())
            .map(|(_, text)| text.clone())
            .collect();
        for (id, text) in &rows {
            if sync::ids::parse_canonical(text).is_some() {
                continue;
            }
            let normalized = sync::Uuid::try_parse(text).ok().map(|parsed| parsed.hyphenated().to_string());
            match normalized {
                Some(normalized) if taken.insert(normalized.clone()) => {
                    candidate
                        .execute(&format!("UPDATE {table} SET uuid = ?2 WHERE id = ?1"), params![id, normalized])?;
                }
                _ => {
                    candidate.execute(&format!("UPDATE {table} SET uuid = NULL WHERE id = ?1"), [id])?;
                }
            }
        }
        candidate.execute(&format!("UPDATE {table} SET uuid = {UUID4_SQL} WHERE uuid IS NULL"), [])?;
    }
    Ok(())
}

const ENTITY_TABLES: [&str; 2] = ["expenses", "tags"];

fn repair_dates(candidate: &mut Connection) -> Result<u64, StoreError> {
    let tx = candidate.transaction()?;
    let stored: Vec<(i64, String)> = {
        let mut statement = tx.prepare("SELECT id, spent_at FROM expenses WHERE typeof(spent_at) = ?1")?;
        let rows = statement.query_map([TEXT_TYPE], |row| Ok((row.get(0)?, row.get(1)?)))?;
        rows.collect::<rusqlite::Result<Vec<_>>>()?
    };
    let mut count: u64 = 0;
    for (id, spent_at) in stored {
        if let Some(fixed) = repaired(&spent_at) {
            tx.execute("UPDATE expenses SET spent_at = ?2 WHERE id = ?1", params![id, fixed])?;
            count = count.saturating_add(1);
        }
    }
    tx.commit()?;
    Ok(count)
}

#[cfg(test)]
mod tests {
    use std::path::{Path, PathBuf};

    use rusqlite::Connection;

    use crate::error::StoreError;
    use crate::test_clock::fixed_now;
    use crate::test_files::{remove_if_present, scratch_path};
    use crate::write::backup::restore_from_file;

    fn tmp(name: &str) -> PathBuf {
        scratch_path(name)
    }

    fn remove_db_files(path: &Path) {
        remove_if_present(path);
        for suffix in ["-wal", "-shm"] {
            remove_if_present(format!("{}{suffix}", path.display()));
        }
    }

    fn insert_expense(conn: &Connection, notes: &str) {
        conn.execute(
            "INSERT INTO expenses (amount_minor, currency_code, currency_exponent, notes, spent_at, created_at, updated_at)
             VALUES (100, 'PHP', 2, ?1, '2026-01-01', '2026-01-01', '2026-01-01')",
            [notes],
        )
        .unwrap();
    }

    fn notes(conn: &Connection) -> Vec<String> {
        let mut statement = conn.prepare("SELECT notes FROM expenses ORDER BY id").unwrap();
        let rows = statement.query_map([], |row| row.get(0)).unwrap();
        rows.collect::<Result<Vec<_>, _>>().unwrap()
    }

    fn live(name: &str, note: &str) -> (Connection, PathBuf) {
        let path = tmp(name);
        let conn = crate::db::open(path.to_str().unwrap(), fixed_now()).unwrap();
        insert_expense(&conn, note);
        (conn, path)
    }

    #[test]
    fn restores_a_v4_backup_after_migrating_it() {
        let (mut live, live_path) = live("live-v4.db", "live data");
        let candidate_path = tmp("candidate-v4.db");
        let candidate = crate::db::open(candidate_path.to_str().unwrap(), fixed_now()).unwrap();
        insert_expense(&candidate, "imported data");
        candidate
            .execute_batch(
                "DROP TABLE app_state; DROP TABLE exchange_rates;
                 ALTER TABLE expenses DROP COLUMN main_amount_minor; ALTER TABLE expenses DROP COLUMN main_currency_code;
                 ALTER TABLE expenses DROP COLUMN exchange_rate; ALTER TABLE expenses DROP COLUMN rate_source;
                 ALTER TABLE expenses DROP COLUMN rate_date;
                 ALTER TABLE tags DROP COLUMN is_transfer; PRAGMA user_version=4;",
            )
            .unwrap();
        drop(candidate);

        restore_from_file(&mut live, candidate_path.to_str().unwrap(), fixed_now()).unwrap();

        assert_eq!(notes(&live), ["imported data"]);
        let sibling = crate::db::pre_migration_backup_path(candidate_path.to_str().unwrap(), 4);
        assert!(!Path::new(&sibling).exists(), "a restore candidate must not leave a pre-migration copy");
        let version: i64 = live.pragma_query_value(None, "user_version", |row| row.get(0)).unwrap();
        assert_eq!(version, crate::db::SCHEMA_VERSION);
        crate::read::app_state::list(&live).unwrap();
        drop(live);
        remove_db_files(&live_path);
        remove_db_files(&candidate_path);
    }

    #[test]
    fn an_invalid_candidate_leaves_live_data_untouched() {
        let (mut live, live_path) = live("live-invalid.db", "must survive");
        let candidate_path = tmp("candidate-invalid.db");
        let candidate = Connection::open(&candidate_path).unwrap();
        candidate
            .execute_batch(
                "CREATE TABLE expenses (id INTEGER PRIMARY KEY);
                 CREATE TABLE tags (id INTEGER PRIMARY KEY);
                 CREATE TABLE expense_tags (expense_id INTEGER, tag_id INTEGER);
                 PRAGMA user_version=5;",
            )
            .unwrap();
        drop(candidate);

        assert!(matches!(
            restore_from_file(&mut live, candidate_path.to_str().unwrap(), fixed_now()),
            Err(StoreError::Validation(_))
        ));
        assert_eq!(notes(&live), ["must survive"]);
        drop(live);
        remove_db_files(&live_path);
        remove_db_files(&candidate_path);
    }

    #[test]
    fn a_failed_copy_rolls_back_live_data() {
        let (mut live, live_path) = live("live-rollback.db", "must survive");
        let candidate_path = tmp("candidate-rollback.db");
        let candidate = Connection::open(&candidate_path).unwrap();
        candidate.pragma_update(None, "page_size", 8192).unwrap();
        candidate.execute_batch("VACUUM; PRAGMA foreign_keys=ON;").unwrap();
        crate::db::migrate(&candidate, fixed_now()).unwrap();
        insert_expense(&candidate, "should not import");
        drop(candidate);

        assert!(restore_from_file(&mut live, candidate_path.to_str().unwrap(), fixed_now()).is_err());
        assert_eq!(notes(&live), ["must survive"]);
        drop(live);
        remove_db_files(&live_path);
        remove_db_files(&candidate_path);
    }

    fn fixture(name: &str) -> PathBuf {
        Path::new(env!("CARGO_MANIFEST_DIR")).join("../../tests/fixtures").join(name)
    }

    #[test]
    fn every_committed_fixture_restores() {
        for name in ["synthetic-v5.db", "synthetic-v6.db", "synthetic-v7.db"] {
            let (mut live, live_path) = live(&format!("live-{name}"), "replaced");
            let candidate_path = tmp(&format!("candidate-{name}"));
            std::fs::copy(fixture(name), &candidate_path).unwrap();

            restore_from_file(&mut live, candidate_path.to_str().unwrap(), fixed_now()).unwrap();

            let count: i64 = live.query_row("SELECT COUNT(*) FROM expenses", [], |row| row.get(0)).unwrap();
            assert_eq!(count, 2169, "{name}");
            drop(live);
            remove_db_files(&live_path);
            remove_db_files(&candidate_path);
        }
    }

    #[test]
    fn a_candidate_with_an_unreadable_value_leaves_live_data_untouched() {
        let (mut live, live_path) = live("live-bad-value.db", "must survive");
        let candidate_path = tmp("candidate-bad-value.db");
        let candidate = crate::db::open(candidate_path.to_str().unwrap(), fixed_now()).unwrap();
        insert_expense(&candidate, "should not import");
        candidate.execute("UPDATE expenses SET spent_at = CAST('someday' AS BLOB)", []).unwrap();
        drop(candidate);

        let result = restore_from_file(&mut live, candidate_path.to_str().unwrap(), fixed_now());

        assert!(
            matches!(&result, Err(StoreError::Validation(message)) if message.to_string() == "invalid backup: expense 1 has an unreadable spent_at"),
            "{result:?}"
        );
        assert_eq!(notes(&live), ["must survive"]);
        drop(live);
        remove_db_files(&live_path);
        remove_db_files(&candidate_path);
    }

    #[test]
    fn a_candidate_whose_only_problem_is_an_unreadable_spent_at_restores_with_the_text_kept() {
        let (mut live, live_path) = live("live-undated.db", "replaced");
        let candidate_path = tmp("candidate-undated.db");
        let candidate = crate::db::open(candidate_path.to_str().unwrap(), fixed_now()).unwrap();
        insert_expense(&candidate, "kept");
        candidate.execute("UPDATE expenses SET spent_at = '+12026-07-08'", []).unwrap();
        insert_expense(&candidate, "garbage");
        candidate.execute("UPDATE expenses SET spent_at = 'someday' WHERE notes = 'garbage'", []).unwrap();
        drop(candidate);

        restore_from_file(&mut live, candidate_path.to_str().unwrap(), fixed_now()).unwrap();

        let mut statement = live.prepare("SELECT spent_at FROM expenses ORDER BY id").unwrap();
        let stored: Vec<String> = statement.query_map([], |row| row.get(0)).unwrap().collect::<Result<_, _>>().unwrap();
        assert_eq!(stored, ["+12026-07-08", "someday"]);
        drop(statement);
        drop(live);
        remove_db_files(&live_path);
        remove_db_files(&candidate_path);
    }

    fn spent_ats(conn: &Connection) -> Vec<String> {
        let mut statement = conn.prepare("SELECT spent_at FROM expenses ORDER BY id").unwrap();
        let rows = statement.query_map([], |row| row.get(0)).unwrap();
        rows.collect::<Result<Vec<_>, _>>().unwrap()
    }

    #[test]
    fn restore_repairs_only_unambiguous_bare_date_years_and_counts_them() {
        let (mut live, live_path) = live("live-repair.db", "replaced");
        let candidate_path = tmp("candidate-repair.db");
        let candidate = crate::db::open(candidate_path.to_str().unwrap(), fixed_now()).unwrap();
        let stored = [
            "+02026-07-08",
            "+2026/07/08",
            "02026-07-09",
            "+0026-07-07",
            "+12026-07-08",
            "-0001-01-01",
            "2026/07/08",
            "someday",
            "2026-07-07T12:00:00+08:00",
            "9999-12-31T23:00:00-05:00",
        ];
        for spent_at in stored {
            insert_expense(&candidate, "row");
            candidate.execute("UPDATE expenses SET spent_at = ?1 WHERE id = last_insert_rowid()", [spent_at]).unwrap();
        }
        drop(candidate);

        let outcome = restore_from_file(&mut live, candidate_path.to_str().unwrap(), fixed_now()).unwrap();

        assert_eq!(outcome.repaired_dates, 4);
        assert_eq!(
            spent_ats(&live),
            [
                "2026-07-08",
                "2026-07-08",
                "2026-07-09",
                "0026-07-07",
                "+12026-07-08",
                "-0001-01-01",
                "2026/07/08",
                "someday",
                "2026-07-07T12:00:00+08:00",
                "9999-12-31T23:00:00-05:00",
            ]
        );
        drop(live);
        remove_db_files(&live_path);
        remove_db_files(&candidate_path);
    }

    #[test]
    fn the_restore_repair_writes_only_spent_at_and_keeps_the_backups_updated_at() {
        let (mut live, live_path) = live("live-repair-updated.db", "replaced");
        let candidate_path = tmp("candidate-repair-updated.db");
        let candidate = crate::db::open(candidate_path.to_str().unwrap(), fixed_now()).unwrap();
        insert_expense(&candidate, "repaired");
        candidate
            .execute("UPDATE expenses SET spent_at = '+02026-07-08', updated_at = '2026-01-02T03:04:05Z'", [])
            .unwrap();
        drop(candidate);

        let outcome = restore_from_file(&mut live, candidate_path.to_str().unwrap(), fixed_now()).unwrap();

        assert_eq!(outcome.repaired_dates, 1);
        let row: (String, String, String) = live
            .query_row("SELECT spent_at, created_at, updated_at FROM expenses", [], |row| {
                Ok((row.get(0)?, row.get(1)?, row.get(2)?))
            })
            .unwrap();
        assert_eq!(row, ("2026-07-08".into(), "2026-01-01".into(), "2026-01-02T03:04:05Z".into()));
        drop(live);
        remove_db_files(&live_path);
        remove_db_files(&candidate_path);
    }

    #[test]
    fn a_restore_with_nothing_to_repair_counts_none() {
        let (mut live, live_path) = live("live-no-repair.db", "replaced");
        let candidate_path = tmp("candidate-no-repair.db");
        std::fs::copy(fixture("synthetic-v5.db"), &candidate_path).unwrap();

        let outcome = restore_from_file(&mut live, candidate_path.to_str().unwrap(), fixed_now()).unwrap();

        assert_eq!(outcome.repaired_dates, 0);
        drop(live);
        remove_db_files(&live_path);
        remove_db_files(&candidate_path);
    }

    #[test]
    fn a_v5_candidate_with_an_unknown_currency_is_refused_after_migrating() {
        let (mut live, live_path) = live("live-v5-currency.db", "must survive");
        let candidate_path = tmp("candidate-v5-currency.db");
        std::fs::copy(fixture("synthetic-v5.db"), &candidate_path).unwrap();
        let candidate = Connection::open(&candidate_path).unwrap();
        candidate.execute("UPDATE expenses SET currency_code = 'XYZ' WHERE id = 7", []).unwrap();
        drop(candidate);

        let result = restore_from_file(&mut live, candidate_path.to_str().unwrap(), fixed_now());

        assert!(
            matches!(&result, Err(StoreError::Validation(message)) if message.to_string() == "invalid backup: expense 7 has an unknown currency_code"),
            "{result:?}"
        );
        assert_eq!(notes(&live), ["must survive"]);
        drop(live);
        remove_db_files(&live_path);
        remove_db_files(&candidate_path);
    }

    #[test]
    fn a_missing_file_is_a_validation_error() {
        let (mut live, live_path) = live("live-missing.db", "must survive");
        assert!(matches!(
            restore_from_file(&mut live, tmp("does-not-exist.db").to_str().unwrap(), fixed_now()),
            Err(StoreError::Validation(_))
        ));
        drop(live);
        remove_db_files(&live_path);
    }
}
