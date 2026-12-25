#![allow(clippy::unwrap_used, clippy::expect_used)]

use std::collections::BTreeSet;
use std::path::{Path, PathBuf};

use chrono::{DateTime, Utc};
use rusqlite::types::Value;
use rusqlite::{Connection, OpenFlags};
use store::models::{NewExpense, NewTag};

const FIXED_NOW: &str = "2026-11-14T03:04:05+00:00";
const SCHEMA_V8: i64 = 8;
const FIXTURES: [(&str, i64); 3] = [("synthetic-v5.db", 5), ("synthetic-v6.db", 6), ("synthetic-v7.db", 7)];
const UUID_VERSION_4: usize = 4;

fn now() -> DateTime<Utc> {
    FIXED_NOW.parse().unwrap()
}

fn fixture(name: &str) -> PathBuf {
    PathBuf::from(format!("{}/../../tests/fixtures/{name}", env!("CARGO_MANIFEST_DIR")))
}

fn scratch_dir(name: &str) -> PathBuf {
    let dir = std::env::temp_dir().join(format!("akon_schema_v8_{}_{name}", std::process::id()));
    if dir.exists() {
        std::fs::remove_dir_all(&dir).unwrap();
    }
    std::fs::create_dir_all(&dir).unwrap();
    dir
}

fn user_version(conn: &Connection) -> i64 {
    conn.pragma_query_value(None, "user_version", |row| row.get(0)).unwrap()
}

fn tables(conn: &Connection) -> Vec<String> {
    let mut statement = conn
        .prepare("SELECT name FROM sqlite_master WHERE type = 'table' AND name NOT LIKE 'sqlite_%' ORDER BY name")
        .unwrap();
    statement.query_map([], |row| row.get(0)).unwrap().collect::<Result<_, _>>().unwrap()
}

fn columns(conn: &Connection, table: &str) -> Vec<String> {
    let mut statement = conn.prepare("SELECT name FROM pragma_table_info(?1) ORDER BY cid").unwrap();
    statement.query_map([table], |row| row.get(0)).unwrap().collect::<Result<_, _>>().unwrap()
}

fn rows(conn: &Connection, table: &str, columns: &[String]) -> Vec<Vec<Value>> {
    let list = columns.iter().map(|column| format!("\"{column}\"")).collect::<Vec<_>>().join(", ");
    let mut statement = conn.prepare(&format!("SELECT {list} FROM \"{table}\" ORDER BY {list}")).unwrap();
    let count = columns.len();
    statement
        .query_map([], |row| (0..count).map(|index| row.get::<_, Value>(index)).collect::<Result<Vec<_>, _>>())
        .unwrap()
        .collect::<Result<_, _>>()
        .unwrap()
}

fn dump(conn: &Connection) -> Vec<(String, Vec<Vec<Value>>)> {
    tables(conn)
        .into_iter()
        .map(|table| {
            let columns = columns(conn, &table);
            let rows = rows(conn, &table, &columns);
            (table, rows)
        })
        .collect()
}

fn read_only(path: &Path) -> Connection {
    Connection::open_with_flags(path, OpenFlags::SQLITE_OPEN_READ_ONLY).unwrap()
}

fn uuids(conn: &Connection, table: &str) -> Vec<Option<String>> {
    let mut statement = conn.prepare(&format!("SELECT uuid FROM {table}")).unwrap();
    statement.query_map([], |row| row.get(0)).unwrap().collect::<Result<_, _>>().unwrap()
}

fn assert_distinct_v4(conn: &Connection, table: &str) {
    let all = uuids(conn, table);
    assert!(!all.is_empty(), "{table} has rows");
    let mut seen = BTreeSet::new();
    for uuid in all {
        let text = uuid.unwrap_or_else(|| panic!("{table} has a NULL uuid"));
        let parsed = sync::ids::parse_canonical(&text).unwrap_or_else(|| panic!("{table}: {text} is not canonical"));
        assert_eq!(parsed.get_version_num(), UUID_VERSION_4, "{table}: {text}");
        assert_eq!(parsed.get_variant(), uuid::Variant::RFC4122, "{table}: {text}");
        assert!(seen.insert(text), "{table} repeats a uuid");
    }
}

const APP_STATE_VERSION: i64 = 6;

type AppStateRow = (String, i64, Vec<u8>, String, String);

fn app_state_bytes(conn: &Connection) -> Vec<AppStateRow> {
    let query = "SELECT key, version, CAST(value AS BLOB), updated_at, typeof(value) FROM app_state ORDER BY key";
    let mut statement = conn.prepare(query).unwrap();
    statement
        .query_map([], |row| Ok((row.get(0)?, row.get(1)?, row.get(2)?, row.get(3)?, row.get(4)?)))
        .unwrap()
        .collect::<Result<_, _>>()
        .unwrap()
}

#[test]
fn every_fixture_migrates_to_v8_keeping_every_row_and_value() {
    for (name, version) in FIXTURES {
        let dir = scratch_dir(name);
        let path = dir.join("akon-money.db");
        std::fs::copy(fixture(name), &path).unwrap();
        let original = read_only(&fixture(name));

        let conn = store::db::open(path.to_str().unwrap(), now()).unwrap();

        assert_eq!(user_version(&conn), SCHEMA_V8, "{name}");
        for table in tables(&original) {
            let kept = columns(&original, &table);
            assert_eq!(rows(&conn, &table, &kept), rows(&original, &table, &kept), "{name}: {table}");
        }
        assert_distinct_v4(&conn, "expenses");
        assert_distinct_v4(&conn, "tags");
        if version >= APP_STATE_VERSION {
            assert_eq!(app_state_bytes(&conn), app_state_bytes(&original), "{name}: app_state bytes");
            assert!(!app_state_bytes(&original).is_empty(), "{name}: the fixture has settings");
        }
        let sync_tables: Vec<String> = tables(&conn).into_iter().filter(|table| table.starts_with("sync_")).collect();
        assert!(sync_tables.len() >= 10, "{name}: {sync_tables:?}");
        for table in &sync_tables {
            let count: i64 = conn.query_row(&format!("SELECT COUNT(*) FROM {table}"), [], |row| row.get(0)).unwrap();
            assert_eq!(count, 0, "{name}: {table}");
        }
        let backup = store::db::pre_migration_backup_path(path.to_str().unwrap(), version);
        assert_eq!(dump(&read_only(Path::new(&backup))), dump(&original), "{name}: pre-migration copy");

        let migrated = dump(&conn);
        drop(conn);
        let again = store::db::open(path.to_str().unwrap(), now()).unwrap();
        assert_eq!(dump(&again), migrated, "{name}: a second open changes nothing");
        drop(again);
        std::fs::remove_dir_all(&dir).unwrap();
    }
}

fn nulls(conn: &Connection) -> (i64, i64) {
    let count = |table: &str| -> i64 {
        conn.query_row(&format!("SELECT COUNT(*) FROM {table} WHERE uuid IS NULL"), [], |row| row.get(0)).unwrap()
    };
    (count("expenses"), count("tags"))
}

#[test]
fn every_insert_path_writes_a_uuid() {
    let dir = scratch_dir("insert-paths");
    let path = dir.join("akon-money.db");
    let mut conn = store::db::open(path.to_str().unwrap(), now()).unwrap();
    assert_distinct_v4(&conn, "tags");

    let expense = NewExpense { amount_minor: 100, spent_at: "2026-07-07T12:00:00+08:00".into(), ..Default::default() };
    store::write::expenses::create(&mut conn, &expense, now()).unwrap();
    store::write::expenses::restore_many(&mut conn, std::slice::from_ref(&expense), now()).unwrap();
    let tag = NewTag {
        id: None,
        name: "Fresh".into(),
        color: "#000000".into(),
        category: "Custom".into(),
        is_transfer: false,
    };
    store::write::tags::create(&mut conn, &tag, now()).unwrap();
    let rows =
        store::write::csv_import::expenses_from_csv("tags,spent_at,amount_minor\nBrand New,2026-07-07,250\n").unwrap();
    store::write::csv_import::import_rows_summary(&mut conn, rows, now()).unwrap();
    assert_eq!(nulls(&conn), (0, 0));
    assert_distinct_v4(&conn, "expenses");
    assert_distinct_v4(&conn, "tags");

    let backup = dir.join("backup.db");
    std::fs::copy(fixture("synthetic-v6.db"), &backup).unwrap();
    store::write::backup::restore_from_file(&mut conn, backup.to_str().unwrap(), now()).unwrap();
    assert_eq!(nulls(&conn), (0, 0));
    assert_distinct_v4(&conn, "expenses");
    drop(conn);
    std::fs::remove_dir_all(&dir).unwrap();
}
