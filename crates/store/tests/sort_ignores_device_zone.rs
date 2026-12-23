#![allow(clippy::unwrap_used, clippy::expect_used)]

use chrono::{DateTime, Utc};
use rusqlite::Connection;
use store::models::{ExpenseQuery, NewExpense, Sort};

const DEVICE_ZONE_WITH_A_FALL_BACK_HOUR: &str = "EST5EDT,M3.2.0,M11.1.0";
const DEVICE_ZONE_ID: &str = "America/New_York";
const EARLIER_INSTANT_IN_THE_REPEATED_HOUR: &str = "2026-11-01T01:30:00-04:00";
const LATER_INSTANT_IN_THE_REPEATED_HOUR: &str = "2026-11-01T01:10:00-05:00";
const PAGE_SIZE: u32 = 20;
const FIXED_NOW: &str = "2026-11-14T03:04:05+00:00";

fn fixed_now() -> DateTime<Utc> {
    FIXED_NOW.parse().unwrap()
}

fn expense(amount_minor: u64, spent_at: &str) -> NewExpense {
    NewExpense { amount_minor, spent_at: spent_at.into(), ..Default::default() }
}

fn query(sort: Sort) -> ExpenseQuery {
    ExpenseQuery {
        search: None,
        tag_ids: vec![],
        exclude_tag_ids: vec![],
        from: None,
        to: None,
        min_amount_minor: None,
        max_amount_minor: None,
        weekdays: vec![],
        sort,
        page: 0,
        page_size: PAGE_SIZE,
    }
}

#[test]
fn newest_and_oldest_follow_the_instant_even_across_a_device_zone_fall_back() {
    std::env::set_var("TZ", DEVICE_ZONE_WITH_A_FALL_BACK_HOUR);
    let mut conn = Connection::open_in_memory().unwrap();
    store::db::migrate(&conn, fixed_now()).unwrap();
    store::write::expenses::create(&mut conn, &expense(100, EARLIER_INSTANT_IN_THE_REPEATED_HOUR), fixed_now())
        .unwrap();
    store::write::expenses::create(&mut conn, &expense(200, LATER_INSTANT_IN_THE_REPEATED_HOUR), fixed_now()).unwrap();

    let amounts = |sort: Sort| -> Vec<i64> {
        store::read::expenses::list(&conn, &query(sort), &zone::DeviceZone::parse(DEVICE_ZONE_ID).unwrap())
            .unwrap()
            .items
            .iter()
            .map(|item| item.amount_minor)
            .collect()
    };
    assert_eq!(amounts(Sort::Newest), vec![200, 100]);
    assert_eq!(amounts(Sort::Oldest), vec![100, 200]);
    let everything: Vec<i64> =
        store::read::expenses::all(&conn).unwrap().iter().map(|item| item.amount_minor).collect();
    assert_eq!(everything, vec![200, 100]);
}
