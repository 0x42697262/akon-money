use std::fs;
use std::io::ErrorKind;
use std::path::{Path, PathBuf};

use rusqlite::Connection;
use serde::Serialize;
use store::models::{ExpenseQuery, Sort};
use zone::DeviceZone;

use crate::constants::{
    BUILD_DB_FILE, CURRENT_DB_FILE, EXPENSES_FILE, FIXTURES_DIR_FROM_CRATE, FRESH_DB_SUFFIX, LIST_PAGE_SIZE,
    LOCAL_OFFSET_SUFFIX, SQLITE_SIDE_FILE_SUFFIXES, TAGS_FILE, UUID_SEED, V5_DB_FILE, V5_SCHEMA_VERSION, V6_DB_FILE,
    V6_SCHEMA_VERSION, V7_DB_FILE, V7_SCHEMA_VERSION,
};
use crate::dataset;
use crate::error::FixtureError;
use crate::rng::SplitMix64;

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct Summary {
    pub expenses: usize,
    pub tags: usize,
    pub app_state: usize,
}

pub fn default_dir() -> PathBuf {
    PathBuf::from(env!("CARGO_MANIFEST_DIR")).join(FIXTURES_DIR_FROM_CRATE)
}

/// Writes every fixture into `dir`. A database whose logical content (schema and rows) equals the
/// file already there is not replaced, so committed files keep their bytes: the v5–v7 files stay the
/// ones made while each schema was current.
pub fn write_all(dir: &Path) -> Result<Summary, FixtureError> {
    fs::create_dir_all(dir)?;
    let build = dir.join(BUILD_DB_FILE);
    remove_db_files(&build)?;

    let mut conn = store::db::open_with(&path_text(&build), dataset::fixed_now()?, store::db::StarterTags::LegacySeed)?;
    let summary = dataset::populate(&mut conn)?;
    assign_seeded_entity_ids(&conn)?;
    let expenses = expenses_json(&conn)?;
    let tags = json_array(&store::read::tags::list(&conn)?)?;
    conn.query_row("PRAGMA journal_mode = DELETE", [], |row| row.get::<_, String>(0))?;
    conn.execute_batch("VACUUM;")?;
    drop(conn);

    let v7 = fresh_copy(dir, &build, V7_DB_FILE)?;
    downgrade(&v7, &downgrade_to_v7(&v7)?, V7_SCHEMA_VERSION)?;
    let v6 = fresh_copy(dir, &v7, V6_DB_FILE)?;
    downgrade(&v6, DOWNGRADE_TO_V6, V6_SCHEMA_VERSION)?;
    let v5 = fresh_copy(dir, &v6, V5_DB_FILE)?;
    downgrade(&v5, DOWNGRADE_TO_V5, V5_SCHEMA_VERSION)?;

    keep_or_replace(&build, &dir.join(CURRENT_DB_FILE))?;
    for (fresh, name) in [(v7, V7_DB_FILE), (v6, V6_DB_FILE), (v5, V5_DB_FILE)] {
        keep_or_replace(&fresh, &dir.join(name))?;
    }

    fs::write(dir.join(EXPENSES_FILE), expenses)?;
    fs::write(dir.join(TAGS_FILE), tags)?;
    Ok(summary)
}

fn fresh_copy(dir: &Path, source: &Path, name: &str) -> Result<PathBuf, FixtureError> {
    let fresh = dir.join(format!("{name}{FRESH_DB_SUFFIX}"));
    remove_db_files(&fresh)?;
    fs::copy(source, &fresh)?;
    Ok(fresh)
}

fn keep_or_replace(fresh: &Path, target: &Path) -> Result<(), FixtureError> {
    if target.exists() && canonical_dump(&Connection::open(target)?)? == canonical_dump(&Connection::open(fresh)?)? {
        return remove_db_files(fresh);
    }
    remove_db_files(target)?;
    fs::rename(fresh, target)?;
    Ok(())
}

/// The schema (`sqlite_master`), `user_version` and every row of every table of `conn`, ordered,
/// so two files with the same logical content compare equal whatever their page layout.
pub fn canonical_dump(conn: &Connection) -> Result<Vec<String>, FixtureError> {
    let version: i64 = conn.pragma_query_value(None, "user_version", |row| row.get(0))?;
    let mut dump = vec![format!("user_version {version}")];
    let schema: Vec<(String, String, Option<String>)> = {
        let mut statement = conn.prepare("SELECT type, name, sql FROM sqlite_master ORDER BY type, name")?;
        let rows = statement.query_map([], |row| Ok((row.get(0)?, row.get(1)?, row.get(2)?)))?;
        rows.collect::<rusqlite::Result<_>>()?
    };
    for (kind, name, sql) in &schema {
        dump.push(format!("{kind} {name} {}", sql.as_deref().unwrap_or_default()));
        if kind == "table" && !name.starts_with("sqlite_") {
            let mut statement = conn.prepare(&format!("SELECT * FROM \"{name}\""))?;
            let count = statement.column_count();
            let mut rows: Vec<String> = statement
                .query_map([], |row| {
                    (0..count)
                        .map(|index| row.get::<_, rusqlite::types::Value>(index))
                        .collect::<rusqlite::Result<Vec<_>>>()
                })?
                .map(|row| row.map(|values| format!("{name} {values:?}")))
                .collect::<rusqlite::Result<_>>()?;
            rows.sort();
            dump.extend(rows);
        }
    }
    Ok(dump)
}

const UUID_TABLES: [&str; 2] = ["expenses", "tags"];
const UUID_BYTES: usize = 16;
const U64_BYTES: usize = 8;

fn assign_seeded_entity_ids(conn: &Connection) -> Result<(), FixtureError> {
    let mut rng = SplitMix64::new(UUID_SEED);
    for table in UUID_TABLES {
        let ids: Vec<i64> = {
            let mut statement = conn.prepare(&format!("SELECT id FROM {table} ORDER BY id"))?;
            let rows = statement.query_map([], |row| row.get(0))?;
            rows.collect::<rusqlite::Result<_>>()?
        };
        for id in ids {
            let mut bytes = [0u8; UUID_BYTES];
            bytes[..U64_BYTES].copy_from_slice(&rng.next_u64().to_be_bytes());
            bytes[U64_BYTES..].copy_from_slice(&rng.next_u64().to_be_bytes());
            let uuid = uuid::Builder::from_random_bytes(bytes).into_uuid().hyphenated().to_string();
            conn.execute(&format!("UPDATE {table} SET uuid = ?1 WHERE id = ?2"), rusqlite::params![uuid, id])?;
        }
    }
    Ok(())
}

fn downgrade_to_v7(path: &Path) -> Result<String, FixtureError> {
    let conn = Connection::open(path)?;
    let mut statement = conn.prepare(
        "SELECT type, name FROM sqlite_master
         WHERE type = 'trigger' OR (type = 'table' AND name LIKE 'sync\\_%' ESCAPE '\\')
            OR (type = 'index' AND name IN ('idx_expenses_uuid', 'idx_tags_uuid'))
         ORDER BY type DESC, name",
    )?;
    let rows: Vec<(String, String)> =
        statement.query_map([], |row| Ok((row.get(0)?, row.get(1)?)))?.collect::<rusqlite::Result<_>>()?;
    let mut statements: String =
        rows.iter().map(|(kind, name)| format!("DROP {} \"{name}\";", kind.to_uppercase())).collect();
    statements.push_str(DOWNGRADE_UUID_COLUMNS);
    Ok(statements)
}

const DOWNGRADE_UUID_COLUMNS: &str = "ALTER TABLE expenses DROP COLUMN uuid; ALTER TABLE tags DROP COLUMN uuid;";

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
    let lines = items.iter().map(serde_json::to_string).collect::<Result<Vec<_>, _>>()?;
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
