//! Impulse: how many purchases are small extras (a small amount with an impulse-prone tag), in minor units.

use std::collections::{HashMap, HashSet};

use chrono::{Datelike, NaiveDate};
use serde::Serialize;

use crate::calendar::{add_months, month_of, month_range, parse_date};
use crate::constants::{
    AFTERNOON_ENDS_HOUR, IMPULSE_FALLBACK_THRESHOLD, IMPULSE_FLAT_BAND_PCT, IMPULSE_MAX_THRESHOLD,
    IMPULSE_MIN_THRESHOLD, IMPULSE_PERCENTILE, IMPULSE_THRESHOLD_STEP, MORNING_ENDS_HOUR, NIGHT_ENDS_HOUR, PERCENT,
};
use crate::input::{Expense, TagRef};
use crate::money::{major_to_minor, report_exponent, round_minor, total_minor};
use crate::normalize::{normalize, LocalZone, Txn};
use crate::stats::percentile;
use crate::tag_defaults::{tag_ids_named, IMPULSE_PRONE_TAG_NAMES};

const DAYS_PER_WEEK: u32 = 7;
const DAY_PART_END_HOURS: [u32; 3] = [NIGHT_ENDS_HOUR, MORNING_ENDS_HOUR, AFTERNOON_ENDS_HOUR];

#[derive(Debug, Clone, Default, PartialEq, Eq)]
pub struct ImpulseOptions {
    pub threshold_minor: Option<i64>,
    pub tag_ids: Vec<i64>,
    pub from: String,
    pub to: String,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize)]
pub enum ImpulseTrend {
    Up,
    Down,
    Flat,
    NoEarlier,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize)]
pub enum ImpulseDayPart {
    Night,
    Morning,
    Afternoon,
    Evening,
}

const DAY_PARTS: [ImpulseDayPart; 4] =
    [ImpulseDayPart::Night, ImpulseDayPart::Morning, ImpulseDayPart::Afternoon, ImpulseDayPart::Evening];

#[derive(Debug, Clone, PartialEq, Serialize)]
pub struct ImpulseMonth {
    pub month: String,
    pub small_count: usize,
    pub purchase_count: usize,
    pub small_total_minor: i64,
    pub rate_pct: f64,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize)]
pub struct ImpulseTag {
    pub tag_id: i64,
    pub name: String,
    pub color: String,
    pub count: usize,
    pub total_minor: i64,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize)]
pub struct ImpulseWeekday {
    pub iso_weekday: u32,
    pub count: usize,
    pub total_minor: i64,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize)]
pub struct ImpulseHeatCell {
    pub iso_weekday: u32,
    pub part: ImpulseDayPart,
    pub count: usize,
    pub total_minor: i64,
}

#[derive(Debug, Clone, PartialEq, Serialize)]
pub struct ImpulseRules {
    pub percentile: f64,
    pub step_minor: i64,
    pub floor_minor: i64,
    pub cap_minor: i64,
    pub fallback_minor: i64,
    pub flat_band_pts: f64,
    pub day_part_end_hours: Vec<u32>,
}

#[derive(Debug, Clone, PartialEq, Serialize)]
pub struct Impulse {
    pub rules: ImpulseRules,
    pub threshold_minor: i64,
    pub auto_threshold_minor: i64,
    pub tag_ids: Vec<i64>,
    pub default_tag_ids: Vec<i64>,
    pub uses_default_tags: bool,
    pub history_count: usize,
    pub transaction_count: usize,
    pub current: Option<ImpulseMonth>,
    pub previous: Option<ImpulseMonth>,
    pub trend: ImpulseTrend,
    pub trend_delta_pts: f64,
    pub trend_points: i64,
    pub average_minor: i64,
    pub top_tags: Vec<ImpulseTag>,
    pub months: Vec<ImpulseMonth>,
    pub weekdays: Vec<ImpulseWeekday>,
    pub heat: Vec<ImpulseHeatCell>,
    pub period_count: usize,
    pub period_total_minor: i64,
    pub untimed_count: usize,
}

fn rules(exponent: u32) -> ImpulseRules {
    ImpulseRules {
        percentile: IMPULSE_PERCENTILE,
        step_minor: major_to_minor(IMPULSE_THRESHOLD_STEP, exponent),
        floor_minor: major_to_minor(IMPULSE_MIN_THRESHOLD, exponent),
        cap_minor: major_to_minor(IMPULSE_MAX_THRESHOLD, exponent),
        fallback_minor: major_to_minor(IMPULSE_FALLBACK_THRESHOLD, exponent),
        flat_band_pts: IMPULSE_FLAT_BAND_PCT,
        day_part_end_hours: DAY_PART_END_HOURS.to_vec(),
    }
}

/// P35 of every amount, rounded to the nearest step (a half rounds up) and kept between the floor
/// and the cap; the fallback when there is no amount above zero.
fn auto_threshold(amounts: &[f64], rules: &ImpulseRules) -> i64 {
    let rank = percentile(amounts, rules.percentile);
    if rank <= 0.0 || rank.is_nan() || rules.step_minor <= 0 {
        return rules.fallback_minor;
    }
    round_minor(rank / rules.step_minor as f64)
        .saturating_mul(rules.step_minor)
        .clamp(rules.floor_minor, rules.cap_minor)
}

fn trend_of(delta: f64, flat_band: f64) -> ImpulseTrend {
    match delta {
        _ if delta.abs() < flat_band => ImpulseTrend::Flat,
        _ if delta > 0.0 => ImpulseTrend::Up,
        _ => ImpulseTrend::Down,
    }
}

/// The trend in whole points for the pill: the size of the change, a half rounding up.
fn whole_points(delta: f64) -> i64 {
    round_minor(delta.abs())
}

fn day_part_of(hour: u32) -> ImpulseDayPart {
    let index = DAY_PART_END_HOURS.iter().position(|end| hour < *end).unwrap_or(DAY_PART_END_HOURS.len());
    DAY_PARTS.get(index).copied().unwrap_or(ImpulseDayPart::Evening)
}

fn rate_pct(part: usize, whole: usize) -> f64 {
    if whole == 0 {
        0.0
    } else {
        part as f64 / whole as f64 * PERCENT
    }
}

fn in_period(txn: &Txn, options: &ImpulseOptions) -> bool {
    (options.from.is_empty() || txn.date.as_str() >= options.from.as_str())
        && (options.to.is_empty() || txn.date.as_str() <= options.to.as_str())
}

/// The tag ids the report counts: the chosen ids of spending tags that still exist, or the
/// default names when none is left.
fn active_tags(tags: &[TagRef], chosen: &[i64]) -> (Vec<i64>, Vec<i64>, bool) {
    let defaults = tag_ids_named(tags, &IMPULSE_PRONE_TAG_NAMES);
    let live: HashSet<i64> = tags.iter().filter(|tag| !tag.is_transfer).map(|tag| tag.id).collect();
    let mut kept: Vec<i64> = chosen.iter().copied().filter(|id| live.contains(id)).collect();
    kept.sort_unstable();
    kept.dedup();
    if kept.is_empty() {
        (defaults.clone(), defaults, true)
    } else {
        (kept, defaults, false)
    }
}

/// Impulse over the spending expenses in `options.from..=options.to` (empty = open). The month
/// rows and the headline read only the period; the Auto amount reads the whole history and the
/// trend reads the whole calendar month before the headline month, also outside the period.
/// `tags` are every tag in the store, for the default names.
pub fn report(records: &[Expense], tags: &[TagRef], options: &ImpulseOptions, zone: &LocalZone) -> Impulse {
    let exponent = report_exponent(records);
    let rules = rules(exponent);
    let (tag_ids, default_tag_ids, uses_default_tags) = active_tags(tags, &options.tag_ids);
    let chosen: HashSet<i64> = tag_ids.iter().copied().collect();
    let by_id: HashMap<i64, &Expense> = records.iter().map(|expense| (expense.id, expense)).collect();
    let txns: Vec<Txn> = normalize(records, zone).into_iter().filter(|txn| txn.is_spending && txn.amount > 0).collect();
    let amounts: Vec<f64> = txns.iter().map(|txn| txn.amount as f64).collect();
    let auto_threshold_minor = auto_threshold(&amounts, &rules);
    let threshold_minor = options.threshold_minor.unwrap_or(auto_threshold_minor);
    let matched_tag = |txn: &Txn| -> Option<&TagRef> {
        if txn.amount > threshold_minor {
            return None;
        }
        by_id.get(&txn.id).and_then(|expense| expense.tags.iter().find(|tag| chosen.contains(&tag.id)))
    };
    let is_small = |txn: &Txn| matched_tag(txn).is_some();
    let month_row = |pool: &[&Txn], month: &str| -> ImpulseMonth {
        let all: Vec<&Txn> = pool.iter().copied().filter(|txn| txn.month() == month).collect();
        let small: Vec<i64> = all.iter().filter(|txn| is_small(txn)).map(|txn| txn.amount).collect();
        ImpulseMonth {
            month: month.to_string(),
            small_count: small.len(),
            purchase_count: all.len(),
            small_total_minor: total_minor(small.iter().copied()),
            rate_pct: rate_pct(small.len(), all.len()),
        }
    };

    let history: Vec<&Txn> = txns.iter().collect();
    let scoped: Vec<&Txn> = txns.iter().filter(|txn| in_period(txn, options)).collect();
    let months: Vec<ImpulseMonth> = match (scoped.first(), scoped.last()) {
        (Some(first), Some(last)) => month_range(month_of(&first.date), month_of(&last.date))
            .iter()
            .map(|month| month_row(&scoped, month))
            .collect(),
        _ => Vec::new(),
    };
    let current = months.last().cloned();
    let previous = current
        .as_ref()
        .map(|month| month_row(&history, &add_months(&month.month, -1)))
        .filter(|month| month.purchase_count > 0);
    let (trend, trend_delta_pts) = match (&current, &previous) {
        (Some(now), Some(before)) => {
            let delta = now.rate_pct - before.rate_pct;
            (trend_of(delta, rules.flat_band_pts), delta)
        }
        _ => (ImpulseTrend::NoEarlier, 0.0),
    };
    let average_minor = current
        .as_ref()
        .filter(|month| month.small_count > 0)
        .map_or(0, |month| round_minor(month.small_total_minor as f64 / month.small_count as f64));

    let small: Vec<&Txn> = scoped.iter().copied().filter(|txn| is_small(txn)).collect();
    let current_month = current.as_ref().map(|month| month.month.clone()).unwrap_or_default();
    let mut top_tags: Vec<ImpulseTag> = Vec::new();
    for txn in small.iter().filter(|txn| txn.month() == current_month) {
        let Some(tag) = matched_tag(txn) else { continue };
        match top_tags.iter_mut().find(|row| row.tag_id == tag.id) {
            Some(row) => {
                row.count = row.count.saturating_add(1);
                row.total_minor = row.total_minor.saturating_add(txn.amount);
            }
            None => top_tags.push(ImpulseTag {
                tag_id: tag.id,
                name: tag.name.clone(),
                color: tag.color.clone(),
                count: 1,
                total_minor: txn.amount,
            }),
        }
    }
    top_tags.sort_by(|left, right| {
        right.count.cmp(&left.count).then(right.total_minor.cmp(&left.total_minor)).then(left.name.cmp(&right.name))
    });

    let mut weekdays: Vec<ImpulseWeekday> =
        (1..=DAYS_PER_WEEK).map(|iso_weekday| ImpulseWeekday { iso_weekday, count: 0, total_minor: 0 }).collect();
    let mut heat: Vec<ImpulseHeatCell> = (1..=DAYS_PER_WEEK)
        .flat_map(|iso_weekday| {
            DAY_PARTS.iter().map(move |part| ImpulseHeatCell { iso_weekday, part: *part, count: 0, total_minor: 0 })
        })
        .collect();
    let mut untimed_count: usize = 0;
    for txn in &small {
        let Some(iso_weekday) = parse_date(&txn.date).map(|date: NaiveDate| date.weekday().number_from_monday()) else {
            continue;
        };
        if let Some(row) = weekdays.iter_mut().find(|row| row.iso_weekday == iso_weekday) {
            row.count = row.count.saturating_add(1);
            row.total_minor = row.total_minor.saturating_add(txn.amount);
        }
        let hour = by_id.get(&txn.id).and_then(|expense| zone.timed_local_hour(&expense.spent_at));
        let Some(hour) = hour else {
            untimed_count = untimed_count.saturating_add(1);
            continue;
        };
        let part = day_part_of(hour);
        if let Some(cell) = heat.iter_mut().find(|cell| cell.iso_weekday == iso_weekday && cell.part == part) {
            cell.count = cell.count.saturating_add(1);
            cell.total_minor = cell.total_minor.saturating_add(txn.amount);
        }
    }

    Impulse {
        rules,
        threshold_minor,
        auto_threshold_minor,
        tag_ids,
        default_tag_ids,
        uses_default_tags,
        history_count: txns.len(),
        transaction_count: scoped.len(),
        current,
        previous,
        trend,
        trend_delta_pts,
        trend_points: whole_points(trend_delta_pts),
        average_minor,
        top_tags,
        months,
        weekdays,
        heat,
        period_count: small.len(),
        period_total_minor: total_minor(small.iter().map(|txn| txn.amount)),
        untimed_count,
    }
}

#[cfg(test)]
mod tests {
    use crate::impulse::{report, trend_of, whole_points, Impulse, ImpulseDayPart, ImpulseOptions, ImpulseTrend};
    use crate::input::{Expense, TagRef};
    use crate::normalize::LocalZone;

    const MANILA_MINUTES: i32 = 480;
    const COFFEE: i64 = 1;
    const SNACKS: i64 = 2;
    const LUNCH: i64 = 3;
    const RENT: i64 = 4;
    const SAVINGS: i64 = 5;
    const NOON: &str = "12:00";

    fn zone() -> &'static LocalZone {
        static ZONE: std::sync::LazyLock<LocalZone> =
            std::sync::LazyLock::new(|| LocalZone::from_offset_minutes(MANILA_MINUTES).unwrap());
        &ZONE
    }

    fn tag(id: i64) -> TagRef {
        let (name, color, is_transfer) = match id {
            COFFEE => ("coffee", "#8E5A3C", false),
            SNACKS => ("Snacks", "#FF9500", false),
            LUNCH => ("Lunch", "#FF3B30", false),
            RENT => ("Rent", "#0000FF", false),
            _ => ("Savings", "#888888", true),
        };
        TagRef { id, name: name.into(), color: color.into(), category: "Test".into(), is_transfer }
    }

    fn all_tags() -> Vec<TagRef> {
        [COFFEE, SNACKS, LUNCH, RENT, SAVINGS].into_iter().map(tag).collect()
    }

    fn at(id: i64, date: &str, time: &str, minor: u64, tags: &[i64]) -> Expense {
        Expense {
            id,
            amount_minor: minor,
            currency_exponent: 2,
            spent_at: format!("{date}T{time}:00+08:00"),
            tags: tags.iter().copied().map(tag).collect(),
            main_amount_minor: None,
            main_currency_exponent: None,
        }
    }

    fn buy(id: i64, date: &str, minor: u64, tags: &[i64]) -> Expense {
        at(id, date, NOON, minor, tags)
    }

    fn period(from: &str, to: &str) -> ImpulseOptions {
        ImpulseOptions { from: from.into(), to: to.into(), ..ImpulseOptions::default() }
    }

    fn run(records: &[Expense], options: &ImpulseOptions) -> Impulse {
        report(records, &all_tags(), options, zone())
    }

    fn history(rank_seven_minor: u64) -> Vec<Expense> {
        let days = ["2026-01-05", "2026-01-20", "2026-02-03", "2026-02-18", "2026-03-04", "2026-03-19", "2026-03-28"];
        let mut amounts = vec![1_000; 7];
        amounts.push(rank_seven_minor);
        amounts.extend([500_000; 13]);
        amounts
            .into_iter()
            .zip(0_i64..)
            .map(|(minor, index)| buy(index + 1, days[(index % 7) as usize], minor, &[LUNCH]))
            .collect()
    }

    #[test]
    fn auto_is_p35_of_the_whole_history_rounded_to_fifty_with_a_half_rounding_up() {
        assert_eq!(run(&history(17_499), &period("", "")).auto_threshold_minor, 15_000);
        assert_eq!(run(&history(17_500), &period("", "")).auto_threshold_minor, 20_000);
        assert_eq!(run(&history(12_499), &period("", "")).auto_threshold_minor, 10_000);
    }

    #[test]
    fn auto_stays_between_fifty_and_a_thousand_and_falls_back_to_a_hundred_without_spending() {
        assert_eq!(run(&history(1_000), &period("", "")).auto_threshold_minor, 5_000);
        assert_eq!(run(&history(7_499), &period("", "")).auto_threshold_minor, 5_000);
        assert_eq!(run(&history(102_499), &period("", "")).auto_threshold_minor, 100_000);
        assert_eq!(run(&history(150_000), &period("", "")).auto_threshold_minor, 100_000);
        assert_eq!(run(&[], &period("", "")).auto_threshold_minor, 10_000);
        let transfers = vec![buy(1, "2026-03-01", 30_000, &[SAVINGS])];
        assert_eq!(run(&transfers, &period("", "")).auto_threshold_minor, 10_000);
    }

    #[test]
    fn auto_reads_the_whole_history_so_it_is_the_same_in_every_period() {
        let records = history(17_500);
        let march = run(&records, &period("2026-03-01", "2026-03-31"));
        assert_eq!(march.auto_threshold_minor, 20_000);
        assert_eq!(march.threshold_minor, 20_000);
        assert_eq!(march.transaction_count, 9);
        assert_eq!(march.history_count, 21);
    }

    #[test]
    fn a_custom_amount_replaces_auto_and_an_amount_equal_to_the_line_is_small() {
        let records = vec![
            buy(1, "2026-03-02", 20_000, &[COFFEE]),
            buy(2, "2026-03-03", 20_001, &[COFFEE]),
            buy(3, "2026-03-04", 500_000, &[RENT]),
        ];
        let options = ImpulseOptions { threshold_minor: Some(20_000), ..period("", "") };
        let result = run(&records, &options);
        assert_eq!(result.threshold_minor, 20_000);
        let current = result.current.unwrap();
        assert_eq!((current.small_count, current.purchase_count, current.small_total_minor), (1, 3, 20_000));
    }

    #[test]
    fn any_chosen_tag_makes_a_small_purchase_an_extra_and_top_tags_use_the_first_chosen_one() {
        let records = vec![
            buy(1, "2026-03-02", 5_000, &[LUNCH, COFFEE]),
            buy(2, "2026-03-03", 5_000, &[LUNCH]),
            buy(3, "2026-03-04", 5_000, &[COFFEE, SNACKS]),
            buy(4, "2026-03-05", 7_000, &[SNACKS, COFFEE]),
            buy(5, "2026-03-06", 5_000, &[]),
        ];
        let options = ImpulseOptions { threshold_minor: Some(10_000), tag_ids: vec![SNACKS, COFFEE], ..period("", "") };
        let result = run(&records, &options);
        let current = result.current.clone().unwrap();
        assert_eq!((current.small_count, current.purchase_count), (3, 5));
        let top: Vec<(i64, &str, usize, i64)> =
            result.top_tags.iter().map(|tag| (tag.tag_id, tag.name.as_str(), tag.count, tag.total_minor)).collect();
        assert_eq!(top, [(COFFEE, "coffee", 2, 10_000), (SNACKS, "Snacks", 1, 7_000)]);
        assert_eq!(result.top_tags[0].color, "#8E5A3C");
    }

    #[test]
    fn top_tags_come_only_from_the_headline_month_even_when_the_period_has_more() {
        let records = vec![
            buy(1, "2026-02-03", 5_000, &[SNACKS]),
            buy(2, "2026-02-04", 5_000, &[SNACKS]),
            buy(3, "2026-02-05", 5_000, &[SNACKS]),
            buy(4, "2026-03-02", 6_000, &[COFFEE]),
        ];
        let options = ImpulseOptions { threshold_minor: Some(10_000), tag_ids: vec![COFFEE, SNACKS], ..period("", "") };
        let result = run(&records, &options);
        assert_eq!(result.current.clone().unwrap().month, "2026-03");
        let top: Vec<(i64, usize, i64)> =
            result.top_tags.iter().map(|tag| (tag.tag_id, tag.count, tag.total_minor)).collect();
        assert_eq!(top, [(COFFEE, 1, 6_000)]);
        assert_eq!(result.period_count, 4);
    }

    #[test]
    fn an_amount_of_zero_is_neither_a_small_extra_nor_a_purchase() {
        let mut zero = buy(1, "2026-03-02", 0, &[COFFEE]);
        zero.main_amount_minor = Some(0);
        let records = vec![zero, buy(2, "2026-03-03", 5_000, &[COFFEE]), buy(3, "2026-03-04", 90_000, &[LUNCH])];
        let options = ImpulseOptions { threshold_minor: Some(10_000), ..period("", "") };
        let result = run(&records, &options);
        let current = result.current.clone().unwrap();
        assert_eq!((current.small_count, current.purchase_count), (1, 2));
        assert!((current.rate_pct - 50.0).abs() < 1e-9);
        assert_eq!((result.history_count, result.period_count), (2, 1));
        assert_eq!(result.weekdays.iter().map(|day| day.count).sum::<usize>(), 1);
        assert_eq!(run(&records[..1], &options).history_count, 0);
    }

    #[test]
    fn an_expense_with_a_transfer_tag_is_never_a_purchase() {
        let records = vec![buy(1, "2026-03-02", 5_000, &[COFFEE, SAVINGS]), buy(2, "2026-03-03", 5_000, &[COFFEE])];
        let options = ImpulseOptions { threshold_minor: Some(10_000), ..period("", "") };
        let result = run(&records, &options);
        let current = result.current.unwrap();
        assert_eq!((current.small_count, current.purchase_count), (1, 1));
        assert_eq!((result.history_count, result.period_count), (1, 1));
    }

    #[test]
    fn the_trend_pill_reads_whole_points_with_a_half_rounding_up() {
        assert_eq!(whole_points(0.49), 0);
        assert_eq!(whole_points(1.5), 2);
        assert_eq!(whole_points(-2.5), 3);
        assert_eq!(whole_points(10.000_000_000_000_004), 10);
    }

    #[test]
    fn the_flat_band_is_one_point_on_either_side() {
        assert_eq!(trend_of(0.0, 1.0), ImpulseTrend::Flat);
        assert_eq!(trend_of(0.99, 1.0), ImpulseTrend::Flat);
        assert_eq!(trend_of(-0.99, 1.0), ImpulseTrend::Flat);
        assert_eq!(trend_of(1.0, 1.0), ImpulseTrend::Up);
        assert_eq!(trend_of(-1.0, 1.0), ImpulseTrend::Down);
    }

    fn month_of_buys(first_id: i64, month: &str, small: usize, total: usize) -> Vec<Expense> {
        (0..total)
            .map(|index| {
                let date = format!("{month}-{:02}", index + 1);
                let id = first_id + index as i64;
                if index < small {
                    buy(id, &date, 5_000, &[COFFEE])
                } else {
                    buy(id, &date, 90_000, &[LUNCH])
                }
            })
            .collect()
    }

    #[test]
    fn the_trend_compares_with_the_calendar_month_before_even_outside_the_period() {
        let mut records = month_of_buys(1, "2026-02", 2, 10);
        records.extend(month_of_buys(100, "2026-03", 3, 10));
        let options = ImpulseOptions { threshold_minor: Some(10_000), ..period("2026-03-01", "2026-03-31") };
        let result = run(&records, &options);
        assert_eq!(result.months.iter().map(|month| month.month.as_str()).collect::<Vec<_>>(), ["2026-03"]);
        let previous = result.previous.clone().unwrap();
        assert_eq!((previous.month.as_str(), previous.small_count, previous.purchase_count), ("2026-02", 2, 10));
        assert_eq!(result.trend, ImpulseTrend::Up);
        assert!((result.trend_delta_pts - 10.0).abs() < 1e-9, "{}", result.trend_delta_pts);
        assert_eq!(result.trend_points, 10);

        let mut down = month_of_buys(1, "2026-02", 3, 10);
        down.extend(month_of_buys(100, "2026-03", 2, 10));
        let result = run(&down, &options);
        assert_eq!(result.trend, ImpulseTrend::Down);
    }

    #[test]
    fn a_mid_month_custom_range_counts_only_its_own_days_in_the_bars_and_the_headline() {
        let records = vec![
            buy(1, "2026-03-01", 5_000, &[COFFEE]),
            buy(2, "2026-03-20", 5_000, &[COFFEE]),
            buy(3, "2026-04-05", 5_000, &[COFFEE]),
            buy(4, "2026-04-25", 5_000, &[COFFEE]),
            buy(5, "2026-04-26", 5_000, &[SNACKS]),
            buy(6, "2026-04-08", 90_000, &[LUNCH]),
        ];
        let options = ImpulseOptions { threshold_minor: Some(10_000), ..period("2026-03-15", "2026-04-10") };
        let result = run(&records, &options);
        let months: Vec<(&str, usize, usize)> =
            result.months.iter().map(|month| (month.month.as_str(), month.small_count, month.purchase_count)).collect();
        assert_eq!(months, [("2026-03", 1, 1), ("2026-04", 1, 2)]);
        let current = result.current.clone().unwrap();
        assert_eq!((current.small_count, current.small_total_minor), (1, 5_000));
        assert_eq!(result.top_tags.iter().map(|tag| (tag.tag_id, tag.count)).collect::<Vec<_>>(), [(COFFEE, 1)]);
        assert_eq!(result.period_count, 2);
        assert_eq!(result.weekdays.iter().map(|day| day.count).sum::<usize>(), 2);
        assert_eq!(result.months.iter().map(|month| month.small_count).sum::<usize>(), result.period_count);
        let previous = result.previous.unwrap();
        assert_eq!((previous.month.as_str(), previous.small_count, previous.purchase_count), ("2026-03", 2, 2));
    }

    #[test]
    fn a_previous_month_without_purchases_gives_no_earlier_month_and_gap_months_are_zero() {
        let mut records = month_of_buys(1, "2026-01", 1, 4);
        records.extend(month_of_buys(100, "2026-03", 2, 4));
        let options = ImpulseOptions { threshold_minor: Some(10_000), ..period("", "") };
        let result = run(&records, &options);
        let months: Vec<(&str, usize, usize)> =
            result.months.iter().map(|month| (month.month.as_str(), month.small_count, month.purchase_count)).collect();
        assert_eq!(months, [("2026-01", 1, 4), ("2026-02", 0, 0), ("2026-03", 2, 4)]);
        assert_eq!(result.current.unwrap().month, "2026-03");
        assert_eq!(result.previous, None);
        assert_eq!(result.trend, ImpulseTrend::NoEarlier);
        assert!((result.months[2].rate_pct - 50.0).abs() < 1e-9);
        assert_eq!(result.months[1].rate_pct, 0.0);
    }

    #[test]
    fn date_only_expenses_count_everywhere_but_the_heatmap() {
        let bare = Expense { spent_at: "2026-03-10".into(), ..buy(1, "2026-03-10", 5_000, &[COFFEE]) };
        let records = vec![bare, at(2, "2026-03-10", "08:30", 6_000, &[COFFEE])];
        let options = ImpulseOptions { threshold_minor: Some(10_000), ..period("", "") };
        let result = run(&records, &options);
        assert_eq!(result.current.clone().unwrap().small_count, 2);
        assert_eq!((result.period_count, result.period_total_minor, result.untimed_count), (2, 11_000, 1));
        let tuesday = &result.weekdays[1];
        assert_eq!((tuesday.iso_weekday, tuesday.count, tuesday.total_minor), (2, 2, 11_000));
        assert_eq!(result.heat.iter().map(|cell| cell.count).sum::<usize>(), 1);
        let morning = result.heat.iter().find(|cell| cell.count > 0).unwrap();
        assert_eq!((morning.iso_weekday, morning.part, morning.total_minor), (2, ImpulseDayPart::Morning, 6_000));
        assert_eq!(result.top_tags[0].count, 2);
    }

    #[test]
    fn the_heatmap_splits_the_day_at_six_twelve_and_eighteen() {
        let times = [
            ("00:00", ImpulseDayPart::Night),
            ("05:59", ImpulseDayPart::Night),
            ("06:00", ImpulseDayPart::Morning),
            ("11:59", ImpulseDayPart::Morning),
            ("12:00", ImpulseDayPart::Afternoon),
            ("17:59", ImpulseDayPart::Afternoon),
            ("18:00", ImpulseDayPart::Evening),
            ("23:59", ImpulseDayPart::Evening),
        ];
        let options = ImpulseOptions { threshold_minor: Some(10_000), ..period("", "") };
        for (time, part) in times {
            let result = run(&[at(1, "2026-03-02", time, 5_000, &[COFFEE])], &options);
            let cells: Vec<(u32, ImpulseDayPart)> =
                result.heat.iter().filter(|cell| cell.count > 0).map(|cell| (cell.iso_weekday, cell.part)).collect();
            assert_eq!(cells, [(1, part)], "{time}");
        }
        let empty = run(&[], &options);
        assert_eq!(empty.heat.len(), 28);
        assert_eq!((empty.heat[0].iso_weekday, empty.heat[0].part), (1, ImpulseDayPart::Night));
        assert_eq!((empty.heat[27].iso_weekday, empty.heat[27].part), (7, ImpulseDayPart::Evening));
        assert_eq!(empty.weekdays.iter().map(|day| day.iso_weekday).collect::<Vec<_>>(), [1, 2, 3, 4, 5, 6, 7]);
    }

    #[test]
    fn default_names_pick_the_tags_until_chosen_ids_of_live_spending_tags_replace_them() {
        let records = vec![buy(1, "2026-03-02", 5_000, &[COFFEE]), buy(2, "2026-03-03", 5_000, &[LUNCH])];
        let auto = run(&records, &period("", ""));
        assert_eq!(
            (auto.tag_ids.clone(), auto.default_tag_ids.clone(), auto.uses_default_tags),
            (vec![1, 2], vec![1, 2], true)
        );
        assert_eq!(auto.current.unwrap().small_count, 1);

        let chosen = ImpulseOptions { tag_ids: vec![LUNCH, LUNCH, 99], ..period("", "") };
        let chosen = run(&records, &chosen);
        assert_eq!(
            (chosen.tag_ids.clone(), chosen.default_tag_ids.clone(), chosen.uses_default_tags),
            (vec![3], vec![1, 2], false)
        );
        let lunch = &chosen.top_tags[0];
        assert_eq!((lunch.tag_id, lunch.count), (LUNCH, 1));

        for stale in [vec![99], vec![SAVINGS]] {
            let result = run(&records, &ImpulseOptions { tag_ids: stale.clone(), ..period("", "") });
            assert_eq!((result.tag_ids, result.uses_default_tags), (vec![1, 2], true), "{stale:?}");
        }
    }

    #[test]
    fn the_report_carries_its_rules_at_the_report_exponent() {
        let rules = run(&[buy(1, "2026-03-02", 5_000, &[COFFEE])], &period("", "")).rules;
        assert_eq!((rules.percentile, rules.flat_band_pts), (35.0, 1.0));
        assert_eq!(
            (rules.step_minor, rules.floor_minor, rules.cap_minor, rules.fallback_minor),
            (5_000, 5_000, 100_000, 10_000)
        );
        assert_eq!(rules.day_part_end_hours, [6, 12, 18]);

        let yen = Expense { currency_exponent: 0, ..buy(1, "2026-03-02", 5_000, &[COFFEE]) };
        let rules = run(&[yen], &period("", "")).rules;
        assert_eq!((rules.step_minor, rules.floor_minor, rules.cap_minor, rules.fallback_minor), (50, 50, 1_000, 100));
    }

    #[test]
    fn an_empty_history_and_an_empty_period_have_no_headline_month() {
        let none = run(&[], &period("", ""));
        assert_eq!((none.history_count, none.transaction_count, none.current.clone()), (0, 0, None));
        assert!(none.months.is_empty() && none.top_tags.is_empty());
        assert_eq!(none.trend, ImpulseTrend::NoEarlier);

        let records = month_of_buys(1, "2026-01", 1, 4);
        let later = run(&records, &period("2026-03-01", "2026-03-31"));
        assert_eq!((later.history_count, later.transaction_count, later.current, later.previous), (4, 0, None, None));
        assert_eq!(later.period_count, 0);
    }

    #[test]
    fn the_headline_average_rounds_half_away_from_zero() {
        let records = vec![buy(1, "2026-03-02", 101, &[COFFEE]), buy(2, "2026-03-03", 100, &[COFFEE])];
        let options = ImpulseOptions { threshold_minor: Some(10_000), ..period("", "") };
        let result = run(&records, &options);
        assert_eq!(result.average_minor, 101);
        let current = result.current.unwrap();
        assert_eq!((current.small_count, current.small_total_minor), (2, 201));
        assert!((current.rate_pct - 100.0).abs() < 1e-9);
    }

    #[test]
    fn main_currency_amounts_decide_what_is_small() {
        let foreign = Expense {
            amount_minor: 100,
            currency_exponent: 2,
            main_amount_minor: Some(30_000),
            main_currency_exponent: Some(2),
            ..buy(1, "2026-03-02", 0, &[COFFEE])
        };
        let options = ImpulseOptions { threshold_minor: Some(10_000), ..period("", "") };
        assert_eq!(run(&[foreign], &options).current.unwrap().small_count, 0);
    }
}
