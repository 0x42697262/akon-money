//! ADR 0033: a brand-new database starts with the generic default tags and categories; an existing
//! database of any schema keeps its tags exactly; a join may replace either untouched starter set.
#![allow(clippy::unwrap_used, clippy::expect_used)]

mod support;

use rusqlite::types::Value;
use rusqlite::{Connection, OpenFlags};
use store::db::StarterTags;
use store::sync::account::holds_data;
use support::{count, fixture, now, scratch_dir, sign_up, DEVICE_A};

const CATEGORIES_KEY: &str = "akon-money.categories";
const DEFAULT_CATEGORIES_JSON: &str =
    r#"["Food","Transport","Housing & Bills","Shopping","Health","Fun","Other","Transfers"]"#;

const DEFAULTS: [(i64, &str, &str, &str, i64); 30] = [
    (0, "Groceries", "Food", "#FF9500", 0),
    (1, "Dining Out", "Food", "#FF9500", 0),
    (2, "Coffee & Snacks", "Food", "#FF9500", 0),
    (3, "Food Delivery", "Food", "#FF9500", 0),
    (10, "Public Transit", "Transport", "#2B6FF0", 0),
    (11, "Taxi & Ride-hailing", "Transport", "#2B6FF0", 0),
    (12, "Fuel", "Transport", "#2B6FF0", 0),
    (13, "Parking & Tolls", "Transport", "#2B6FF0", 0),
    (20, "Rent", "Housing & Bills", "#30B0C7", 0),
    (21, "Electricity", "Housing & Bills", "#30B0C7", 0),
    (22, "Water", "Housing & Bills", "#30B0C7", 0),
    (23, "Internet", "Housing & Bills", "#30B0C7", 0),
    (24, "Phone", "Housing & Bills", "#30B0C7", 0),
    (30, "Clothes", "Shopping", "#AF52DE", 0),
    (31, "Electronics", "Shopping", "#AF52DE", 0),
    (32, "Household", "Shopping", "#AF52DE", 0),
    (33, "Gifts", "Shopping", "#AF52DE", 0),
    (40, "Medicine", "Health", "#FF3B30", 0),
    (41, "Doctor", "Health", "#FF3B30", 0),
    (42, "Personal Care", "Health", "#FF3B30", 0),
    (50, "Entertainment", "Fun", "#FF2D55", 0),
    (51, "Subscriptions", "Fun", "#FF2D55", 0),
    (52, "Travel", "Fun", "#FF2D55", 0),
    (60, "Education", "Other", "#8E8E93", 0),
    (61, "Fees", "Other", "#8E8E93", 0),
    (62, "Miscellaneous", "Other", "#8E8E93", 0),
    (70, "Savings", "Transfers", "#5856D6", 1),
    (71, "Investments", "Transfers", "#5856D6", 1),
    (72, "Card Payment", "Transfers", "#5856D6", 1),
    (73, "Loan Payment", "Transfers", "#5856D6", 1),
];

type TagRow = (i64, String, String, String, i64);

fn tags(conn: &Connection) -> Vec<TagRow> {
    let mut statement = conn.prepare("SELECT id, name, category, color, is_transfer FROM tags ORDER BY id").unwrap();
    statement
        .query_map([], |row| Ok((row.get(0)?, row.get(1)?, row.get(2)?, row.get(3)?, row.get(4)?)))
        .unwrap()
        .collect::<Result<_, _>>()
        .unwrap()
}

fn expected_defaults() -> Vec<TagRow> {
    DEFAULTS
        .iter()
        .map(|(id, name, category, color, transfer)| {
            (*id, name.to_string(), category.to_string(), color.to_string(), *transfer)
        })
        .collect()
}

fn app_state(conn: &Connection) -> Vec<(String, String)> {
    let mut statement = conn.prepare("SELECT key, value FROM app_state ORDER BY key").unwrap();
    statement.query_map([], |row| Ok((row.get(0)?, row.get(1)?))).unwrap().collect::<Result<_, _>>().unwrap()
}

fn fresh(name: &str) -> (Connection, std::path::PathBuf) {
    let dir = scratch_dir(name);
    let conn = store::db::open(dir.join("akon-money.db").to_str().unwrap(), now()).unwrap();
    (conn, dir)
}

fn fresh_legacy(name: &str) -> (Connection, std::path::PathBuf) {
    let dir = scratch_dir(name);
    let path = dir.join("akon-money.db");
    let conn = store::db::open_with(path.to_str().unwrap(), now(), StarterTags::LegacySeed).unwrap();
    (conn, dir)
}

#[test]
fn a_brand_new_database_starts_with_exactly_the_generic_defaults_and_their_category_order() {
    let (conn, dir) = fresh("starter-fresh");

    assert_eq!(tags(&conn), expected_defaults());
    assert_eq!(app_state(&conn), vec![(CATEGORIES_KEY.to_string(), DEFAULT_CATEGORIES_JSON.to_string())]);
    assert_eq!(count(&conn, "SELECT COUNT(*) FROM tags WHERE uuid IS NULL"), 0);
    assert_eq!(count(&conn, "SELECT COUNT(*) FROM expenses"), 0);
    assert_eq!(count(&conn, "PRAGMA user_version"), 8);
    let stamps = count(
        &conn,
        &format!("SELECT COUNT(*) FROM tags WHERE created_at = '{0}' AND updated_at = '{0}'", now().to_rfc3339()),
    );
    assert_eq!(stamps, DEFAULTS.len() as i64);
    drop(conn);
    std::fs::remove_dir_all(dir).unwrap();
}

#[test]
fn creating_the_defaults_records_no_sync_change_before_a_sign_up() {
    let (conn, dir) = fresh("starter-no-ops");

    for table in ["sync_dirty", "sync_outbox", "sync_entity", "sync_account"] {
        assert_eq!(count(&conn, &format!("SELECT COUNT(*) FROM {table}")), 0, "{table}");
    }
    drop(conn);
    std::fs::remove_dir_all(dir).unwrap();
}

#[test]
fn opening_the_new_database_again_changes_nothing() {
    let (conn, dir) = fresh("starter-reopen");
    let before: Vec<(i64, String)> = conn
        .prepare("SELECT id, uuid FROM tags ORDER BY id")
        .unwrap()
        .query_map([], |row| Ok((row.get(0)?, row.get(1)?)))
        .unwrap()
        .collect::<Result<_, _>>()
        .unwrap();
    drop(conn);

    let again = store::db::open(dir.join("akon-money.db").to_str().unwrap(), now()).unwrap();
    let after: Vec<(i64, String)> = again
        .prepare("SELECT id, uuid FROM tags ORDER BY id")
        .unwrap()
        .query_map([], |row| Ok((row.get(0)?, row.get(1)?)))
        .unwrap()
        .collect::<Result<_, _>>()
        .unwrap();
    assert_eq!(after, before);
    assert_eq!(app_state(&again).len(), 1);
    drop(again);
    std::fs::remove_dir_all(dir).unwrap();
}

#[test]
fn the_legacy_seed_option_starts_with_the_original_seed_and_no_category_list() {
    let (conn, dir) = fresh_legacy("starter-legacy");

    let names: Vec<String> = tags(&conn).into_iter().map(|tag| tag.1).collect();
    assert_eq!(names.len(), 40);
    assert_eq!(names.first().map(String::as_str), Some("Daily Food"));
    assert_eq!(names.last().map(String::as_str), Some("Untracked"));
    assert!(app_state(&conn).is_empty());
    drop(conn);
    std::fs::remove_dir_all(dir).unwrap();
}

fn names_and_colors(conn: &Connection) -> Vec<(i64, String, String)> {
    let mut statement = conn.prepare("SELECT id, name, color FROM tags ORDER BY id").unwrap();
    statement
        .query_map([], |row| Ok((row.get(0)?, row.get(1)?, row.get(2)?)))
        .unwrap()
        .collect::<Result<_, _>>()
        .unwrap()
}

fn categories_rows(conn: &Connection) -> i64 {
    if !has_table(conn, "app_state") {
        return 0;
    }
    count(conn, &format!("SELECT COUNT(*) FROM app_state WHERE key = '{CATEGORIES_KEY}'"))
}

fn default_tag_rows(conn: &Connection) -> i64 {
    if !has_table(conn, "tags") {
        return 0;
    }
    count(conn, "SELECT COUNT(*) FROM tags WHERE name IN ('Groceries', 'Public Transit', 'Card Payment')")
}

const PRE_V1_SCHEMA: &str = "
CREATE TABLE expenses (
    id INTEGER PRIMARY KEY AUTOINCREMENT, amount_minor INTEGER NOT NULL, spent_at TEXT NOT NULL,
    created_at TEXT NOT NULL, updated_at TEXT NOT NULL
);
CREATE TABLE tags (
    id INTEGER PRIMARY KEY, name TEXT NOT NULL UNIQUE, color TEXT NOT NULL DEFAULT '#8E8E93',
    created_at TEXT NOT NULL, updated_at TEXT NOT NULL
);
INSERT INTO tags (id, name, color, created_at, updated_at) VALUES (5, 'Mine', '#123456', '2026-11-14', '2026-11-14');
";

#[test]
fn a_file_with_app_tables_at_version_0_keeps_exactly_its_tags_and_gets_no_defaults() {
    let dir = scratch_dir("starter-pre-v1");
    let path = dir.join("akon-money.db");
    Connection::open(&path).unwrap().execute_batch(PRE_V1_SCHEMA).unwrap();

    drop(store::db::open(path.to_str().unwrap(), now()));

    let conn = Connection::open_with_flags(&path, OpenFlags::SQLITE_OPEN_READ_ONLY).unwrap();
    assert_eq!(names_and_colors(&conn), vec![(5, "Mine".to_string(), "#123456".to_string())]);
    assert_eq!(categories_rows(&conn), 0);
    drop(conn);
    std::fs::remove_dir_all(dir).unwrap();
}

#[test]
fn a_file_with_only_other_tables_at_version_0_is_not_treated_as_new() {
    let dir = scratch_dir("starter-other-tables");
    let path = dir.join("akon-money.db");
    Connection::open(&path)
        .unwrap()
        .execute_batch("CREATE TABLE notes (body TEXT); INSERT INTO notes VALUES ('kept');")
        .unwrap();

    drop(store::db::open(path.to_str().unwrap(), now()));

    let conn = Connection::open_with_flags(&path, OpenFlags::SQLITE_OPEN_READ_ONLY).unwrap();
    assert_eq!(default_tag_rows(&conn), 0);
    assert_eq!(categories_rows(&conn), 0);
    assert_eq!(count(&conn, "SELECT COUNT(*) FROM notes WHERE body = 'kept'"), 1);
    drop(conn);
    std::fs::remove_dir_all(dir).unwrap();
}

#[test]
fn a_file_with_a_version_above_0_and_no_table_gets_no_defaults() {
    for version in [5, 8] {
        let dir = scratch_dir(&format!("starter-versioned-empty-{version}"));
        let path = dir.join("akon-money.db");
        Connection::open(&path).unwrap().pragma_update(None, "user_version", version).unwrap();

        drop(store::db::open(path.to_str().unwrap(), now()));

        let conn = Connection::open_with_flags(&path, OpenFlags::SQLITE_OPEN_READ_ONLY).unwrap();
        assert_eq!(default_tag_rows(&conn), 0, "version {version}");
        assert_eq!(categories_rows(&conn), 0, "version {version}");
        drop(conn);
        std::fs::remove_dir_all(dir).unwrap();
    }
}

fn all_rows(conn: &Connection, table: &str, columns: &[String]) -> Vec<Vec<Value>> {
    let sql = format!("SELECT {} FROM {table} ORDER BY rowid", columns.join(", "));
    let mut statement = conn.prepare(&sql).unwrap();
    statement
        .query_map([], |row| (0..columns.len()).map(|index| row.get::<_, Value>(index)).collect())
        .unwrap()
        .collect::<Result<_, _>>()
        .unwrap()
}

fn columns(conn: &Connection, table: &str) -> Vec<String> {
    let mut statement = conn.prepare("SELECT name FROM pragma_table_info(?1) ORDER BY cid").unwrap();
    statement.query_map([table], |row| row.get(0)).unwrap().collect::<Result<_, _>>().unwrap()
}

fn has_table(conn: &Connection, table: &str) -> bool {
    count(conn, &format!("SELECT COUNT(*) FROM sqlite_master WHERE type = 'table' AND name = '{table}'")) == 1
}

#[test]
fn every_older_or_current_database_keeps_its_tags_and_settings_byte_for_byte() {
    for file in ["synthetic-v5.db", "synthetic-v6.db", "synthetic-v7.db", "synthetic-v8.db"] {
        let committed = Connection::open_with_flags(fixture(file), OpenFlags::SQLITE_OPEN_READ_ONLY).unwrap();
        let tag_columns = columns(&committed, "tags");
        let tags_before = all_rows(&committed, "tags", &tag_columns);
        let state_columns = columns(&committed, "app_state");
        let state_before =
            has_table(&committed, "app_state").then(|| all_rows(&committed, "app_state", &state_columns));
        drop(committed);

        let dir = scratch_dir(&format!("starter-upgrade-{file}"));
        let copy = dir.join("akon-money.db");
        std::fs::copy(fixture(file), &copy).unwrap();
        let conn = store::db::open(copy.to_str().unwrap(), now()).unwrap();

        assert_eq!(all_rows(&conn, "tags", &tag_columns), tags_before, "{file} tags");
        match state_before {
            Some(rows) => assert_eq!(all_rows(&conn, "app_state", &state_columns), rows, "{file} settings"),
            None => assert_eq!(count(&conn, "SELECT COUNT(*) FROM app_state"), 0, "{file} settings"),
        }
        drop(conn);
        std::fs::remove_dir_all(dir).unwrap();
    }
}

#[test]
fn either_untouched_starter_set_holds_no_data_a_join_would_replace() {
    let (defaults, defaults_dir) = fresh("starter-holds-defaults");
    let (legacy, legacy_dir) = fresh_legacy("starter-holds-legacy");

    assert!(!holds_data(&defaults).unwrap());
    assert!(!holds_data(&legacy).unwrap());
    drop((defaults, legacy));
    std::fs::remove_dir_all(defaults_dir).unwrap();
    std::fs::remove_dir_all(legacy_dir).unwrap();
}

const DEFAULT_TAG_CHANGES: [(&str, &str); 7] = [
    ("a renamed default tag", "UPDATE tags SET name = 'Snacks' WHERE id = 2"),
    ("a recolored default tag", "UPDATE tags SET color = '#123456' WHERE id = 2"),
    ("a default tag in another category", "UPDATE tags SET category = 'Fun' WHERE id = 2"),
    ("a default tag counted as a transfer", "UPDATE tags SET is_transfer = 1 WHERE id = 2"),
    ("a deleted default tag", "DELETE FROM tags WHERE id = 2"),
    (
        "an added tag",
        "INSERT INTO tags (id, name, color, category, created_at, updated_at)
         VALUES (99, 'Board Games', '#123456', 'Fun', '2026-11-14', '2026-11-14')",
    ),
    ("a changed category order", "UPDATE app_state SET value = '[\"Fun\",\"Food\"]'"),
];

#[test]
fn any_change_to_the_defaults_or_their_category_order_is_data_a_join_would_replace() {
    for (what, change) in DEFAULT_TAG_CHANGES {
        let (conn, dir) = fresh("starter-changed-defaults");
        conn.execute(change, []).unwrap();
        assert!(holds_data(&conn).unwrap(), "{what}");
        drop(conn);
        std::fs::remove_dir_all(dir).unwrap();
    }
}

const LEGACY_TAG_CHANGES: [(&str, &str); 2] = [
    ("a seed tag in another category", "UPDATE tags SET category = 'Other' WHERE id = 4"),
    ("a seed tag no longer counted as a transfer", "UPDATE tags SET is_transfer = 0 WHERE id = 72"),
];

#[test]
fn a_seed_tag_moved_to_another_category_or_transfer_setting_is_data_a_join_would_replace() {
    for (what, change) in LEGACY_TAG_CHANGES {
        let (conn, dir) = fresh_legacy("starter-changed-legacy");
        conn.execute(change, []).unwrap();
        assert!(holds_data(&conn).unwrap(), "{what}");
        drop(conn);
        std::fs::remove_dir_all(dir).unwrap();
    }
}

#[test]
fn a_sign_up_on_a_new_database_registers_every_default_tag_and_the_category_order_once() {
    let (mut conn, dir) = fresh("starter-sign-up");
    sign_up(&mut conn, DEVICE_A);

    let tags = count(&conn, "SELECT COUNT(*) FROM sync_entity WHERE kind = 'tag' AND deleted = 0");
    assert_eq!(tags, DEFAULTS.len() as i64);
    let settings = count(&conn, "SELECT COUNT(*) FROM sync_entity WHERE kind = 'setting' AND deleted = 0");
    assert_eq!(settings, 1);
    assert_eq!(count(&conn, "SELECT COUNT(*) FROM sync_entity"), DEFAULTS.len() as i64 + 1);
    assert_eq!(count(&conn, "SELECT COUNT(*) FROM sync_outbox"), 0);
    drop(conn);
    std::fs::remove_dir_all(dir).unwrap();
}
