#![allow(clippy::unwrap_used, clippy::expect_used)]

use chrono::{DateTime, Utc};
use rusqlite::Connection;
use store::models::{CsvColumnConfig, CsvColumnKey};
use zone::DeviceZone;

const FIXED_NOW: &str = "2026-11-14T03:04:05+00:00";
const WRITE_GOLDENS: &str = "AKON_WRITE_CSV_GOLDENS";

fn fixture(name: &str) -> String {
    format!("{}/../../tests/fixtures/{name}", env!("CARGO_MANIFEST_DIR"))
}

fn golden_path(name: &str) -> String {
    format!("{}/tests/goldens/{name}", env!("CARGO_MANIFEST_DIR"))
}

fn synthetic(tag: &str) -> Connection {
    let dir = std::env::temp_dir().join(format!("akon_csv_golden_{}_{tag}", std::process::id()));
    std::fs::create_dir_all(&dir).unwrap();
    let path = dir.join("akon-money.db");
    std::fs::copy(fixture("synthetic-v8.db"), &path).unwrap();
    let now: DateTime<Utc> = FIXED_NOW.parse().unwrap();
    store::db::open(path.to_str().unwrap(), now).unwrap()
}

fn check_golden(name: &str, bytes: &[u8]) {
    let path = golden_path(name);
    if std::env::var_os(WRITE_GOLDENS).is_some() {
        std::fs::write(&path, bytes).unwrap();
    }
    let golden = std::fs::read(&path).unwrap();
    assert!(golden == bytes, "{name} differs from the golden export");
}

fn every_flag() -> Vec<CsvColumnConfig> {
    store::read::csv_export::default_columns()
        .into_iter()
        .map(|column| CsvColumnConfig {
            tags_as_ids: column.key == CsvColumnKey::Tags,
            amount_minor_divided: column.key == CsvColumnKey::AmountMinor,
            spent_at_date_only: column.key == CsvColumnKey::SpentAt,
            ..column
        })
        .collect()
}

#[test]
fn the_default_export_of_the_synthetic_database_keeps_its_bytes() {
    let conn = synthetic("default");
    let zone = DeviceZone::parse("Asia/Manila").unwrap();

    let bytes = store::read::csv_export::csv_bytes(&conn, &store::read::csv_export::default_columns(), &zone).unwrap();

    check_golden("csv-export-default.csv", &bytes);
}

#[test]
fn the_export_with_every_column_flag_keeps_its_bytes() {
    let conn = synthetic("flags");
    let zone = DeviceZone::parse("Asia/Manila").unwrap();

    let bytes = store::read::csv_export::csv_bytes(&conn, &every_flag(), &zone).unwrap();

    check_golden("csv-export-flags.csv", &bytes);
}
