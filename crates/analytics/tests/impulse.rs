#![allow(clippy::unwrap_used, clippy::expect_used)]

mod common;

use analytics::extended::{extended_metrics, ExtendedOptions};
use analytics::impulse::{report, ImpulseOptions};
use analytics::input::TagRef;
use analytics::tag_defaults::{tag_ids_named, IMPULSE_PRONE_TAG_NAMES};
use common::{expenses, zone};

const LAST_90_DAYS_FROM: &str = "2026-08-17";
const LAST_DAY: &str = "2026-11-14";

fn tags() -> Vec<TagRef> {
    let mut tags: Vec<TagRef> = expenses().into_iter().flat_map(|expense| expense.tags).collect();
    tags.sort_by_key(|tag| tag.id);
    tags.dedup_by_key(|tag| tag.id);
    tags
}

#[test]
fn auto_is_the_ported_whole_history_line_in_every_period() {
    let records = expenses();
    let ported = extended_metrics(&records, &ExtendedOptions::default(), zone()).impulse;
    let all = report(&records, &tags(), &ImpulseOptions::default(), zone());
    assert_eq!(all.auto_threshold_minor, (ported.default_threshold * 100.0).round() as i64);
    let clipped = ImpulseOptions { from: LAST_90_DAYS_FROM.into(), to: LAST_DAY.into(), ..ImpulseOptions::default() };
    let clipped = report(&records, &tags(), &clipped, zone());
    assert_eq!(clipped.auto_threshold_minor, all.auto_threshold_minor);
    assert!(clipped.transaction_count < all.transaction_count);
}

#[test]
fn the_synthetic_data_uses_all_seven_default_tags_and_every_small_extra_lands_in_a_weekday() {
    let records = expenses();
    let result = report(&records, &tags(), &ImpulseOptions::default(), zone());
    assert!(result.uses_default_tags);
    assert_eq!(result.tag_ids.len(), IMPULSE_PRONE_TAG_NAMES.len());
    assert_eq!(result.tag_ids, tag_ids_named(&tags(), &IMPULSE_PRONE_TAG_NAMES));
    assert!(result.period_count > 0);
    assert_eq!(result.weekdays.iter().map(|day| day.count).sum::<usize>(), result.period_count);
    let timed: usize = result.heat.iter().map(|cell| cell.count).sum();
    assert_eq!(timed + result.untimed_count, result.period_count);
    assert!(result.untimed_count > 0);
    assert_eq!(result.current.as_ref().map(|month| month.month.as_str()), Some("2026-11"));
    assert_eq!(result.previous.as_ref().map(|month| month.month.as_str()), Some("2026-10"));
    assert_eq!(result.months.iter().map(|month| month.small_count).sum::<usize>(), result.period_count);
}
