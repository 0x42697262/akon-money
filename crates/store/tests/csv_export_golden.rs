#![allow(clippy::unwrap_used, clippy::expect_used)]

use chrono::NaiveDate;
use chrono::{DateTime, Utc};
use std::path::PathBuf;

use rusqlite::Connection;
use store::models::{CsvColumnConfig, CsvColumnKey, CsvExportFilter, CsvSeparator};
use zone::DeviceZone;

const FIXED_NOW: &str = "2026-11-14T03:04:05+00:00";
const WRITE_GOLDENS: &str = "AKON_WRITE_CSV_GOLDENS";

fn fixture(name: &str) -> String {
    format!("{}/../../tests/fixtures/{name}", env!("CARGO_MANIFEST_DIR"))
}

fn golden_path(name: &str) -> String {
    format!("{}/tests/goldens/{name}", env!("CARGO_MANIFEST_DIR"))
}

struct Synthetic {
    conn: Connection,
    dir: PathBuf,
}

impl Drop for Synthetic {
    fn drop(&mut self) {
        std::fs::remove_dir_all(&self.dir).ok();
    }
}

fn synthetic(tag: &str) -> Synthetic {
    let dir = std::env::temp_dir().join(format!("akon_csv_golden_{}_{tag}", std::process::id()));
    std::fs::create_dir_all(&dir).unwrap();
    let path = dir.join("akon-money.db");
    std::fs::copy(fixture("synthetic-v8.db"), &path).unwrap();
    let now: DateTime<Utc> = FIXED_NOW.parse().unwrap();
    Synthetic { conn: store::db::open(path.to_str().unwrap(), now).unwrap(), dir }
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
    let copy = synthetic("default");
    let zone = DeviceZone::parse("Asia/Manila").unwrap();

    let bytes =
        store::read::csv_export::csv_bytes(&copy.conn, &store::read::csv_export::default_columns(), &zone).unwrap();

    check_golden("csv-export-default.csv", &bytes);
}

#[test]
fn the_export_with_every_column_flag_keeps_its_bytes() {
    let copy = synthetic("flags");
    let zone = DeviceZone::parse("Asia/Manila").unwrap();

    let bytes = store::read::csv_export::csv_bytes(&copy.conn, &every_flag(), &zone).unwrap();

    check_golden("csv-export-flags.csv", &bytes);
}

#[test]
fn the_default_filter_with_commas_writes_the_golden_bytes() {
    let copy = synthetic("filtered");
    let zone = DeviceZone::parse("Asia/Manila").unwrap();
    let none = CsvExportFilter::default();

    let default_bytes = store::read::csv_export::filtered_csv_bytes(
        &copy.conn,
        &store::read::csv_export::default_columns(),
        &none,
        CsvSeparator::Comma,
        &zone,
    )
    .unwrap();
    let flag_bytes =
        store::read::csv_export::filtered_csv_bytes(&copy.conn, &every_flag(), &none, CsvSeparator::Comma, &zone)
            .unwrap();

    check_golden("csv-export-default.csv", &default_bytes);
    check_golden("csv-export-flags.csv", &flag_bytes);
}

#[test]
fn the_summary_counts_and_sizes_exactly_the_file_it_describes() {
    let copy = synthetic("summary");
    let zone = DeviceZone::parse("Asia/Manila").unwrap();
    let filters = [
        CsvExportFilter::default(),
        CsvExportFilter {
            from: NaiveDate::from_ymd_opt(2026, 1, 1),
            to: NaiveDate::from_ymd_opt(2026, 1, 31),
            ..CsvExportFilter::default()
        },
        CsvExportFilter { include_tag_ids: vec![0, 102], exclude_tag_ids: vec![3], ..CsvExportFilter::default() },
    ];

    for filter in filters {
        for separator in [CsvSeparator::Comma, CsvSeparator::Semicolon, CsvSeparator::Tab] {
            let columns = every_flag();
            let bytes =
                store::read::csv_export::filtered_csv_bytes(&copy.conn, &columns, &filter, separator, &zone).unwrap();
            let summary = store::read::csv_export::summary(&copy.conn, &columns, &filter, separator, &zone).unwrap();
            let text = String::from_utf8(bytes.clone()).unwrap();

            assert_eq!(summary.size_bytes, bytes.len() as u64);
            assert_eq!(summary.row_count, text.matches("\r\n").count() as u64 - 1);
            assert!(text.trim_start_matches('\u{feff}').replace("\r\n", "\n").starts_with(&summary.preview));
            assert!(summary.row_count > 0, "{filter:?}");
        }
    }
}

#[test]
fn the_synthetic_copy_is_removed_once_the_test_is_done() {
    let dir = {
        let copy = synthetic("cleanup");
        copy.dir.clone()
    };

    assert!(!dir.exists(), "{} is left behind", dir.display());
}
