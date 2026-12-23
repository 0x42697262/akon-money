#![allow(dead_code)]

pub mod render;

use std::fs;
use std::path::PathBuf;

use analytics::input::Expense;
use analytics::money::major_to_minor;
use analytics::normalize::LocalZone;
use serde::Serialize;
use serde_json::Value;

const FIXTURES_DIR: &str = "../../tests/fixtures";
const EXPENSES_FILE: &str = "synthetic-expenses.json";
const GOLDENS_DIR: &str = "goldens";
const MANILA_OFFSET_MINUTES: i32 = 480;
const RELATIVE_TOLERANCE: f64 = 1e-9;
const ABSOLUTE_TOLERANCE: f64 = 1e-9;
const GOLDEN_EXPONENT: u32 = 2;
const MATRIX_SEGMENT: &str = ".matrix.";

pub const REPORT_MONEY_KEYS: [&str; 25] = [
    "total_outflows",
    "true_spending",
    "avg_per_transaction",
    "avg_per_active_day",
    "avg_daily_over_range",
    "median",
    "p25",
    "p75",
    "p90",
    "p95",
    "total",
    "avg_per_tx",
    "avg_per_day",
    "abs_change",
    "amount",
    "avg7",
    "avg30",
    "monthly_avg_all",
    "monthly_avg_active",
    "first_half_avg",
    "second_half_avg",
    "slope_per_month",
    "values",
    "avg",
    "grandTotal",
];

pub type MoneyPath = fn(&str) -> bool;

pub fn no_money(_: &str) -> bool {
    false
}

fn field_of(path: &str) -> &str {
    let last = path.rsplit('.').next().unwrap_or(path);
    last.split('[').next().unwrap_or(last)
}

pub fn report_money(path: &str) -> bool {
    path.contains(MATRIX_SEGMENT) || REPORT_MONEY_KEYS.contains(&field_of(path))
}

pub fn transaction_money(path: &str) -> bool {
    path.contains(".transactions[") && field_of(path) == "amount"
}

pub fn fixtures_dir() -> PathBuf {
    PathBuf::from(env!("CARGO_MANIFEST_DIR")).join(FIXTURES_DIR)
}

pub fn expenses() -> Vec<Expense> {
    serde_json::from_str(&fs::read_to_string(fixtures_dir().join(EXPENSES_FILE)).unwrap()).unwrap()
}

pub fn zone() -> &'static LocalZone {
    static ZONE: std::sync::LazyLock<LocalZone> =
        std::sync::LazyLock::new(|| LocalZone::from_offset_minutes(MANILA_OFFSET_MINUTES).unwrap());
    &ZONE
}

pub fn golden(name: &str) -> Value {
    let path = fixtures_dir()
        .join(GOLDENS_DIR)
        .join(format!("{name}.json"));
    serde_json::from_str(&fs::read_to_string(path).unwrap()).unwrap()
}

pub fn numbers_match(left: f64, right: f64) -> bool {
    let difference = (left - right).abs();
    difference <= ABSOLUTE_TOLERANCE
        || difference <= RELATIVE_TOLERANCE * left.abs().max(right.abs())
}

fn money_difference(path: &str, actual: &Value, expected: &Value) -> Option<String> {
    let Some(minor) = actual.as_i64() else {
        return Some(format!(
            "{path}: money must be integer minor units, got {}",
            brief(actual)
        ));
    };
    let expected_minor = major_to_minor(expected.as_f64().unwrap(), GOLDEN_EXPONENT);
    (minor != expected_minor)
        .then(|| format!("{path}: {minor} != {expected_minor} (golden {expected})"))
}

pub fn first_difference(
    path: &str,
    actual: &Value,
    expected: &Value,
    money: MoneyPath,
) -> Option<String> {
    match (actual, expected) {
        (_, Value::Number(_)) if money(path) => money_difference(path, actual, expected),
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
                .find_map(|(index, (left, right))| {
                    first_difference(&format!("{path}[{index}]"), left, right, money)
                })
        }
        (Value::Object(left), Value::Object(right)) => {
            let mut left_keys: Vec<&String> = left.keys().collect();
            let mut right_keys: Vec<&String> = right.keys().collect();
            left_keys.sort();
            right_keys.sort();
            if left_keys != right_keys {
                return Some(format!("{path}: keys {left_keys:?} != {right_keys:?}"));
            }
            right_keys.into_iter().find_map(|key| {
                first_difference(&format!("{path}.{key}"), &left[key], &right[key], money)
            })
        }
        _ => (actual != expected)
            .then(|| format!("{path}: {} != {}", brief(actual), brief(expected))),
    }
}

fn brief(value: &Value) -> String {
    const MAX_CHARS: usize = 160;
    value.to_string().chars().take(MAX_CHARS).collect()
}

pub fn assert_matches(path: &str, actual: &Value, expected: &Value, money: MoneyPath) {
    if let Some(difference) = first_difference(path, actual, expected, money) {
        panic!("{difference}");
    }
}

pub fn assert_golden<T: Serialize>(name: &str, actual: &T, money: MoneyPath) {
    assert_matches(
        name,
        &serde_json::to_value(actual).unwrap(),
        &golden(name),
        money,
    );
}
