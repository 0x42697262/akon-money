//! Momentum: spending in the week after each big purchase against a normal week, in minor units.

use std::collections::{HashMap, HashSet};

use chrono::NaiveDate;
use serde::Serialize;

use crate::calendar::day_index_of;
use crate::constants::{
    DAYS_PER_WEEK, MOMENTUM_BIN_BOUNDS, MOMENTUM_HIGH_RATIO, MOMENTUM_LARGE_FLOOR, MOMENTUM_LOW_RATIO,
    MOMENTUM_MIN_COUNTED, NEUTRAL_RATIO, P90, PERCENT,
};
use crate::extended::{descending, iso_from_day_index};
use crate::input::Expense;
use crate::money::{major_to_minor, minor_scale, report_exponent, round_minor, total_minor};
use crate::normalize::{normalize, LocalZone, Txn};
use crate::ordered::OrderedMap;
use crate::stats::{mean, percentile};

#[derive(Debug, Clone, Default, PartialEq, Eq)]
pub struct MomentumOptions {
    pub threshold_minor: Option<i64>,
    pub excluded_tag_ids: Vec<i64>,
    pub from: String,
    pub to: String,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize)]
pub enum MomentumVerdict {
    Busier,
    Quieter,
    Same,
    NotEnough,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize)]
pub struct MomentumDay {
    pub date: String,
    pub total_minor: i64,
    pub other_big_minor: i64,
    pub future: bool,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize)]
pub struct MomentumOther {
    pub id: i64,
    pub date: String,
    pub amount_minor: i64,
    pub tag_id: Option<i64>,
    pub category: String,
    pub color: String,
}

#[derive(Debug, Clone, PartialEq, Serialize)]
pub struct MomentumEvent {
    pub id: i64,
    pub date: String,
    pub amount_minor: i64,
    pub tag_id: Option<i64>,
    pub category: String,
    pub color: String,
    pub tags: Vec<String>,
    pub before_total_minor: i64,
    pub after_total_minor: i64,
    pub baseline_week_minor: i64,
    pub ratio: f64,
    pub still_counting: bool,
    pub days_elapsed: i64,
    pub before: Vec<MomentumDay>,
    pub after: Vec<MomentumDay>,
    pub others: Vec<MomentumOther>,
    pub others_total_minor: i64,
}

#[derive(Debug, Clone, PartialEq, Serialize)]
pub struct MomentumBin {
    pub min_ratio: Option<f64>,
    pub max_ratio: Option<f64>,
    pub count: usize,
}

#[derive(Debug, Clone, PartialEq, Serialize)]
pub struct MomentumCategory {
    pub tag_id: Option<i64>,
    pub category: String,
    pub color: String,
    pub count: usize,
    pub average_ratio: f64,
}

#[derive(Debug, Clone, PartialEq, Serialize)]
pub struct MomentumRules {
    pub floor_minor: i64,
    pub top_percent: f64,
    pub busier_at: f64,
    pub quieter_at: f64,
    pub min_counted: usize,
    pub window_days: i64,
}

#[derive(Debug, Clone, PartialEq, Serialize)]
pub struct Momentum {
    pub rules: MomentumRules,
    pub verdict: MomentumVerdict,
    pub average_ratio: f64,
    pub change_pct: f64,
    pub threshold_minor: i64,
    pub auto_threshold_minor: i64,
    pub normal_week_minor: i64,
    pub normal_day_minor: i64,
    pub transaction_count: usize,
    pub counted_count: usize,
    pub still_counting_count: usize,
    pub events: Vec<MomentumEvent>,
    pub bins: Vec<MomentumBin>,
    pub by_category: Vec<MomentumCategory>,
}

struct Scope<'a> {
    txns: Vec<Txn>,
    excluded: HashSet<i64>,
    tags: HashMap<i64, &'a Expense>,
}

impl Scope<'_> {
    fn can_be_event(&self, txn: &Txn) -> bool {
        !self.excluded.contains(&txn.id)
    }

    fn tag_id(&self, id: i64) -> Option<i64> {
        self.tags.get(&id).and_then(|expense| expense.tags.first()).map(|tag| tag.id)
    }

    fn tag_names(&self, id: i64) -> Vec<String> {
        self.tags.get(&id).map(|expense| expense.tags.iter().map(|tag| tag.name.clone()).collect()).unwrap_or_default()
    }
}

fn scope<'a>(records: &'a [Expense], excluded_tag_ids: &[i64], zone: &LocalZone) -> Scope<'a> {
    let excluded = records
        .iter()
        .filter(|expense| expense.tags.iter().any(|tag| excluded_tag_ids.contains(&tag.id)))
        .map(|expense| expense.id)
        .collect();
    let tags = records.iter().map(|expense| (expense.id, expense)).collect();
    let txns = normalize(records, zone).into_iter().filter(|txn| txn.is_spending).collect();
    Scope { txns, excluded, tags }
}

fn in_period(txn: &Txn, options: &MomentumOptions) -> bool {
    (options.from.is_empty() || txn.date.as_str() >= options.from.as_str())
        && (options.to.is_empty() || txn.date.as_str() <= options.to.as_str())
}

fn rules(exponent: u32) -> MomentumRules {
    MomentumRules {
        floor_minor: major_to_minor(MOMENTUM_LARGE_FLOOR, exponent),
        top_percent: PERCENT - P90,
        busier_at: MOMENTUM_HIGH_RATIO,
        quieter_at: MOMENTUM_LOW_RATIO,
        min_counted: MOMENTUM_MIN_COUNTED,
        window_days: DAYS_PER_WEEK,
    }
}

fn auto_threshold(amounts: &[f64], floor_minor: i64) -> i64 {
    floor_minor.max(round_minor(percentile(amounts, P90)))
}

fn verdict_for(counted: usize, average_ratio: f64) -> MomentumVerdict {
    match average_ratio {
        _ if counted < MOMENTUM_MIN_COUNTED => MomentumVerdict::NotEnough,
        _ if average_ratio >= MOMENTUM_HIGH_RATIO => MomentumVerdict::Busier,
        _ if average_ratio <= MOMENTUM_LOW_RATIO => MomentumVerdict::Quieter,
        _ => MomentumVerdict::Same,
    }
}

fn other_of(scope: &Scope, txn: &Txn) -> MomentumOther {
    MomentumOther {
        id: txn.id,
        date: txn.date.clone(),
        amount_minor: txn.amount,
        tag_id: scope.tag_id(txn.id),
        category: txn.category.clone(),
        color: txn.color.clone(),
    }
}

struct Lookup<'a> {
    totals: HashMap<i64, i64>,
    big_by_day: HashMap<i64, Vec<&'a Txn>>,
    today: i64,
    normal_week: f64,
    one_major: f64,
}

impl Lookup<'_> {
    fn total(&self, day: i64) -> i64 {
        self.totals.get(&day).copied().unwrap_or_default()
    }

    fn before(&self, day: i64) -> Vec<MomentumDay> {
        (day.saturating_sub(DAYS_PER_WEEK)..day)
            .map(|index| MomentumDay {
                date: iso_from_day_index(index),
                total_minor: self.total(index),
                other_big_minor: 0,
                future: index > self.today,
            })
            .collect()
    }

    fn event(&self, scope: &Scope, txn: &Txn) -> MomentumEvent {
        let before = self.before(txn.day_index);
        let mut others = Vec::new();
        let after: Vec<MomentumDay> = (txn.day_index.saturating_add(1)..=txn.day_index.saturating_add(DAYS_PER_WEEK))
            .map(|index| {
                let day_others: Vec<&&Txn> = self
                    .big_by_day
                    .get(&index)
                    .map(|bigs| bigs.iter().filter(|other| other.id != txn.id).collect())
                    .unwrap_or_default();
                let other_big_minor = total_minor(day_others.iter().map(|other| other.amount));
                others.extend(day_others.iter().map(|other| other_of(scope, other)));
                let future = index > self.today;
                let total = if future { 0 } else { self.total(index).saturating_sub(other_big_minor) };
                MomentumDay { date: iso_from_day_index(index), total_minor: total, other_big_minor, future }
            })
            .collect();
        let before_total_minor = total_minor(before.iter().map(|day| day.total_minor));
        let after_total_minor = total_minor(after.iter().map(|day| day.total_minor));
        let baseline = [self.normal_week, before_total_minor as f64]
            .into_iter()
            .find(|value| *value != 0.0 && !value.is_nan())
            .unwrap_or(self.one_major);
        let days_elapsed = self.today.saturating_sub(txn.day_index).clamp(0, DAYS_PER_WEEK);
        MomentumEvent {
            id: txn.id,
            date: txn.date.clone(),
            amount_minor: txn.amount,
            tag_id: scope.tag_id(txn.id),
            category: txn.category.clone(),
            color: txn.color.clone(),
            tags: scope.tag_names(txn.id),
            before_total_minor,
            after_total_minor,
            baseline_week_minor: round_minor(baseline),
            ratio: after_total_minor as f64 / baseline,
            still_counting: days_elapsed < DAYS_PER_WEEK,
            days_elapsed,
            before,
            after,
            others_total_minor: total_minor(others.iter().map(|other| other.amount_minor)),
            others,
        }
    }
}

fn categories(counted: &[&MomentumEvent]) -> Vec<MomentumCategory> {
    let mut groups: OrderedMap<String, (Option<i64>, String, Vec<f64>)> = OrderedMap::new();
    for event in counted {
        groups
            .entry_or_insert_with(event.category.clone(), || (event.tag_id, event.color.clone(), Vec::new()))
            .2
            .push(event.ratio);
    }
    let mut by_category: Vec<MomentumCategory> = groups
        .into_entries()
        .into_iter()
        .map(|(category, (tag_id, color, ratios))| MomentumCategory {
            tag_id,
            category,
            color,
            count: ratios.len(),
            average_ratio: mean(&ratios),
        })
        .collect();
    by_category.sort_by(|left, right| descending(left.average_ratio, right.average_ratio));
    by_category
}

fn bins(ratios: &[f64]) -> Vec<MomentumBin> {
    MOMENTUM_BIN_BOUNDS
        .iter()
        .map(|(min_ratio, max_ratio)| MomentumBin {
            min_ratio: *min_ratio,
            max_ratio: *max_ratio,
            count: ratios
                .iter()
                .filter(|ratio| min_ratio.is_none_or(|min| **ratio >= min) && max_ratio.is_none_or(|max| **ratio < max))
                .count(),
        })
        .collect()
}

/// Momentum over the expenses in `options.from..=options.to` (empty = open), with `today` in the
/// device zone deciding which events are still counting. Windows read every spending expense.
pub fn report(records: &[Expense], options: &MomentumOptions, today: NaiveDate, zone: &LocalZone) -> Momentum {
    let exponent = report_exponent(records);
    let scope = scope(records, &options.excluded_tag_ids, zone);
    let scoped: Vec<&Txn> = scope.txns.iter().filter(|txn| in_period(txn, options)).collect();
    let eligible: Vec<f64> = scoped.iter().filter(|txn| scope.can_be_event(txn)).map(|txn| txn.amount as f64).collect();
    let rules = rules(exponent);
    let auto_threshold_minor = auto_threshold(&eligible, rules.floor_minor);
    let threshold_minor = options.threshold_minor.unwrap_or(auto_threshold_minor);
    let is_big = |txn: &Txn| scope.can_be_event(txn) && txn.amount >= threshold_minor;

    let mut totals: HashMap<i64, i64> = HashMap::new();
    let mut big_by_day: HashMap<i64, Vec<&Txn>> = HashMap::new();
    for txn in &scope.txns {
        let total = totals.entry(txn.day_index).or_insert(0);
        *total = total.saturating_add(txn.amount);
        if is_big(txn) {
            big_by_day.entry(txn.day_index).or_default().push(txn);
        }
    }

    let first_day = scoped.first().map_or(0, |txn| txn.day_index);
    let last_day = scoped.last().map_or(first_day, |txn| txn.day_index);
    let span = last_day.saturating_sub(first_day).saturating_add(1).max(1);
    let period_total = total_minor(scoped.iter().map(|txn| txn.amount));
    let big_total = total_minor(scoped.iter().filter(|txn| is_big(txn)).map(|txn| txn.amount));
    let normal_day = period_total.saturating_sub(big_total) as f64 / span as f64;
    let normal_week = normal_day * DAYS_PER_WEEK as f64;
    let lookup =
        Lookup { totals, big_by_day, today: day_index_of(today), normal_week, one_major: minor_scale(exponent) };

    let events: Vec<MomentumEvent> =
        scoped.iter().rev().filter(|txn| is_big(txn)).map(|txn| lookup.event(&scope, txn)).collect();

    let counted: Vec<&MomentumEvent> = events.iter().filter(|event| !event.still_counting).collect();
    let ratios: Vec<f64> = counted.iter().map(|event| event.ratio).collect();
    let average_ratio = if ratios.is_empty() { NEUTRAL_RATIO } else { mean(&ratios) };
    Momentum {
        rules,
        verdict: verdict_for(counted.len(), average_ratio),
        average_ratio,
        change_pct: (average_ratio - NEUTRAL_RATIO) * PERCENT,
        threshold_minor,
        auto_threshold_minor,
        normal_week_minor: round_minor(normal_week),
        normal_day_minor: round_minor(normal_day),
        transaction_count: scoped.len(),
        counted_count: counted.len(),
        still_counting_count: events.len().saturating_sub(counted.len()),
        bins: bins(&ratios),
        by_category: categories(&counted),
        events,
    }
}

#[cfg(test)]
mod tests {
    use chrono::{Duration, NaiveDate};

    use crate::input::{Expense, TagRef};
    use crate::momentum::{report, Momentum, MomentumOptions, MomentumVerdict};
    use crate::normalize::LocalZone;

    const MANILA_MINUTES: i32 = 480;
    const LUNCH: i64 = 1;
    const GADGETS: i64 = 2;
    const RENT: i64 = 3;
    const SAVINGS: i64 = 4;
    const DAILY: u64 = 100;

    fn zone() -> &'static LocalZone {
        static ZONE: std::sync::LazyLock<LocalZone> =
            std::sync::LazyLock::new(|| LocalZone::from_offset_minutes(MANILA_MINUTES).unwrap());
        &ZONE
    }

    fn day(text: &str) -> NaiveDate {
        NaiveDate::parse_from_str(text, "%Y-%m-%d").unwrap()
    }

    fn tag(id: i64) -> TagRef {
        let (name, color, is_transfer) = match id {
            LUNCH => ("Lunch", "#ff0000", false),
            GADGETS => ("Gadgets", "#00ff00", false),
            RENT => ("Rent", "#0000ff", false),
            _ => ("Savings", "#888888", true),
        };
        TagRef { id, name: name.into(), color: color.into(), category: "Test".into(), is_transfer }
    }

    fn expense(id: i64, date: NaiveDate, pesos: u64, tags: &[i64]) -> Expense {
        Expense {
            id,
            amount_minor: pesos * 100,
            currency_exponent: 2,
            spent_at: format!("{}T12:00:00+08:00", date.format("%Y-%m-%d")),
            tags: tags.iter().copied().map(tag).collect(),
            main_amount_minor: None,
            main_currency_exponent: None,
        }
    }

    fn daily(first: &str, last: &str, pesos: u64) -> Vec<Expense> {
        let start = day(first);
        let days = (day(last) - start).num_days();
        (0..=days).map(|offset| expense(1_000 + offset, start + Duration::days(offset), pesos, &[LUNCH])).collect()
    }

    fn period(from: &str, to: &str) -> MomentumOptions {
        MomentumOptions { from: from.into(), to: to.into(), ..MomentumOptions::default() }
    }

    fn run(records: &[Expense], options: &MomentumOptions, today: &str) -> Momentum {
        report(records, options, day(today), zone())
    }

    fn ids(report: &Momentum) -> Vec<i64> {
        report.events.iter().map(|event| event.id).collect()
    }

    #[test]
    fn auto_line_is_the_floor_or_the_period_p90_and_a_custom_amount_replaces_it() {
        let mut records = daily("2026-03-01", "2026-03-28", DAILY);
        records.push(expense(1, day("2026-03-10"), 5_000, &[GADGETS]));
        records.push(expense(2, day("2026-03-12"), 1_500, &[GADGETS]));
        let auto = run(&records, &period("2026-03-01", "2026-03-28"), "2026-04-30");
        assert_eq!((auto.auto_threshold_minor, auto.threshold_minor), (200_000, 200_000));
        assert_eq!(ids(&auto), [1]);

        let custom = MomentumOptions { threshold_minor: Some(150_000), ..period("2026-03-01", "2026-03-28") };
        let custom = run(&records, &custom, "2026-04-30");
        assert_eq!((custom.auto_threshold_minor, custom.threshold_minor), (200_000, 150_000));
        assert_eq!(ids(&custom), [2, 1]);
    }

    #[test]
    fn auto_line_above_the_floor_is_the_smallest_amount_at_or_over_p90() {
        let higher = Expense { amount_minor: 300_001, ..expense(2, day("2026-03-02"), 0, &[GADGETS]) };
        let records = vec![expense(1, day("2026-03-01"), 3_000, &[GADGETS]), higher];
        let result = run(&records, &period("", ""), "2026-04-30");
        assert_eq!(result.auto_threshold_minor, 300_001);
        assert_eq!(ids(&result), [2]);
    }

    #[test]
    fn auto_line_rounds_float_noise_to_the_nearest_minor_unit() {
        let start = day("2026-03-01");
        let mut records: Vec<Expense> =
            (0..11).map(|index| expense(10 + index, start + Duration::days(index), 100, &[LUNCH])).collect();
        records.push(expense(1, day("2026-03-20"), 4_000, &[GADGETS]));
        records.push(expense(2, day("2026-03-21"), 4_100, &[GADGETS]));
        records.push(expense(3, day("2026-03-22"), 4_100, &[GADGETS]));
        let result = run(&records, &period("", ""), "2026-04-30");
        assert_eq!(result.auto_threshold_minor, 407_000);
        assert_eq!(ids(&result), [3, 2]);
    }

    #[test]
    fn an_expense_with_any_left_out_tag_is_never_an_event_but_still_counts_in_days_and_the_normal_week() {
        let mut records = daily("2026-03-01", "2026-03-28", DAILY);
        records.push(expense(1, day("2026-03-12"), 5_000, &[GADGETS]));
        records.push(expense(2, day("2026-03-14"), 7_000, &[LUNCH, RENT]));
        let options = MomentumOptions { excluded_tag_ids: vec![RENT], ..period("2026-03-01", "2026-03-28") };
        let result = run(&records, &options, "2026-04-30");
        assert_eq!(ids(&result), [1]);
        let event = &result.events[0];
        assert_eq!(event.after_total_minor, 770_000);
        assert!(event.others.is_empty());
        assert_eq!(result.normal_week_minor, (2_800 + 7_000) * 100 * 7 / 28);
        assert_eq!(result.normal_day_minor, (2_800 + 7_000) * 100 / 28);
    }

    #[test]
    fn left_out_tags_do_not_raise_the_auto_line() {
        let mut records: Vec<Expense> =
            (0..10).map(|index| expense(index, day("2026-03-01") + Duration::days(index), 5_000, &[RENT])).collect();
        records.extend((10..20).map(|index| expense(index, day("2026-03-01") + Duration::days(index), 100, &[LUNCH])));
        let all = run(&records, &period("", ""), "2026-04-30");
        assert_eq!(all.auto_threshold_minor, 500_000);
        let options = MomentumOptions { excluded_tag_ids: vec![RENT], ..period("", "") };
        assert_eq!(run(&records, &options, "2026-04-30").auto_threshold_minor, 200_000);
    }

    #[test]
    fn windows_read_every_expense_even_outside_the_period() {
        let mut records = daily("2026-03-01", "2026-04-15", DAILY);
        records.push(expense(1, day("2026-03-12"), 5_000, &[GADGETS]));
        records.push(expense(2, day("2026-03-28"), 5_000, &[GADGETS]));
        let result = run(&records, &period("2026-03-10", "2026-03-31"), "2026-04-30");
        assert_eq!(ids(&result), [2, 1]);
        let early = &result.events[1];
        assert_eq!(early.before.len(), 7);
        assert_eq!(early.before.first().map(|day| day.date.as_str()), Some("2026-03-05"));
        assert_eq!(early.before_total_minor, 70_000);
        let late = &result.events[0];
        assert_eq!(late.after.last().map(|day| day.date.as_str()), Some("2026-04-04"));
        assert_eq!(late.after_total_minor, 70_000);
    }

    #[test]
    fn other_big_purchases_in_the_week_after_are_left_out_and_listed_even_outside_the_period() {
        let mut records = daily("2026-03-01", "2026-03-31", DAILY);
        records.push(expense(1, day("2026-03-08"), 5_000, &[GADGETS]));
        records.push(expense(2, day("2026-03-11"), 3_000, &[GADGETS]));
        let result = run(&records, &period("2026-03-01", "2026-03-09"), "2026-04-30");
        assert_eq!(ids(&result), [1]);
        let event = &result.events[0];
        assert_eq!(event.after_total_minor, 70_000);
        assert_eq!(event.others_total_minor, 300_000);
        assert_eq!(event.others.iter().map(|other| (other.id, other.amount_minor)).collect::<Vec<_>>(), [(2, 300_000)]);
        assert_eq!(event.others[0].date, "2026-03-11");
        assert_eq!(event.others[0].tag_id, Some(GADGETS));
        let marked: Vec<(&str, i64, i64)> = event
            .after
            .iter()
            .filter(|day| day.other_big_minor > 0)
            .map(|day| (day.date.as_str(), day.total_minor, day.other_big_minor))
            .collect();
        assert_eq!(marked, [("2026-03-11", 10_000, 300_000)]);
    }

    #[test]
    fn the_normal_week_leaves_out_the_period_big_purchases() {
        let mut records = daily("2026-03-01", "2026-03-28", DAILY);
        records.push(expense(1, day("2026-03-10"), 5_000, &[GADGETS]));
        records.push(expense(2, day("2026-03-20"), 9_000, &[GADGETS]));
        let result = run(&records, &period("2026-03-01", "2026-03-28"), "2026-04-30");
        assert_eq!(result.normal_week_minor, 70_000);
        assert_eq!(result.transaction_count, 30);
        assert!(result.events.iter().all(|event| event.baseline_week_minor == 70_000));
        assert!(result.events.iter().all(|event| (event.ratio - 1.0).abs() < 1e-12));
    }

    fn five_events() -> Vec<Expense> {
        let mut records = daily("2026-01-01", "2026-03-31", DAILY);
        for (id, date) in
            [(1, "2026-01-10"), (2, "2026-01-25"), (3, "2026-02-10"), (4, "2026-02-25"), (5, "2026-03-28")]
        {
            records.push(expense(id, day(date), 5_000, &[GADGETS]));
        }
        records.push(expense(6, day("2026-03-30"), 4_000, &[LUNCH]));
        records
    }

    #[test]
    fn events_with_fewer_than_seven_days_after_are_still_counting_and_left_out_of_the_summary() {
        let result = run(&five_events(), &period("", ""), "2026-03-31");
        assert_eq!(ids(&result), [6, 5, 4, 3, 2, 1]);
        let counting: Vec<(i64, i64)> = result
            .events
            .iter()
            .filter(|event| event.still_counting)
            .map(|event| (event.id, event.days_elapsed))
            .collect();
        assert_eq!(counting, [(6, 1), (5, 3)]);
        assert_eq!((result.counted_count, result.still_counting_count), (4, 2));
        let latest = &result.events[1];
        assert_eq!(latest.after.iter().filter(|day| day.future).count(), 4);
        assert_eq!(latest.after_total_minor, 30_000);
        assert_eq!(result.bins.iter().map(|bin| bin.count).sum::<usize>(), 4);
        assert_eq!(result.by_category.iter().map(|category| category.count).sum::<usize>(), 4);
        assert!(result.by_category.iter().all(|category| category.category == "Gadgets"));
        assert!((result.average_ratio - 1.0).abs() < 1e-12);
        assert_eq!(result.verdict, MomentumVerdict::Same);
    }

    #[test]
    fn an_event_six_days_old_is_still_counting_and_one_seven_days_old_is_counted() {
        let mut records = daily("2026-03-01", "2026-03-31", DAILY);
        records.push(expense(1, day("2026-03-24"), 5_000, &[GADGETS]));
        records.push(expense(2, day("2026-03-25"), 5_000, &[GADGETS]));
        let result = run(&records, &period("", ""), "2026-03-31");
        let states: Vec<(i64, bool, i64)> =
            result.events.iter().map(|event| (event.id, event.still_counting, event.days_elapsed)).collect();
        assert_eq!(states, [(2, true, 6), (1, false, 7)]);
        assert_eq!((result.counted_count, result.still_counting_count), (1, 1));
        let counted = &result.events[1];
        assert_eq!(counted.after.iter().filter(|day| day.future).count(), 0);
        assert_eq!(result.events[0].after.iter().filter(|day| day.future).count(), 1);
    }

    #[test]
    fn fewer_than_four_counted_events_is_not_enough() {
        let result = run(&five_events(), &period("2026-01-15", ""), "2026-03-31");
        assert_eq!(result.counted_count, 3);
        assert_eq!(result.verdict, MomentumVerdict::NotEnough);
        assert!((result.average_ratio - 1.0).abs() < 1e-12);
    }

    fn with_after_spend(extra_pesos: u64) -> Momentum {
        let mut records = daily("2026-01-01", "2026-03-31", DAILY);
        for (id, date) in [(1, "2026-01-10"), (2, "2026-01-25"), (3, "2026-02-10"), (4, "2026-02-25")] {
            records.push(expense(id, day(date), 5_000, &[GADGETS]));
            records.push(expense(id + 10, day(date) + Duration::days(1), extra_pesos, &[LUNCH]));
        }
        let options = MomentumOptions { threshold_minor: Some(500_000), ..period("", "") };
        run(&records, &options, "2026-04-30")
    }

    #[test]
    fn verdict_codes_follow_the_ratio_thresholds() {
        let busier = with_after_spend(300);
        assert!(busier.average_ratio >= 1.15, "{}", busier.average_ratio);
        assert_eq!(busier.verdict, MomentumVerdict::Busier);
        let same = with_after_spend(1);
        assert_eq!(same.verdict, MomentumVerdict::Same);

        let mut records = daily("2026-01-01", "2026-03-31", DAILY);
        for (id, date) in [(1, "2026-01-10"), (2, "2026-01-25"), (3, "2026-02-10"), (4, "2026-02-25")] {
            records.push(expense(id, day(date), 5_000, &[GADGETS]));
        }
        records.retain(|expense| {
            ![
                "2026-01-12",
                "2026-01-27",
                "2026-02-12",
                "2026-02-27",
                "2026-01-13",
                "2026-01-28",
                "2026-02-13",
                "2026-02-28",
            ]
            .iter()
            .any(|date| expense.spent_at.starts_with(date))
        });
        let quieter = run(&records, &period("", ""), "2026-04-30");
        assert!(quieter.average_ratio <= 0.85, "{}", quieter.average_ratio);
        assert_eq!(quieter.verdict, MomentumVerdict::Quieter);
        assert!((quieter.change_pct - (quieter.average_ratio - 1.0) * 100.0).abs() < 1e-9);
    }

    #[test]
    fn ratio_bins_carry_numeric_bounds_with_open_ends() {
        let result = with_after_spend(1);
        let bounds: Vec<(Option<f64>, Option<f64>)> =
            result.bins.iter().map(|bin| (bin.min_ratio, bin.max_ratio)).collect();
        assert_eq!(
            bounds,
            [
                (None, Some(0.5)),
                (Some(0.5), Some(0.8)),
                (Some(0.8), Some(1.0)),
                (Some(1.0), Some(1.5)),
                (Some(1.5), Some(2.0)),
                (Some(2.0), None)
            ]
        );
        assert_eq!(result.bins.iter().map(|bin| bin.count).collect::<Vec<_>>(), [0, 0, 0, 4, 0, 0]);
    }

    #[test]
    fn the_report_carries_the_rules_it_used_with_the_floor_at_the_report_exponent() {
        let result = run(&daily("2026-03-01", "2026-03-05", DAILY), &period("", ""), "2026-04-30");
        let rules = &result.rules;
        assert_eq!((rules.floor_minor, rules.top_percent), (200_000, 10.0));
        assert_eq!((rules.busier_at, rules.quieter_at), (1.15, 0.85));
        assert_eq!((rules.min_counted, rules.window_days), (4, 7));

        let yen: Vec<Expense> = daily("2026-03-01", "2026-03-05", DAILY)
            .into_iter()
            .map(|expense| Expense { currency_exponent: 0, ..expense })
            .collect();
        assert_eq!(run(&yen, &period("", ""), "2026-04-30").rules.floor_minor, 2_000);
    }

    #[test]
    fn transfers_are_not_spending_and_an_empty_period_has_no_events() {
        let records = vec![expense(1, day("2026-03-01"), 9_000, &[SAVINGS])];
        let result = run(&records, &period("", ""), "2026-04-30");
        assert_eq!((result.transaction_count, result.events.len()), (0, 0));
        assert_eq!(result.verdict, MomentumVerdict::NotEnough);
        assert_eq!(result.threshold_minor, 200_000);
    }
}
