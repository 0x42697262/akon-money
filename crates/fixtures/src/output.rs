use std::fs;
use std::io::ErrorKind;
use std::path::{Path, PathBuf};

use rusqlite::Connection;
use serde::Serialize;
use store::models::{ExpenseQuery, Sort};
use zone::DeviceZone;

use crate::constants::{
    BUILD_DB_FILE, CURRENT_DB_FILE, EXPENSES_FILE, FIXTURES_DIR_FROM_CRATE, LIST_PAGE_SIZE, LOCAL_OFFSET_SUFFIX,
    SQLITE_SIDE_FILE_SUFFIXES, TAGS_FILE, V5_DB_FILE, V5_SCHEMA_VERSION, V6_DB_FILE, V6_SCHEMA_VERSION,
};
use crate::dataset;
use crate::error::FixtureError;

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct Summary {
    pub expenses: usize,
    pub tags: usize,
    pub app_state: usize,
}

pub fn default_dir() -> PathBuf {
    PathBuf::from(env!("CARGO_MANIFEST_DIR")).join(FIXTURES_DIR_FROM_CRATE)
}

pub fn write_all(dir: &Path) -> Result<Summary, FixtureError> {
    fs::create_dir_all(dir)?;
    let build = dir.join(BUILD_DB_FILE);
    remove_db_files(&build)?;

    let mut conn = store::db::open(&path_text(&build), dataset::fixed_now()?)?;
    let summary = dataset::populate(&mut conn)?;
    let expenses = expenses_json(&conn)?;
    let tags = json_array(&store::read::tags::list(&conn)?)?;
    conn.query_row("PRAGMA journal_mode = DELETE", [], |row| row.get::<_, String>(0))?;
    conn.execute_batch("VACUUM;")?;
    drop(conn);

    let current = dir.join(CURRENT_DB_FILE);
    remove_db_files(&current)?;
    fs::rename(&build, &current)?;

    let v6 = dir.join(V6_DB_FILE);
    remove_db_files(&v6)?;
    fs::copy(&current, &v6)?;
    downgrade(&v6, DOWNGRADE_TO_V6, V6_SCHEMA_VERSION)?;

    let v5 = dir.join(V5_DB_FILE);
    remove_db_files(&v5)?;
    fs::copy(&v6, &v5)?;
    downgrade(&v5, DOWNGRADE_TO_V5, V5_SCHEMA_VERSION)?;

    fs::write(dir.join(EXPENSES_FILE), expenses)?;
    fs::write(dir.join(TAGS_FILE), tags)?;
    Ok(summary)
}

pub fn expenses_json(conn: &Connection) -> Result<String, FixtureError> {
    let zone = DeviceZone::parse(LOCAL_OFFSET_SUFFIX).ok_or(FixtureError::InvalidZone(LOCAL_OFFSET_SUFFIX))?;
    let mut records = Vec::new();
    let mut page = 0;
    loop {
        let query = ExpenseQuery {
            search: None,
            tag_ids: Vec::new(),
            exclude_tag_ids: Vec::new(),
            from: None,
            to: None,
            min_amount_minor: None,
            max_amount_minor: None,
            weekdays: Vec::new(),
            sort: Sort::Oldest,
            page,
            page_size: LIST_PAGE_SIZE,
        };
        let result = store::read::expenses::list(conn, &query, &zone)?;
        let fetched = result.items.len();
        records.extend(result.items);
        if fetched == 0 || records.len() >= result.total as usize {
            break;
        }
        page += 1;
    }
    json_array(&records)
}

fn json_array<T: Serialize>(items: &[T]) -> Result<String, FixtureError> {
    let lines = items
        .iter()
        .map(serde_json::to_string)
        .collect::<Result<Vec<_>, _>>()?;
    Ok(format!("[\n{}\n]\n", lines.join(",\n")))
}

const DOWNGRADE_TO_V6: &str = "DROP TABLE exchange_rates;
    ALTER TABLE expenses DROP COLUMN main_amount_minor;
    ALTER TABLE expenses DROP COLUMN main_currency_code;
    ALTER TABLE expenses DROP COLUMN exchange_rate;
    ALTER TABLE expenses DROP COLUMN rate_source;
    ALTER TABLE expenses DROP COLUMN rate_date;";
const DOWNGRADE_TO_V5: &str = "DROP TABLE app_state;";

fn downgrade(path: &Path, statements: &str, version: i64) -> Result<(), FixtureError> {
    let conn = Connection::open(path)?;
    conn.execute_batch(&format!("{statements} PRAGMA user_version = {version}; VACUUM;"))?;
    Ok(())
}

fn remove_db_files(path: &Path) -> Result<(), FixtureError> {
    remove_if_present(path)?;
    for suffix in SQLITE_SIDE_FILE_SUFFIXES {
        let mut side = path.as_os_str().to_owned();
        side.push(suffix);
        remove_if_present(&PathBuf::from(side))?;
    }
    Ok(())
}

fn remove_if_present(path: &Path) -> Result<(), FixtureError> {
    match fs::remove_file(path) {
        Err(error) if error.kind() != ErrorKind::NotFound => Err(error.into()),
        _ => Ok(()),
    }
}

fn path_text(path: &Path) -> String {
    path.to_string_lossy().into_owned()
}
