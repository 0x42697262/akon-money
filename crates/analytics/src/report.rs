use std::collections::{BTreeMap, HashMap, HashSet};

use chrono::Datelike;
use serde::Serialize;

use crate::calendar::{date_from_day_index, format_date, month_universe, parse_date, weekday_of, WEEKDAYS};
use crate::constants::{
    LONG_ROLLING_DAYS, MAX_STACK_SERIES, MIN_MONTHS, MONTHS_PER_QUARTER, OTHER_COLOR, OTHER_SERIES, P25, P50, P75, P90,
    P95, PERCENT, SHORT_ROLLING_DAYS, TOP_DAYS, TOP_TRANSACTIONS, UNCATEGORIZED,
};
use crate::input::Expense;
use crate::money::{report_exponent, round_minor, total_minor};
use crate::normalize::{allocate, normalize, Alloc, LocalZone, Txn};
use crate::ordered::OrderedMap;
use crate::stats::{cv, linear_slope, mean, percentile};
use crate::tiers::tier_bounds;

#[derive(Debug, Clone, PartialEq, Serialize)]
pub struct Baseline {
    pub total_outflows: i64,
    pub true_spending: i64,
    pub true_spending_pct: f64,
    pub num_transactions: usize,
    pub date_range_days: i64,
    pub active_spending_days: usize,
    pub spending_frequency_pct: f64,
    pub avg_per_transaction: i64,
    pub avg_per_active_day: i64,
    pub avg_daily_over_range: i64,
    /// The percentiles are `None` only for a report that merges separate ranges.
    pub median: Option<i64>,
    pub p25: Option<i64>,
    pub p75: Option<i64>,
    pub p90: Option<i64>,
    pub p95: Option<i64>,
}

#[derive(Debug, Clone, PartialEq, Serialize)]
pub struct Bucket {
    pub key: String,
    pub total: i64,
    pub count: usize,
    pub active_days: usize,
    pub avg_per_tx: i64,
    pub avg_per_day: i64,
}

#[derive(Debug, Clone, PartialEq, Serialize)]
pub struct MonthChange {
    pub abs_change: i64,
    pub change_pct: Option<f64>,
}

#[derive(Debug, Clone, PartialEq, Serialize)]
pub struct CategoryTotal {
    pub name: String,
    pub total: i64,
    pub count: usize,
    pub pct_of_total: f64,
    pub avg_per_tx: i64,
    pub color: String,
}

#[derive(Debug, Clone, PartialEq, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct StackedMonthly {
    pub months: Vec<String>,
    pub series: Vec<String>,
    pub color_of: BTreeMap<String, String>,
    pub matrix: BTreeMap<String, BTreeMap<String, i64>>,
}

#[derive(Debug, Clone, PartialEq, Serialize)]
pub struct TierBucket {
    pub label: String,
    pub total: i64,
    pub count: usize,
    pub pct_of_total: f64,
}

#[derive(Debug, Clone, PartialEq, Serialize)]
pub struct Streak {
    pub length: i64,
    pub start: String,
    pub end: String,
}

#[derive(Debug, Clone, PartialEq, Serialize)]
pub struct Gap {
    pub days: i64,
    pub from: String,
    pub to: String,
}

#[derive(Debug, Clone, PartialEq, Serialize)]
pub struct Consistency {
    pub name: String,
    pub presence_pct: f64,
    pub monthly_avg_all: i64,
    pub monthly_avg_active: i64,
    pub cv_all_months: f64,
    pub cv_active_only: f64,
    pub total: i64,
    pub color: String,
}

/// A tag's first-half and second-half monthly averages. In [`AnalyticsReport::growth`] rows
/// without a `growth_pct` come first (largest second-half average first), then the rest by
/// growth, highest first. The order compares the exact fractions of the integer half sums, not
/// the f64 `growth_pct`, which is for display: rows whose growth is exactly equal keep input
/// order, the order in which their tag first appears in the date-sorted expenses (the sort is
/// stable), even when their f64 `growth_pct` values differ by rounding noise.
#[derive(Debug, Clone, PartialEq, Serialize)]
pub struct Growth {
    pub name: String,
    pub first_half_avg: i64,
    pub second_half_avg: i64,
    pub growth_pct: Option<f64>,
    pub slope_per_month: i64,
    pub slope_pct_of_mean: f64,
    pub total: i64,
    pub color: String,
}

#[derive(Debug, Clone, PartialEq, Serialize)]
pub struct DayTotal {
    pub date: String,
    pub total: i64,
    pub count: usize,
}

#[derive(Debug, Clone, PartialEq, Serialize)]
pub struct TopTxn {
    pub id: i64,
    pub date: String,
    pub amount: i64,
    pub category: String,
    pub color: String,
}

#[derive(Debug, Clone, PartialEq, Serialize)]
pub struct DailyPoint {
    pub date: String,
    pub total: i64,
    pub avg7: i64,
    pub avg30: i64,
}

#[derive(Debug, Clone, PartialEq, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct AnalyticsReport {
    pub baseline: Baseline,
    pub monthly: Vec<Bucket>,
    pub weekly: Vec<Bucket>,
    pub quarterly: Vec<Bucket>,
    pub daily: Vec<Bucket>,
    pub day_of_week: Vec<Bucket>,
    pub month_change: MonthChange,
    pub categories: Vec<CategoryTotal>,
    pub super_categories: Vec<CategoryTotal>,
    pub stacked: StackedMonthly,
    pub stacked_tags: StackedMonthly,
    pub tiers: Vec<TierBucket>,
    pub streaks: Vec<Streak>,
    pub gaps: Vec<Gap>,
    pub consistency: Vec<Consistency>,
    pub growth: Vec<Growth>,
    pub top_days: Vec<DayTotal>,
    pub top_transactions: Vec<TopTxn>,
    pub daily_points: Vec<DailyPoint>,
    pub month_count: usize,
    pub has_enough_history: bool,
}

pub fn analyze(records: &[Expense], zone: &LocalZone) -> AnalyticsReport {
    let txns = normalize(records, zone);
    let allocs = allocate(records, zone);
    let months = month_universe(txns.iter().map(|txn| txn.date.as_str()));
    let grand = total_minor(amounts(&txns));

    let monthly = bucket_by(&txns, |txn| txn.month().to_string());
    let daily = bucket_by(&txns, |txn| txn.date.clone());
    let weekday_buckets = bucket_by(&txns, weekday_key);
    let day_of_week = WEEKDAYS
        .iter()
        .map(|weekday| {
            weekday_buckets
                .iter()
                .find(|bucket| bucket.key == *weekday)
                .cloned()
                .unwrap_or_else(|| empty_bucket(weekday))
        })
        .collect();
    let (streaks, gaps) = streaks_and_gaps(&txns);

    AnalyticsReport {
        baseline: baseline(&txns),
        month_change: month_over_month(&monthly),
        weekly: bucket_by(&txns, iso_week_key),
        quarterly: bucket_by(&txns, quarter_key),
        categories: category_totals(&allocs, |alloc| &alloc.category, grand),
        super_categories: category_totals(&allocs, |alloc| &alloc.super_category, grand),
        stacked: stacked_monthly(&allocs, &months, |alloc| &alloc.super_category),
        stacked_tags: stacked_monthly(&allocs, &months, |alloc| &alloc.category),
        tiers: spending_tiers(&txns, report_exponent(records)),
        streaks,
        gaps,
        consistency: consistency(&allocs, &months),
        growth: growth(&allocs, &months),
        top_days: top_spending_days(&daily, TOP_DAYS),
        top_transactions: top_transactions(&txns, TOP_TRANSACTIONS),
        daily_points: daily_series(&txns),
        month_count: months.len(),
        has_enough_history: months.len() >= MIN_MONTHS,
        monthly,
        daily,
        day_of_week,
    }
}

fn amounts(txns: &[Txn]) -> Vec<i64> {
    txns.iter().map(|txn| txn.amount).collect()
}

fn floats(values: &[i64]) -> Vec<f64> {
    values.iter().map(|value| *value as f64).collect()
}

fn average_minor(total: i64, count: usize) -> i64 {
    round_minor(divide_or_zero(total as f64, count as f64))
}

fn ratio_pct(part: f64, whole: f64) -> f64 {
    if whole == 0.0 {
        0.0
    } else {
        part / whole * PERCENT
    }
}

fn divide_or_zero(numerator: f64, denominator: f64) -> f64 {
    if denominator == 0.0 {
        0.0
    } else {
        numerator / denominator
    }
}

fn descending_minor(left: i64, right: i64) -> std::cmp::Ordering {
    right.cmp(&left)
}

fn descending(left: f64, right: f64) -> std::cmp::Ordering {
    right.partial_cmp(&left).unwrap_or(std::cmp::Ordering::Equal)
}

fn weekday_key(txn: &Txn) -> String {
    parse_date(&txn.date).map(weekday_of).unwrap_or_default().to_string()
}

fn quarter_key(txn: &Txn) -> String {
    let Some(date) = parse_date(&txn.date) else {
        return String::new();
    };
    format!("{}-Q{}", date.year(), date.month0() / MONTHS_PER_QUARTER + 1)
}

fn iso_week_key(txn: &Txn) -> String {
    let Some(date) = parse_date(&txn.date) else {
        return String::new();
    };
    let week = date.iso_week();
    format!("{}-W{:02}", week.year(), week.week())
}

fn baseline(txns: &[Txn]) -> Baseline {
    let values = floats(&amounts(txns));
    let total = total_minor(amounts(txns));
    let true_spending = total_minor(txns.iter().filter(|txn| txn.is_spending).map(|txn| txn.amount));
    let active_days = txns.iter().map(|txn| txn.date.as_str()).collect::<HashSet<_>>().len();
    let range_days = match (txns.first(), txns.last()) {
        (Some(first), Some(last)) => last.day_index - first.day_index + 1,
        _ => 0,
    };
    Baseline {
        total_outflows: total,
        true_spending,
        true_spending_pct: ratio_pct(true_spending as f64, total as f64),
        num_transactions: txns.len(),
        date_range_days: range_days,
        active_spending_days: active_days,
        spending_frequency_pct: ratio_pct(active_days as f64, range_days as f64),
        avg_per_transaction: average_minor(total, txns.len()),
        avg_per_active_day: average_minor(total, active_days),
        avg_daily_over_range: round_minor(divide_or_zero(total as f64, range_days as f64)),
        median: Some(round_minor(percentile(&values, P50))),
        p25: Some(round_minor(percentile(&values, P25))),
        p75: Some(round_minor(percentile(&values, P75))),
        p90: Some(round_minor(percentile(&values, P90))),
        p95: Some(round_minor(percentile(&values, P95))),
    }
}

struct BucketTotals {
    total: i64,
    count: usize,
    days: HashSet<String>,
}

fn bucket_by(txns: &[Txn], key_of: impl Fn(&Txn) -> String) -> Vec<Bucket> {
    let mut buckets: OrderedMap<String, BucketTotals> = OrderedMap::new();
    for txn in txns {
        let bucket =
            buckets.entry_or_insert_with(key_of(txn), || BucketTotals { total: 0, count: 0, days: HashSet::new() });
        bucket.total = bucket.total.saturating_add(txn.amount);
        bucket.count += 1;
        bucket.days.insert(txn.date.clone());
    }
    let mut out: Vec<Bucket> = buckets
        .into_entries()
        .into_iter()
        .map(|(key, totals)| Bucket {
            key,
            total: totals.total,
            count: totals.count,
            active_days: totals.days.len(),
            avg_per_tx: average_minor(totals.total, totals.count),
            avg_per_day: average_minor(totals.total, totals.days.len()),
        })
        .collect();
    out.sort_by(|left, right| left.key.cmp(&right.key));
    out
}

fn empty_bucket(key: &str) -> Bucket {
    Bucket { key: key.to_string(), total: 0, count: 0, active_days: 0, avg_per_tx: 0, avg_per_day: 0 }
}

fn month_over_month(monthly: &[Bucket]) -> MonthChange {
    let [.., previous, current] = monthly else {
        return MonthChange { abs_change: 0, change_pct: None };
    };
    let change = current.total.saturating_sub(previous.total);
    MonthChange {
        abs_change: change,
        change_pct: (previous.total != 0).then(|| change as f64 / previous.total as f64 * PERCENT),
    }
}

struct CategoryAccumulator {
    total: i64,
    count: usize,
    color: String,
}

fn category_totals(allocs: &[Alloc], key_of: impl Fn(&Alloc) -> &String, grand_total: i64) -> Vec<CategoryTotal> {
    let mut totals: OrderedMap<String, CategoryAccumulator> = OrderedMap::new();
    for alloc in allocs {
        let key = key_of(alloc);
        if key == UNCATEGORIZED {
            continue;
        }
        let entry = totals.entry_or_insert_with(key.clone(), || CategoryAccumulator {
            total: 0,
            count: 0,
            color: alloc.color.clone(),
        });
        entry.total = entry.total.saturating_add(alloc.amount);
        entry.count += 1;
    }
    let mut out: Vec<CategoryTotal> = totals
        .into_entries()
        .into_iter()
        .map(|(name, entry)| CategoryTotal {
            name,
            total: entry.total,
            count: entry.count,
            pct_of_total: ratio_pct(entry.total as f64, grand_total as f64),
            avg_per_tx: average_minor(entry.total, entry.count),
            color: entry.color,
        })
        .collect();
    out.sort_by(|left, right| descending_minor(left.total, right.total));
    out
}

fn stacked_monthly(allocs: &[Alloc], months: &[String], key_of: impl Fn(&Alloc) -> &String) -> StackedMonthly {
    let mut color_of: BTreeMap<String, String> = BTreeMap::new();
    let mut matrix: BTreeMap<String, BTreeMap<String, i64>> =
        months.iter().map(|month| (month.clone(), BTreeMap::new())).collect();
    let mut totals: OrderedMap<String, i64> = OrderedMap::new();
    for alloc in allocs {
        let series = key_of(alloc);
        color_of.entry(series.clone()).or_insert_with(|| alloc.color.clone());
        if let Some(row) = matrix.get_mut(alloc.month()) {
            let cell = row.entry(series.clone()).or_insert(0);
            *cell = cell.saturating_add(alloc.amount);
        }
        let total = totals.entry_or_insert_with(series.clone(), || 0);
        *total = total.saturating_add(alloc.amount);
    }
    let mut ranked = totals.into_entries();
    ranked.sort_by(|left, right| descending_minor(left.1, right.1));
    let mut series: Vec<String> = ranked.into_iter().map(|(name, _)| name).collect();
    if series.len() > MAX_STACK_SERIES {
        let keep: HashSet<String> = series.iter().take(MAX_STACK_SERIES - 1).cloned().collect();
        for row in matrix.values_mut() {
            let folded: Vec<String> = row.keys().filter(|name| !keep.contains(*name)).cloned().collect();
            for name in folded {
                if let Some(value) = row.remove(&name) {
                    let other = row.entry(OTHER_SERIES.to_string()).or_insert(0);
                    *other = other.saturating_add(value);
                }
            }
        }
        series.truncate(MAX_STACK_SERIES - 1);
        series.push(OTHER_SERIES.to_string());
        color_of.insert(OTHER_SERIES.to_string(), OTHER_COLOR.to_string());
    }
    StackedMonthly { months: months.to_vec(), series, color_of, matrix }
}

fn spending_tiers(txns: &[Txn], exponent: u32) -> Vec<TierBucket> {
    let grand = total_minor(amounts(txns));
    let bounds = tier_bounds(exponent);
    let mut buckets: Vec<TierBucket> = bounds
        .iter()
        .map(|tier| TierBucket { label: tier.label.clone(), total: 0, count: 0, pct_of_total: 0.0 })
        .collect();
    for txn in txns {
        let index = bounds
            .iter()
            .position(|tier| tier.max_minor.is_none_or(|max| txn.amount <= max))
            .unwrap_or(bounds.len().saturating_sub(1));
        if let Some(bucket) = buckets.get_mut(index) {
            bucket.total = bucket.total.saturating_add(txn.amount);
            bucket.count += 1;
        }
    }
    for bucket in &mut buckets {
        bucket.pct_of_total = ratio_pct(bucket.total as f64, grand as f64);
    }
    buckets
}

fn iso_from_day_index(index: i64) -> String {
    format_date(date_from_day_index(index))
}

fn streaks_and_gaps(txns: &[Txn]) -> (Vec<Streak>, Vec<Gap>) {
    let mut days: Vec<i64> = txns.iter().map(|txn| txn.day_index).collect::<HashSet<_>>().into_iter().collect();
    days.sort_unstable();
    let mut streaks = Vec::new();
    let mut gaps = Vec::new();
    let Some(&first) = days.first() else {
        return (streaks, gaps);
    };
    let streak = |start: i64, end: i64| Streak {
        length: end - start + 1,
        start: iso_from_day_index(start),
        end: iso_from_day_index(end),
    };
    let mut run_start = first;
    let mut previous = first;
    for &day in days.iter().skip(1) {
        let difference = day - previous;
        if difference > 1 {
            streaks.push(streak(run_start, previous));
            gaps.push(Gap { days: difference, from: iso_from_day_index(previous), to: iso_from_day_index(day) });
            run_start = day;
        }
        previous = day;
    }
    streaks.push(streak(run_start, previous));
    streaks.sort_by_key(|streak| std::cmp::Reverse(streak.length));
    gaps.sort_by_key(|gap| std::cmp::Reverse(gap.days));
    (streaks, gaps)
}

pub(crate) struct CategorySeriesRow {
    pub series: Vec<i64>,
    pub color: String,
}

pub(crate) fn series_by_category(allocs: &[Alloc], months: &[String]) -> Vec<(String, CategorySeriesRow)> {
    let month_slot: HashMap<&str, usize> =
        months.iter().enumerate().map(|(index, month)| (month.as_str(), index)).collect();
    let mut by_category: OrderedMap<String, CategorySeriesRow> = OrderedMap::new();
    for alloc in allocs {
        if alloc.category == UNCATEGORIZED {
            continue;
        }
        let row = by_category.entry_or_insert_with(alloc.category.clone(), || CategorySeriesRow {
            series: vec![0; months.len()],
            color: alloc.color.clone(),
        });
        if let Some(value) = month_slot.get(alloc.month()).and_then(|slot| row.series.get_mut(*slot)) {
            *value = value.saturating_add(alloc.amount);
        }
    }
    by_category.into_entries()
}

fn positive(values: &[f64]) -> Vec<f64> {
    values.iter().copied().filter(|value| *value > 0.0).collect()
}

fn consistency(allocs: &[Alloc], months: &[String]) -> Vec<Consistency> {
    if months.is_empty() {
        return Vec::new();
    }
    let mut out: Vec<Consistency> = series_by_category(allocs, months)
        .into_iter()
        .filter_map(|(name, row)| {
            let series = floats(&row.series);
            let active = positive(&series);
            if active.len() < MIN_MONTHS {
                return None;
            }
            Some(Consistency {
                name,
                presence_pct: active.len() as f64 / months.len() as f64 * PERCENT,
                monthly_avg_all: round_minor(mean(&series)),
                monthly_avg_active: round_minor(mean(&active)),
                cv_all_months: cv(&series),
                cv_active_only: cv(&active),
                total: total_minor(row.series),
                color: row.color,
            })
        })
        .collect();
    out.sort_by(|left, right| {
        descending(left.presence_pct, right.presence_pct)
            .then_with(|| descending(right.cv_all_months, left.cv_all_months))
    });
    out
}

pub(crate) fn half_averages(series: &[f64]) -> (f64, f64) {
    let (first, second) = series.split_at_checked(series.len() / 2).unwrap_or_default();
    (mean(first), mean(second))
}

struct HalfSums {
    first: i128,
    first_len: i128,
    second: i128,
    second_len: i128,
}

impl HalfSums {
    fn of(series: &[i64]) -> Self {
        let (first, second) = series.split_at_checked(series.len() / 2).unwrap_or_default();
        let total = |part: &[i64]| part.iter().map(|value| i128::from(*value)).sum::<i128>();
        Self {
            first: total(first),
            first_len: first.len() as i128,
            second: total(second),
            second_len: second.len() as i128,
        }
    }

    fn has_growth(&self) -> bool {
        self.first != 0
    }

    fn growth_fraction(&self) -> (i128, i128) {
        let numerator = self.second * self.first_len - self.first * self.second_len;
        let denominator = self.first * self.second_len;
        if denominator < 0 {
            (-numerator, -denominator)
        } else {
            (numerator, denominator)
        }
    }

    fn compare_growth(&self, other: &Self) -> std::cmp::Ordering {
        let (left_numerator, left_denominator) = self.growth_fraction();
        let (right_numerator, right_denominator) = other.growth_fraction();
        match (left_numerator.checked_mul(right_denominator), right_numerator.checked_mul(left_denominator)) {
            (Some(left), Some(right)) => left.cmp(&right),
            _ => WideProduct::of(left_numerator, right_denominator)
                .cmp(&WideProduct::of(right_numerator, left_denominator)),
        }
    }

    fn compare_second(&self, other: &Self) -> std::cmp::Ordering {
        (self.second * other.second_len).cmp(&(other.second * self.second_len))
    }
}

const HALF_BITS: u32 = 64;
const LOW_HALF: u128 = u64::MAX as u128;

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
struct WideProduct {
    sign: std::cmp::Ordering,
    high: u128,
    low: u128,
}

impl WideProduct {
    fn of(left: i128, right: i128) -> Self {
        let sign = (left.signum() * right.signum()).cmp(&0);
        let (high, low) = multiply_unsigned(left.unsigned_abs(), right.unsigned_abs());
        Self { sign, high, low }
    }
}

impl PartialOrd for WideProduct {
    fn partial_cmp(&self, other: &Self) -> Option<std::cmp::Ordering> {
        Some(self.cmp(other))
    }
}

impl Ord for WideProduct {
    fn cmp(&self, other: &Self) -> std::cmp::Ordering {
        let magnitude = (self.high, self.low).cmp(&(other.high, other.low));
        match (self.sign, other.sign) {
            (std::cmp::Ordering::Greater, std::cmp::Ordering::Greater) => magnitude,
            (std::cmp::Ordering::Less, std::cmp::Ordering::Less) => magnitude.reverse(),
            (left, right) => left.cmp(&right),
        }
    }
}

fn multiply_unsigned(left: u128, right: u128) -> (u128, u128) {
    let (left_high, left_low) = (left >> HALF_BITS, left & LOW_HALF);
    let (right_high, right_low) = (right >> HALF_BITS, right & LOW_HALF);
    let low_low = left_low * right_low;
    let cross = left_low * right_high;
    let cross_other = left_high * right_low;
    let high_high = left_high * right_high;
    let middle = (low_low >> HALF_BITS) + (cross & LOW_HALF) + (cross_other & LOW_HALF);
    let low = (low_low & LOW_HALF) | (middle << HALF_BITS);
    let high = high_high + (cross >> HALF_BITS) + (cross_other >> HALF_BITS) + (middle >> HALF_BITS);
    (high, low)
}

fn growth(allocs: &[Alloc], months: &[String]) -> Vec<Growth> {
    if months.len() < MIN_MONTHS {
        return Vec::new();
    }
    let mut ranked: Vec<(HalfSums, Growth)> = series_by_category(allocs, months)
        .into_iter()
        .filter_map(|(name, row)| {
            let series = floats(&row.series);
            if positive(&series).len() < MIN_MONTHS {
                return None;
            }
            let (first, second) = half_averages(&series);
            let halves = HalfSums::of(&row.series);
            let slope = linear_slope(&series);
            let average = mean(&series);
            let growth = Growth {
                name,
                first_half_avg: round_minor(first),
                second_half_avg: round_minor(second),
                growth_pct: (first != 0.0).then(|| (second - first) / first * PERCENT),
                slope_per_month: round_minor(slope),
                slope_pct_of_mean: ratio_pct(slope, average),
                total: total_minor(row.series),
                color: row.color,
            };
            Some((halves, growth))
        })
        .collect();
    ranked.sort_by(|(left, _), (right, _)| match (left.has_growth(), right.has_growth()) {
        (false, false) => right.compare_second(left),
        (false, true) => std::cmp::Ordering::Less,
        (true, false) => std::cmp::Ordering::Greater,
        (true, true) => right.compare_growth(left),
    });
    ranked.into_iter().map(|(_, growth)| growth).collect()
}

fn top_spending_days(daily: &[Bucket], limit: usize) -> Vec<DayTotal> {
    let mut ranked = daily.to_vec();
    ranked.sort_by(|left, right| descending_minor(left.total, right.total));
    ranked
        .into_iter()
        .take(limit)
        .map(|bucket| DayTotal { date: bucket.key, total: bucket.total, count: bucket.count })
        .collect()
}

fn top_transactions(txns: &[Txn], limit: usize) -> Vec<TopTxn> {
    let mut ranked = txns.to_vec();
    ranked.sort_by(|left, right| descending_minor(left.amount, right.amount));
    ranked
        .into_iter()
        .take(limit)
        .map(|txn| TopTxn { id: txn.id, date: txn.date, amount: txn.amount, category: txn.category, color: txn.color })
        .collect()
}

fn daily_series(txns: &[Txn]) -> Vec<DailyPoint> {
    let (Some(first), Some(last)) = (txns.first(), txns.last()) else {
        return Vec::new();
    };
    let start = first.day_index;
    let mut totals = vec![0_i64; (last.day_index - start + 1) as usize];
    for txn in txns {
        if let Some(slot) = totals.get_mut((txn.day_index - start) as usize) {
            *slot = slot.saturating_add(txn.amount);
        }
    }
    let values = floats(&totals);
    let rolling = |position: usize, window: usize| {
        round_minor(mean(values.get((position + 1).saturating_sub(window)..=position).unwrap_or_default()))
    };
    totals
        .iter()
        .enumerate()
        .map(|(position, total)| DailyPoint {
            date: iso_from_day_index(start + position as i64),
            total: *total,
            avg7: rolling(position, SHORT_ROLLING_DAYS),
            avg30: rolling(position, LONG_ROLLING_DAYS),
        })
        .collect()
}

#[cfg(test)]
mod tests {
    use crate::input::{Expense, TagRef};
    use crate::normalize::LocalZone;
    use crate::report::{analyze, multiply_unsigned, WideProduct};

    const MANILA_MINUTES: i32 = 480;
    const TIE_MONTHS: u32 = 25;
    const EMPTY_MONTH: u32 = 20;
    const FIRST_YEAR: u32 = 2024;
    const MONTHS_PER_YEAR: u32 = 12;
    const SUBSCRIPTIONS_PESOS: u64 = 549;
    const SAVINGS_PESOS: u64 = 5_000;

    fn month_key(index: u32) -> String {
        format!("{}-{:02}", FIRST_YEAR + index / MONTHS_PER_YEAR, index % MONTHS_PER_YEAR + 1)
    }

    fn tag(id: i64, name: &str) -> TagRef {
        TagRef { id, name: name.into(), color: "#000000".into(), category: "Food".into(), is_transfer: false }
    }

    fn expense(id: i64, spent_at: String, pesos: u64, tag: TagRef) -> Expense {
        Expense {
            id,
            amount_minor: pesos * 100,
            currency_exponent: 2,
            spent_at,
            tags: vec![tag],
            main_amount_minor: None,
            main_currency_exponent: None,
        }
    }

    fn in_minor(id: i64, spent_at: String, minor: u64, tag: TagRef) -> Expense {
        Expense { amount_minor: minor, ..expense(id, spent_at, 0, tag) }
    }

    #[test]
    fn wide_products_keep_every_bit() {
        assert_eq!(multiply_unsigned(u128::MAX, u128::MAX), (u128::MAX - 1, 1));
        assert_eq!(multiply_unsigned(1 << 64, 1 << 64), (1, 0));
        assert_eq!(multiply_unsigned(123_456_789, 987_654_321), (0, 121_932_631_112_635_269));
    }

    #[test]
    fn wide_products_order_by_sign_then_magnitude() {
        let big = WideProduct::of(i128::MAX, i128::MAX);
        let bigger = WideProduct::of(i128::MIN, i128::MIN);
        let negative = WideProduct::of(i128::MAX, -i128::MAX);
        let more_negative = WideProduct::of(i128::MIN, i128::MAX);
        let zero = WideProduct::of(0, i128::MIN);
        assert!(more_negative < negative && negative < zero && zero < big && big < bigger);
        assert_eq!(WideProduct::of(6, 7), WideProduct::of(-6, -7));
    }

    #[test]
    fn growth_rows_order_correctly_when_the_exact_compare_outgrows_i128() {
        let most = i64::MAX as u64;
        let quarter = most / 4;
        let mut records = Vec::new();
        for (month, (falling, rising)) in
            [(most, quarter), (most, quarter), (quarter, most), (quarter, most)].into_iter().enumerate()
        {
            let key = month_key(month as u32);
            let id = month as i64 * 2;
            records.push(in_minor(id, format!("{key}-01T12:00:00+08:00"), falling, tag(1, "Falling")));
            records.push(in_minor(id + 1, format!("{key}-02T12:00:00+08:00"), rising, tag(2, "Rising")));
        }
        let report = analyze(&records, &LocalZone::from_offset_minutes(MANILA_MINUTES).unwrap());

        let names: Vec<&str> = report.growth.iter().map(|row| row.name.as_str()).collect();
        assert_eq!(names, vec!["Rising", "Falling"]);
    }

    #[test]
    fn growth_rows_that_tie_exactly_keep_the_order_their_tags_first_appear() {
        let mut records = Vec::new();
        for month in (0..TIE_MONTHS).filter(|month| *month != EMPTY_MONTH) {
            let id = i64::from(month) * 2;
            let key = month_key(month);
            records.push(expense(id, format!("{key}-01T12:00:00+08:00"), SUBSCRIPTIONS_PESOS, tag(1, "Subscriptions")));
            records.push(expense(id + 1, format!("{key}-02T12:00:00+08:00"), SAVINGS_PESOS, tag(2, "Savings")));
        }
        let report = analyze(&records, &LocalZone::from_offset_minutes(MANILA_MINUTES).unwrap());

        let pct: Vec<f64> = report.growth.iter().filter_map(|row| row.growth_pct).collect();
        assert_ne!(pct[0].to_bits(), pct[1].to_bits(), "the f64 display values must differ for this tie to bite");
        let names: Vec<&str> = report.growth.iter().map(|row| row.name.as_str()).collect();
        assert_eq!(names, vec!["Subscriptions", "Savings"]);
    }
}
