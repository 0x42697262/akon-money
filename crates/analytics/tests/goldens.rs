use std::fs;
use std::path::PathBuf;

use analytics::drill::{category_series, compare_tags, CompareTag};
use analytics::inflation::lifestyle_inflation;
use analytics::input::{Expense, TagRef};
use analytics::normalize::{filter_by_date_range, LocalZone};
use analytics::overview::{month_pace, overview, Period};
use analytics::report::analyze;
use serde::Serialize;
use serde_json::Value;

const FIXTURES_DIR: &str = "../../tests/fixtures";
const EXPENSES_FILE: &str = "synthetic-expenses.json";
const TAGS_FILE: &str = "synthetic-tags.json";
const GOLDENS_DIR: &str = "goldens";
const MANILA_OFFSET_MINUTES: i32 = 480;
const RELATIVE_TOLERANCE: f64 = 1e-9;
const ABSOLUTE_TOLERANCE: f64 = 1e-9;

const LAST_DAY: &str = "2026-11-14";
const THIS_MONTH_FROM: &str = "2026-11-01";
const LAST_90_DAYS_FROM: &str = "2026-08-17";
const YEAR_2025_FROM: &str = "2025-01-01";
const YEAR_2025_TO: &str = "2025-12-31";
const INCOME_BEFORE: f64 = 45_000.0;
const INCOME_NOW: f64 = 52_000.0;
const COMPARED_TAG_NAMES: [&str; 3] = ["Daily Food", "Coffee", "Grocery"];

fn fixtures_dir() -> PathBuf {
    PathBuf::from(env!("CARGO_MANIFEST_DIR")).join(FIXTURES_DIR)
}

fn expenses() -> Vec<Expense> {
    serde_json::from_str(&fs::read_to_string(fixtures_dir().join(EXPENSES_FILE)).unwrap()).unwrap()
}

fn compared_tags() -> Vec<CompareTag> {
    let tags: Vec<TagRef> =
        serde_json::from_str(&fs::read_to_string(fixtures_dir().join(TAGS_FILE)).unwrap()).unwrap();
    COMPARED_TAG_NAMES
        .iter()
        .map(|name| {
            let tag = tags.iter().find(|tag| tag.name == *name).unwrap();
            CompareTag { id: tag.id, name: tag.name.clone(), color: tag.color.clone() }
        })
        .collect()
}

fn zone() -> LocalZone {
    LocalZone::from_offset_minutes(MANILA_OFFSET_MINUTES).unwrap()
}

fn golden(name: &str) -> Value {
    let path = fixtures_dir().join(GOLDENS_DIR).join(format!("{name}.json"));
    serde_json::from_str(&fs::read_to_string(path).unwrap()).unwrap()
}

fn numbers_match(left: f64, right: f64) -> bool {
    let difference = (left - right).abs();
    difference <= ABSOLUTE_TOLERANCE || difference <= RELATIVE_TOLERANCE * left.abs().max(right.abs())
}

fn first_difference(path: &str, actual: &Value, expected: &Value) -> Option<String> {
    match (actual, expected) {
        (Value::Number(left), Value::Number(right)) => {
            let (left, right) = (left.as_f64().unwrap(), right.as_f64().unwrap());
            (!numbers_match(left, right)).then(|| format!("{path}: {left} != {right}"))
        }
        (Value::Array(left), Value::Array(right)) => {
            if left.len() != right.len() {
                return Some(format!("{path}: length {} != {}", left.len(), right.len()));
            }
            left.iter()
                .zip(right)
                .enumerate()
                .find_map(|(index, (left, right))| first_difference(&format!("{path}[{index}]"), left, right))
        }
        (Value::Object(left), Value::Object(right)) => {
            let mut left_keys: Vec<&String> = left.keys().collect();
            let mut right_keys: Vec<&String> = right.keys().collect();
            left_keys.sort();
            right_keys.sort();
            if left_keys != right_keys {
                return Some(format!("{path}: keys {left_keys:?} != {right_keys:?}"));
            }
            right_keys
                .into_iter()
                .find_map(|key| first_difference(&format!("{path}.{key}"), &left[key], &right[key]))
        }
        _ => (actual != expected).then(|| format!("{path}: {actual} != {expected}")),
    }
}

fn assert_golden<T: Serialize>(name: &str, actual: &T) {
    let actual = serde_json::to_value(actual).unwrap();
    if let Some(difference) = first_difference(name, &actual, &golden(name)) {
        panic!("{difference}");
    }
}

fn within(records: &[Expense], from: &str, to: &str) -> Vec<Expense> {
    filter_by_date_range(records, from, to, zone())
}

#[test]
fn analyze_all() {
    assert_golden("analyze-all", &analyze(&expenses(), zone()));
}

#[test]
fn analyze_this_month() {
    assert_golden("analyze-this-month", &analyze(&within(&expenses(), THIS_MONTH_FROM, LAST_DAY), zone()));
}

#[test]
fn analyze_last_90_days() {
    assert_golden("analyze-last-90-days", &analyze(&within(&expenses(), LAST_90_DAYS_FROM, LAST_DAY), zone()));
}

#[test]
fn analyze_2025() {
    assert_golden("analyze-2025", &analyze(&within(&expenses(), YEAR_2025_FROM, YEAR_2025_TO), zone()));
}

#[test]
fn lifestyle_inflation_all() {
    assert_golden("lifestyle-inflation-all", &lifestyle_inflation(&expenses(), INCOME_NOW / INCOME_BEFORE, zone()));
}

#[test]
fn lifestyle_inflation_2025() {
    let records = within(&expenses(), YEAR_2025_FROM, YEAR_2025_TO);
    assert_golden("lifestyle-inflation-2025", &lifestyle_inflation(&records, INCOME_NOW / INCOME_BEFORE, zone()));
}

#[test]
fn category_series_daily_food() {
    assert_golden("category-series-daily-food", &category_series(&expenses(), "Daily Food", zone()));
}

#[test]
fn category_series_coffee() {
    assert_golden("category-series-coffee", &category_series(&expenses(), "Coffee", zone()));
}

#[test]
fn compare_tags_all() {
    assert_golden("compare-tags-all", &compare_tags(&expenses(), &compared_tags(), zone()));
}

#[test]
fn compare_tags_2025() {
    let records = within(&expenses(), YEAR_2025_FROM, YEAR_2025_TO);
    assert_golden("compare-tags-2025", &compare_tags(&records, &compared_tags(), zone()));
}

#[test]
fn tolerance_still_catches_real_differences() {
    assert!(!numbers_match(100.0, 100.01));
    assert!(numbers_match(0.1 + 0.2, 0.3));
}

fn day(text: &str) -> chrono::NaiveDate {
    analytics::calendar::parse_date(text).unwrap()
}

#[test]
fn overview_of_the_fixture_month_has_history_and_highlights() {
    let period = Period { from: day(THIS_MONTH_FROM), to: day("2026-11-30") };
    let result = overview(&expenses(), period, day(LAST_DAY), zone());

    assert_eq!(result.days, 14);
    assert!(result.total > 0.0);
    assert!(result.categories.iter().all(|category| category.baseline.is_some()));
    assert!(!result.highlights.is_empty());
}

#[test]
fn month_pace_of_the_fixture_compares_with_october() {
    let pace = month_pace(&expenses(), day(LAST_DAY), zone());

    assert_eq!(pace.month, "2026-11");
    assert!(pace.previous_total.is_some_and(|total| total > pace.spent));
    assert!(pace.change_vs_previous_pct.is_some());
}
