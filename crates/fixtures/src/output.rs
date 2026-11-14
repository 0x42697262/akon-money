use std::fs;
use std::path::{Path, PathBuf};

use rusqlite::Connection;
use serde::Serialize;
use store::models::{ExpenseQuery, Sort};

use crate::constants::{
    BUILD_DB_FILE, EXPENSES_FILE, FIXTURES_DIR_FROM_CRATE, LIST_PAGE_SIZE,
    SQLITE_SIDE_FILE_SUFFIXES, TAGS_FILE, V5_DB_FILE, V5_SCHEMA_VERSION, V6_DB_FILE,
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
    remove_db_files(&build);

    let mut conn = store::db::open(&path_text(&build))?;
    let summary = dataset::populate(&mut conn)?;
    let expenses = expenses_json(&conn)?;
    let tags = json_array(&store::read::tags::list(&conn)?)?;
    conn.query_row("PRAGMA journal_mode = DELETE", [], |row| row.get::<_, String>(0))?;
    conn.execute_batch("VACUUM;")?;
    drop(conn);

    let v6 = dir.join(V6_DB_FILE);
    remove_db_files(&v6);
    fs::rename(&build, &v6)?;

    let v5 = dir.join(V5_DB_FILE);
    remove_db_files(&v5);
    fs::copy(&v6, &v5)?;
    downgrade_to_v5(&v5)?;

    fs::write(dir.join(EXPENSES_FILE), expenses)?;
    fs::write(dir.join(TAGS_FILE), tags)?;
    Ok(summary)
}

pub fn expenses_json(conn: &Connection) -> Result<String, FixtureError> {
    let mut records = Vec::new();
    let mut page = 0;
    loop {
        let query = ExpenseQuery {
            search: None,
            tag_ids: Vec::new(),
            exclude_tag_ids: Vec::new(),
            from: None,
            to: None,
            sort: Sort::Oldest,
            page,
            page_size: LIST_PAGE_SIZE,
        };
        let result = store::read::expenses::list(conn, &query)?;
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

fn downgrade_to_v5(path: &Path) -> Result<(), FixtureError> {
    let conn = Connection::open(path)?;
    conn.execute_batch(&format!(
        "DROP TABLE app_state; PRAGMA user_version = {V5_SCHEMA_VERSION}; VACUUM;"
    ))?;
    Ok(())
}

fn remove_db_files(path: &Path) {
    let _ = fs::remove_file(path);
    for suffix in SQLITE_SIDE_FILE_SUFFIXES {
        let mut side = path.as_os_str().to_owned();
        side.push(suffix);
        let _ = fs::remove_file(PathBuf::from(side));
    }
}

fn path_text(path: &Path) -> String {
    path.to_string_lossy().into_owned()
}
