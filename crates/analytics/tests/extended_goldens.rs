mod common;

use analytics::extended::{extended_metrics, ExtendedOptions, ExtendedReport};
use common::{assert_matches, expenses, golden, zone};

fn report(options: ExtendedOptions) -> ExtendedReport {
    extended_metrics(&expenses(), &options, zone())
}

fn assert_weighted_section(key: &str) {
    let actual = serde_json::to_value(report(ExtendedOptions::default())).unwrap();
    assert_matches(&format!("extended-weighted.{key}"), &actual[key], &golden("extended-weighted")[key]);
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
