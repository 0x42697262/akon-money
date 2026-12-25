#![allow(clippy::unwrap_used, clippy::expect_used)]

use std::fs;
use std::io::ErrorKind;
use std::path::{Path, PathBuf};

use fixtures::constants::{
    APP_STATE_ROWS, CURRENT_DB_FILE, CURRENT_SCHEMA_VERSION, EXPENSES_FILE, TAGS_FILE, V5_DB_FILE, V5_SCHEMA_VERSION,
    V6_DB_FILE, V6_SCHEMA_VERSION, V7_DB_FILE, V7_SCHEMA_VERSION,
};
use fixtures::output::{canonical_dump, default_dir, expenses_json, write_all};
use rusqlite::{Connection, OpenFlags};

fn remove_dir_if_present(dir: &Path) {
    match fs::remove_dir_all(dir) {
        Err(error) if error.kind() == ErrorKind::NotFound => {}
        other => other.unwrap(),
    }
}

fn committed(name: &str) -> PathBuf {
    default_dir().join(name)
}

fn scratch_dir(name: &str) -> PathBuf {
    let dir = std::env::temp_dir().join(format!("akon_fixtures_{}_{name}", std::process::id()));
    remove_dir_if_present(&dir);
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
    remove_dir_if_present(&dir);
}

#[test]
fn committed_current_db_matches_the_json_and_carries_app_state() {
    let path = committed(CURRENT_DB_FILE);
    store::read::backup::validate_db_file(path.to_str().unwrap()).unwrap();
    let conn = read_only(&path);

    assert_eq!(user_version(&conn), CURRENT_SCHEMA_VERSION);
    assert_eq!(expenses_json(&conn).unwrap(), fs::read_to_string(committed(EXPENSES_FILE)).unwrap());
    let rows = store::read::app_state::list(&conn).unwrap();
    assert_eq!(rows.len(), APP_STATE_ROWS.len());
    for (key, value) in APP_STATE_ROWS {
        assert!(rows.iter().any(|row| row.key == *key && row.value == *value), "missing {key}");
    }
}

fn upgraded(name: &str, file: &str) -> (Connection, PathBuf) {
    let dir = scratch_dir(name);
    let copy = dir.join(file);
    fs::copy(committed(file), &copy).unwrap();
    (store::db::open(copy.to_str().unwrap(), fixtures::dataset::fixed_now().unwrap()).unwrap(), dir)
}

#[test]
fn committed_old_versions_have_their_shape() {
    let v6 = read_only(&committed(V6_DB_FILE));
    assert_eq!(user_version(&v6), V6_SCHEMA_VERSION);
    assert_eq!(count(&v6, "SELECT COUNT(*) FROM sqlite_master WHERE name = 'exchange_rates'"), 0);
    let v5 = read_only(&committed(V5_DB_FILE));
    assert_eq!(user_version(&v5), V5_SCHEMA_VERSION);
    assert_eq!(count(&v5, "SELECT COUNT(*) FROM sqlite_master WHERE name = 'app_state'"), 0);
    for file in [V6_DB_FILE, V5_DB_FILE] {
        store::read::backup::validate_db_file(committed(file).to_str().unwrap()).unwrap();
    }
}

#[test]
fn committed_old_versions_upgrade_to_the_same_expenses() {
    let expected = fs::read_to_string(committed(EXPENSES_FILE)).unwrap();
    for (name, file, app_state_rows) in [("up6", V6_DB_FILE, APP_STATE_ROWS.len()), ("up5", V5_DB_FILE, 0)] {
        let (conn, dir) = upgraded(name, file);
        assert_eq!(user_version(&conn), CURRENT_SCHEMA_VERSION);
        assert_eq!(expenses_json(&conn).unwrap(), expected, "{file}");
        assert_eq!(store::read::app_state::list(&conn).unwrap().len(), app_state_rows, "{file}");
        drop(conn);
        remove_dir_if_present(&dir);
    }
}

#[test]
fn dataset_covers_the_shapes_the_engines_must_handle() {
    let conn = read_only(&committed(CURRENT_DB_FILE));
    let checks = [
        ("utc_z_timestamps", "SELECT COUNT(*) FROM expenses WHERE spent_at LIKE '%Z'"),
        ("offset_timestamps", "SELECT COUNT(*) FROM expenses WHERE spent_at LIKE '%+08:00'"),
        ("bare_dates", "SELECT COUNT(*) FROM expenses WHERE length(spent_at) = 10"),
        (
            "utc_day_differs_from_local_day",
            "SELECT COUNT(*) FROM expenses WHERE spent_at LIKE '%Z' AND substr(spent_at, 12, 2) >= '16'",
        ),
        ("centavo_amounts", "SELECT COUNT(*) FROM expenses WHERE amount_minor % 100 <> 0"),
        ("untagged", "SELECT COUNT(*) FROM expenses WHERE id NOT IN (SELECT expense_id FROM expense_tags)"),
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
    let months = count(&conn, "SELECT COUNT(DISTINCT strftime('%Y-%m', spent_at, '+8 hours')) FROM expenses");
    assert!(months >= 24, "only {months} months of history");
}

const FIXTURES_README: &str = "README.md";
const HIDDEN_FILE_PREFIX: char = '.';
const CURRENT_SCHEMA_LABEL: &str = "Current-schema";

fn readme_mention(name: &str, is_dir: bool) -> String {
    if is_dir {
        format!("`{name}/")
    } else {
        format!("`{name}`")
    }
}

#[test]
fn readme_lists_every_committed_fixture() {
    let dir = default_dir();
    let readme = fs::read_to_string(dir.join(FIXTURES_README)).unwrap();
    let missing: Vec<String> = fs::read_dir(&dir)
        .unwrap()
        .map(|entry| entry.unwrap())
        .filter(|entry| {
            let name = entry.file_name().into_string().unwrap();
            name != FIXTURES_README && !name.starts_with(HIDDEN_FILE_PREFIX)
        })
        .map(|entry| readme_mention(&entry.file_name().into_string().unwrap(), entry.file_type().unwrap().is_dir()))
        .filter(|mention| !readme.contains(mention.as_str()))
        .collect();
    assert!(missing.is_empty(), "tests/fixtures/README.md does not list {missing:?}");
}

#[test]
fn readme_names_the_current_schema_database() {
    let readme = fs::read_to_string(default_dir().join(FIXTURES_README)).unwrap();
    let current_row = readme.lines().find(|line| line.contains(CURRENT_SCHEMA_LABEL)).unwrap_or_default();
    assert!(
        current_row.contains(&readme_mention(CURRENT_DB_FILE, false)),
        "the {CURRENT_SCHEMA_LABEL} row in tests/fixtures/README.md is not {CURRENT_DB_FILE}: {current_row}"
    );
}

#[test]
fn regenerated_databases_are_logically_the_committed_ones() {
    let dir = scratch_dir("logical");
    write_all(&dir).unwrap();
    for name in [CURRENT_DB_FILE, V7_DB_FILE, V6_DB_FILE, V5_DB_FILE] {
        let fresh = canonical_dump(&read_only(&dir.join(name))).unwrap();
        let saved = canonical_dump(&read_only(&committed(name))).unwrap();
        assert!(fresh == saved, "{name} differs logically from the committed copy; run `cargo run -p fixtures`");
    }
    remove_dir_if_present(&dir);
}

#[test]
fn regenerating_keeps_a_logically_equal_committed_file_byte_for_byte() {
    let dir = scratch_dir("keep-bytes");
    for name in [CURRENT_DB_FILE, V7_DB_FILE, V6_DB_FILE, V5_DB_FILE] {
        fs::copy(committed(name), dir.join(name)).unwrap();
    }
    write_all(&dir).unwrap();
    for name in [CURRENT_DB_FILE, V7_DB_FILE, V6_DB_FILE, V5_DB_FILE] {
        assert!(fs::read(dir.join(name)).unwrap() == fs::read(committed(name)).unwrap(), "{name} was rewritten");
    }
    let leftovers: Vec<String> = fs::read_dir(&dir)
        .unwrap()
        .map(|entry| entry.unwrap().file_name().into_string().unwrap())
        .filter(|name| name.starts_with('.') || name.ends_with(".fresh"))
        .collect();
    assert!(leftovers.is_empty(), "{leftovers:?}");
    remove_dir_if_present(&dir);
}

#[test]
fn committed_v7_has_no_v8_columns_and_upgrades_to_the_same_expenses() {
    let v7 = read_only(&committed(V7_DB_FILE));
    assert_eq!(user_version(&v7), V7_SCHEMA_VERSION);
    assert_eq!(count(&v7, "SELECT COUNT(*) FROM pragma_table_info('expenses') WHERE name = 'uuid'"), 0);
    assert_eq!(count(&v7, "SELECT COUNT(*) FROM sqlite_master WHERE name LIKE 'sync%'"), 0);
    let (conn, dir) = upgraded("up7", V7_DB_FILE);
    assert_eq!(user_version(&conn), CURRENT_SCHEMA_VERSION);
    assert_eq!(expenses_json(&conn).unwrap(), fs::read_to_string(committed(EXPENSES_FILE)).unwrap());
    assert_eq!(store::read::app_state::list(&conn).unwrap().len(), APP_STATE_ROWS.len());
    drop(conn);
    remove_dir_if_present(&dir);
}

#[test]
fn committed_current_db_has_seeded_entity_ids() {
    let conn = read_only(&committed(CURRENT_DB_FILE));
    assert_eq!(count(&conn, "SELECT COUNT(*) FROM expenses WHERE uuid IS NULL"), 0);
    assert_eq!(
        count(&conn, "SELECT COUNT(DISTINCT uuid) FROM expenses"),
        count(&conn, "SELECT COUNT(*) FROM expenses")
    );
    assert_eq!(count(&conn, "SELECT COUNT(*) FROM tags WHERE uuid IS NULL"), 0);
    assert_eq!(count(&conn, "SELECT COUNT(*) FROM sync_account"), 0);
}
