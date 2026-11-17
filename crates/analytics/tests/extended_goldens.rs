mod common;

use analytics::extended::{extended_metrics, ExtendedOptions, ExtendedReport, ProjectionMethod};
use common::{assert_matches, expenses, golden, zone};

const IMPULSE_THRESHOLD: f64 = 500.0;
const IMPULSE_CATEGORIES: [&str; 3] = ["Daily Food", "Coffee", "Snacks"];

fn report(options: ExtendedOptions) -> ExtendedReport {
    extended_metrics(&expenses(), &options, zone())
}

fn assert_section(name: &str, options: ExtendedOptions, key: &str) {
    let actual = serde_json::to_value(report(options)).unwrap();
    assert_matches(&format!("{name}.{key}"), &actual[key], &golden(name)[key]);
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
