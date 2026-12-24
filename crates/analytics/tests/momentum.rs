#![allow(clippy::unwrap_used, clippy::expect_used)]

mod common;

use analytics::extended::{extended_metrics, ExtendedOptions};
use analytics::momentum::{report, MomentumOptions, MomentumVerdict};
use chrono::NaiveDate;
use common::{expenses, zone};

const AFTER_LAST_DAY: &str = "2026-12-31";
const LAST_90_DAYS_FROM: &str = "2026-08-17";
const LAST_DAY: &str = "2026-11-14";

fn today() -> NaiveDate {
    NaiveDate::parse_from_str(AFTER_LAST_DAY, "%Y-%m-%d").unwrap()
}

#[test]
fn default_options_pick_the_same_events_and_line_as_the_ported_report() {
    let records = expenses();
    let ported = extended_metrics(&records, &ExtendedOptions::default(), zone()).momentum;
    let fresh = report(&records, &MomentumOptions::default(), today(), zone());
    let ported_ids: Vec<i64> = ported.events.iter().map(|event| event.id).collect();
    let fresh_ids: Vec<i64> = fresh.events.iter().map(|event| event.id).collect();
    assert!(!fresh_ids.is_empty());
    assert_eq!(fresh_ids, ported_ids);
    assert_eq!(fresh.threshold_minor, (ported.large_threshold * 100.0).ceil() as i64);
}

#[test]
fn a_clipped_period_matches_the_ported_line_and_counts_every_event() {
    let records = expenses();
    let options = ExtendedOptions { from: LAST_90_DAYS_FROM.into(), to: LAST_DAY.into(), ..ExtendedOptions::default() };
    let ported = extended_metrics(&records, &options, zone()).momentum;
    let fresh_options =
        MomentumOptions { from: LAST_90_DAYS_FROM.into(), to: LAST_DAY.into(), ..MomentumOptions::default() };
    let fresh = report(&records, &fresh_options, today(), zone());
    assert_eq!(fresh.events.len(), ported.events.len());
    assert_eq!(fresh.counted_count, fresh.events.len());
    assert_eq!(fresh.still_counting_count, 0);
    assert_ne!(fresh.verdict, MomentumVerdict::NotEnough);
    assert_eq!(fresh.bins.iter().map(|bin| bin.count).sum::<usize>(), fresh.counted_count);
}
