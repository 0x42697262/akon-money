#![allow(dead_code)]

use std::fs;
use std::path::PathBuf;

use analytics::input::Expense;
use analytics::normalize::LocalZone;
use serde::Serialize;
use serde_json::Value;

const FIXTURES_DIR: &str = "../../tests/fixtures";
const EXPENSES_FILE: &str = "synthetic-expenses.json";
const GOLDENS_DIR: &str = "goldens";
const MANILA_OFFSET_MINUTES: i32 = 480;
const RELATIVE_TOLERANCE: f64 = 1e-9;
const ABSOLUTE_TOLERANCE: f64 = 1e-9;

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
    let path = fixtures_dir().join(GOLDENS_DIR).join(format!("{name}.json"));
    serde_json::from_str(&fs::read_to_string(path).unwrap()).unwrap()
}

pub fn numbers_match(left: f64, right: f64) -> bool {
    let difference = (left - right).abs();
    difference <= ABSOLUTE_TOLERANCE || difference <= RELATIVE_TOLERANCE * left.abs().max(right.abs())
}

pub fn first_difference(path: &str, actual: &Value, expected: &Value) -> Option<String> {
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
        _ => (actual != expected).then(|| format!("{path}: {} != {}", brief(actual), brief(expected))),
    }
}

fn brief(value: &Value) -> String {
    const MAX_CHARS: usize = 160;
    value.to_string().chars().take(MAX_CHARS).collect()
}

pub fn assert_matches(path: &str, actual: &Value, expected: &Value) {
    if let Some(difference) = first_difference(path, actual, expected) {
        panic!("{difference}");
    }
}

pub fn assert_golden<T: Serialize>(name: &str, actual: &T) {
    assert_matches(name, &serde_json::to_value(actual).unwrap(), &golden(name));
}
