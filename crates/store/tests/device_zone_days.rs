#![allow(clippy::unwrap_used, clippy::expect_used)]

use chrono::{DateTime, Datelike, NaiveDate, Utc};
use rusqlite::Connection;
use store::models::{ExpenseQuery, Sort};
use zone::DeviceZone;

const ZONES: [&str; 4] = [
    "Asia/Manila",
    "America/New_York",
    "Europe/Berlin",
    "Pacific/Kiritimati",
];
const FIRST_MONTH: (i32, u32) = (2024, 10);
const LAST_MONTH: (i32, u32) = (2026, 12);
const FIXED_NOW: &str = "2026-11-14T03:04:05+00:00";
const PAGE_SIZE: u32 = 1;

fn fixture(name: &str) -> String {
    format!("{}/../../tests/fixtures/{name}", env!("CARGO_MANIFEST_DIR"))
}

fn migrated_copy(name: &str) -> Connection {
    let dir = std::env::temp_dir().join(format!("akon_zone_days_{}_{name}", std::process::id()));
    std::fs::create_dir_all(&dir).unwrap();
    let path = dir.join("akon-money.db");
    std::fs::copy(fixture(name), &path).unwrap();
    let now: DateTime<Utc> = FIXED_NOW.parse().unwrap();
    store::db::open(path.to_str().unwrap(), now).unwrap()
}

fn months() -> Vec<(NaiveDate, NaiveDate)> {
    let mut first = NaiveDate::from_ymd_opt(FIRST_MONTH.0, FIRST_MONTH.1, 1).unwrap();
    let last = NaiveDate::from_ymd_opt(LAST_MONTH.0, LAST_MONTH.1, 1).unwrap();
    let mut months = Vec::new();
    while first <= last {
        let next = first.checked_add_months(chrono::Months::new(1)).unwrap();
        months.push((first, next.pred_opt().unwrap()));
        first = next;
    }
    months
}

fn query(from: NaiveDate, to: NaiveDate) -> ExpenseQuery {
    ExpenseQuery {
        search: None,
        tag_ids: vec![],
        exclude_tag_ids: vec![],
        from: Some(from.to_string()),
        to: Some(to.to_string()),
        min_amount_minor: None,
        max_amount_minor: None,
        weekdays: vec![],
        sort: Sort::Newest,
        page: 0,
        page_size: PAGE_SIZE,
    }
}

fn assert_every_row_lands_on_one_day_inside_its_month(conn: &Connection) {
    let rows: i64 = conn
        .query_row("SELECT COUNT(*) FROM expenses", [], |row| row.get(0))
        .unwrap();
    for id in ZONES {
        let zone = DeviceZone::parse(id).unwrap();
        let mut placed = 0;
        for (from, to) in months() {
            let filter = query(from, to);
            let listed = store::read::expenses::list(conn, &filter, &zone)
                .unwrap()
                .total;
            let days = store::read::expenses::day_summaries(conn, &filter, &zone).unwrap();
            let summed: u32 = days.iter().map(|day| day.count + day.transfer_count).sum();
            assert_eq!(listed, summed, "{id} {from}");
            for day in &days {
                let date = NaiveDate::parse_from_str(&day.date, "%Y-%m-%d").unwrap();
                assert_eq!(
                    (date.year(), date.month()),
                    (from.year(), from.month()),
                    "{id} {}",
                    day.date
                );
            }
            placed += i64::from(listed);
        }
        assert_eq!(placed, rows, "{id}");
    }
}

#[test]
fn every_v7_fixture_row_lands_on_one_device_zone_day_inside_its_month_in_every_zone() {
    let conn = Connection::open_with_flags(
        fixture("synthetic-v7.db"),
        rusqlite::OpenFlags::SQLITE_OPEN_READ_ONLY,
    )
    .unwrap();
    assert_every_row_lands_on_one_day_inside_its_month(&conn);
}

#[test]
fn every_migrated_v5_fixture_row_lands_on_one_device_zone_day_inside_its_month_in_every_zone() {
    let conn = migrated_copy("synthetic-v5.db");
    assert_every_row_lands_on_one_day_inside_its_month(&conn);
}
