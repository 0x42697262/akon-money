#![allow(clippy::unwrap_used, clippy::expect_used)]

mod common;

use analytics::extended::{extended_metrics, ExtendedOptions, ExtendedReport, ProjectionMethod};
use common::render::golden_view;
use common::{assert_matches, expenses, golden, transaction_money, zone};
use serde_json::{Map, Value};

const LAST_90_DAYS_FROM: &str = "2026-08-17";
const LAST_DAY: &str = "2026-11-14";
const IMPULSE_THRESHOLD: f64 = 500.0;
const IMPULSE_CATEGORIES: [&str; 3] = ["Daily Food", "Coffee", "Snacks"];
const PROJECTION_SECTIONS: [&str; 3] = ["projection", "scenarios", "insights"];
const IMPULSE_SECTIONS: [&str; 2] = ["impulse", "insights"];

fn report(options: ExtendedOptions) -> ExtendedReport {
    extended_metrics(&expenses(), &options, zone())
}

fn sections(report: &ExtendedReport, keys: &[&str]) -> Value {
    let full = golden_view(report);
    let picked: Map<String, Value> = keys.iter().map(|key| (key.to_string(), full[*key].clone())).collect();
    Value::Object(picked)
}

fn assert_section(name: &str, options: ExtendedOptions, key: &str) {
    let actual = golden_view(&report(options));
    assert_matches(&format!("{name}.{key}"), &actual[key], &golden(name)[key], transaction_money);
}

fn assert_golden(name: &str, actual: &Value) {
    assert_matches(name, actual, &golden(name), transaction_money);
}

fn assert_weighted_section(key: &str) {
    assert_section("extended-weighted", ExtendedOptions::default(), key);
}

fn method_options(projection_method: ProjectionMethod) -> ExtendedOptions {
    ExtendedOptions { projection_method, ..ExtendedOptions::default() }
}

fn impulse_options() -> ExtendedOptions {
    ExtendedOptions {
        impulse_threshold: Some(IMPULSE_THRESHOLD),
        impulse_categories: IMPULSE_CATEGORIES.iter().map(|name| name.to_string()).collect(),
        ..ExtendedOptions::default()
    }
}

#[test]
fn weighted_transactions() {
    assert_weighted_section("transactions");
}

#[test]
fn weighted_z_score() {
    assert_weighted_section("zScore");
}

#[test]
fn weighted_rolling() {
    assert_weighted_section("rolling");
}

#[test]
fn weighted_impulse() {
    assert_weighted_section("impulse");
}

#[test]
fn impulse_food_500_impulse() {
    assert_section("extended-impulse-food-500", impulse_options(), "impulse");
}

#[test]
fn weighted_momentum() {
    assert_weighted_section("momentum");
}

#[test]
fn weighted_projection() {
    assert_weighted_section("projection");
}

#[test]
fn trailing_projection() {
    assert_section("extended-trailing", method_options(ProjectionMethod::Trailing), "projection");
}

#[test]
fn linear_projection() {
    assert_section("extended-linear", method_options(ProjectionMethod::Linear), "projection");
}

#[test]
fn weighted_year_end() {
    assert_weighted_section("yearEnd");
}

#[test]
fn weighted_scenarios() {
    assert_weighted_section("scenarios");
}

#[test]
fn trailing_scenarios() {
    assert_section("extended-trailing", method_options(ProjectionMethod::Trailing), "scenarios");
}

#[test]
fn linear_scenarios() {
    assert_section("extended-linear", method_options(ProjectionMethod::Linear), "scenarios");
}

#[test]
fn weighted_insights() {
    assert_weighted_section("insights");
}

#[test]
fn extended_weighted() {
    assert_golden("extended-weighted", &golden_view(&report(ExtendedOptions::default())));
}

#[test]
fn extended_trailing() {
    let report = report(method_options(ProjectionMethod::Trailing));
    assert_golden("extended-trailing", &sections(&report, &PROJECTION_SECTIONS));
}

#[test]
fn extended_linear() {
    let report = report(method_options(ProjectionMethod::Linear));
    assert_golden("extended-linear", &sections(&report, &PROJECTION_SECTIONS));
}

#[test]
fn extended_last_90_days() {
    let report = report(ExtendedOptions {
        from: LAST_90_DAYS_FROM.into(),
        to: LAST_DAY.into(),
        ..ExtendedOptions::default()
    });
    assert_golden("extended-last-90-days", &golden_view(&report));
}

#[test]
fn extended_impulse_food_500() {
    let report = report(impulse_options());
    assert_golden("extended-impulse-food-500", &sections(&report, &IMPULSE_SECTIONS));
}
