use std::fs;
use std::path::{Path, PathBuf};

use fixtures::constants::{
    APP_STATE_ROWS, EXPENSES_FILE, TAGS_FILE, V5_DB_FILE, V5_SCHEMA_VERSION, V6_DB_FILE,
    V6_SCHEMA_VERSION,
};
use fixtures::output::{default_dir, expenses_json, write_all};
use rusqlite::{Connection, OpenFlags};

fn committed(name: &str) -> PathBuf {
    default_dir().join(name)
}

fn scratch_dir(name: &str) -> PathBuf {
    let dir = std::env::temp_dir().join(format!("akon_fixtures_{}_{name}", std::process::id()));
    let _ = fs::remove_dir_all(&dir);
    fs::create_dir_all(&dir).unwrap();
    dir
}

fn read_only(path: &Path) -> Connection {
    Connection::open_with_flags(path, OpenFlags::SQLITE_OPEN_READ_ONLY).unwrap()
}

fn user_version(conn: &Connection) -> i64 {
    conn.pragma_query_value(None, "user_version", |row| row.get(0)).unwrap()
}

fn count(conn: &Connection, sql: &str) -> i64 {
    conn.query_row(sql, [], |row| row.get(0)).unwrap()
}

#[test]
fn regenerating_reproduces_the_committed_json_byte_for_byte() {
    let dir = scratch_dir("regen");
    let summary = write_all(&dir).unwrap();

    for name in [EXPENSES_FILE, TAGS_FILE] {
        let fresh = fs::read_to_string(dir.join(name)).unwrap();
        let saved = fs::read_to_string(committed(name)).unwrap();
        assert!(fresh == saved, "{name} differs from the committed copy; run `cargo run -p fixtures`");
    }
    assert!(summary.expenses > 0);
    assert_eq!(summary.app_state, APP_STATE_ROWS.len());
    let _ = fs::remove_dir_all(&dir);
}

#[test]
fn committed_v6_matches_the_json_and_carries_app_state() {
    let path = committed(V6_DB_FILE);
    store::read::backup::validate_db_file(path.to_str().unwrap()).unwrap();
    let conn = read_only(&path);

    assert_eq!(user_version(&conn), V6_SCHEMA_VERSION);
    assert_eq!(expenses_json(&conn).unwrap(), fs::read_to_string(committed(EXPENSES_FILE)).unwrap());
    let rows = store::read::app_state::list(&conn).unwrap();
    assert_eq!(rows.len(), APP_STATE_ROWS.len());
    for (key, value) in APP_STATE_ROWS {
        assert!(rows.iter().any(|row| row.key == *key && row.value == *value), "missing {key}");
    }
}

#[test]
fn committed_v5_has_the_same_expenses_and_no_app_state() {
    let path = committed(V5_DB_FILE);
    store::read::backup::validate_db_file(path.to_str().unwrap()).unwrap();
    let conn = read_only(&path);

    assert_eq!(user_version(&conn), V5_SCHEMA_VERSION);
    assert_eq!(count(&conn, "SELECT COUNT(*) FROM sqlite_master WHERE name = 'app_state'"), 0);
    assert_eq!(expenses_json(&conn).unwrap(), fs::read_to_string(committed(EXPENSES_FILE)).unwrap());
}

#[test]
fn committed_v5_upgrades_to_v6_with_an_empty_app_state() {
    let dir = scratch_dir("upgrade");
    let copy = dir.join(V5_DB_FILE);
    fs::copy(committed(V5_DB_FILE), &copy).unwrap();

    let conn = store::db::open(copy.to_str().unwrap()).unwrap();

    assert_eq!(user_version(&conn), V6_SCHEMA_VERSION);
    assert!(store::read::app_state::list(&conn).unwrap().is_empty());
    drop(conn);
    let _ = fs::remove_dir_all(&dir);
}

#[test]
fn dataset_covers_the_shapes_the_engines_must_handle() {
    let conn = read_only(&committed(V6_DB_FILE));
    let checks = [
        ("utc_z_timestamps", "SELECT COUNT(*) FROM expenses WHERE spent_at LIKE '%Z'"),
        ("offset_timestamps", "SELECT COUNT(*) FROM expenses WHERE spent_at LIKE '%+08:00'"),
        ("bare_dates", "SELECT COUNT(*) FROM expenses WHERE length(spent_at) = 10"),
        (
            "utc_day_differs_from_local_day",
            "SELECT COUNT(*) FROM expenses WHERE spent_at LIKE '%Z' AND substr(spent_at, 12, 2) >= '16'",
        ),
        ("centavo_amounts", "SELECT COUNT(*) FROM expenses WHERE amount_minor % 100 <> 0"),
        (
            "untagged",
            "SELECT COUNT(*) FROM expenses WHERE id NOT IN (SELECT expense_id FROM expense_tags)",
        ),
        (
            "multi_tag",
            "SELECT COUNT(*) FROM (SELECT expense_id FROM expense_tags GROUP BY expense_id HAVING COUNT(*) > 1)",
        ),
        (
            "transfer_tagged",
            "SELECT COUNT(*) FROM expense_tags et JOIN tags t ON t.id = et.tag_id WHERE t.is_transfer = 1",
        ),
        (
            "transfer_mixed_with_spending",
            "SELECT COUNT(*) FROM (SELECT et.expense_id FROM expense_tags et JOIN tags t ON t.id = et.tag_id
              GROUP BY et.expense_id HAVING SUM(t.is_transfer) > 0 AND SUM(t.is_transfer) < COUNT(*))",
        ),
        ("custom_tag_in_use", "SELECT COUNT(*) FROM expense_tags WHERE tag_id > 101"),
    ];
    for (name, sql) in checks {
        assert!(count(&conn, sql) > 0, "dataset lacks {name}");
    }
    let months = count(
        &conn,
        "SELECT COUNT(DISTINCT strftime('%Y-%m', spent_at, '+8 hours')) FROM expenses",
    );
    assert!(months >= 24, "only {months} months of history");
}
