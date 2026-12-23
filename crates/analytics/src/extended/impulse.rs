use std::collections::{HashMap, HashSet};

use serde::Serialize;

use crate::calendar::{month_universe, parse_date, weekday_of, WEEKDAYS};
use crate::constants::{
    AFTERNOON_ENDS_HOUR, DEFAULT_COLOR, IMPULSE_FALLBACK_THRESHOLD, IMPULSE_FLAT_BAND_PCT, IMPULSE_MAX_THRESHOLD,
    IMPULSE_MIN_THRESHOLD, IMPULSE_PERCENTILE, IMPULSE_THRESHOLD_STEP, MORNING_ENDS_HOUR, NIGHT_ENDS_HOUR, PERCENT,
    UNKNOWN_HOUR,
};
use crate::extended::js::js_round;
use crate::extended::{dates_of, is_default_discretionary};
use crate::input::Expense;
use crate::normalize::{LocalZone, Txn};
use crate::ordered::OrderedMap;
use crate::stats::{percentile, sum};

pub const DAY_PERIODS: [&str; 4] = ["Night", "Morning", "Afternoon", "Evening"];

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize)]
#[serde(rename_all = "lowercase")]
pub enum Trend {
    Up,
    Down,
    Flat,
}

#[derive(Debug, Clone, PartialEq, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct ImpulseCategory {
    pub category: String,
    pub color: String,
    pub count: usize,
    pub total: f64,
    pub default_included: bool,
}

#[derive(Debug, Clone, PartialEq, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct ImpulseMonthly {
    pub month: String,
    pub impulse_count: usize,
    pub total_count: usize,
    pub impulse_total: f64,
    pub rate: f64,
}

#[derive(Debug, Clone, PartialEq, Serialize)]
pub struct ImpulseWeekday {
    pub weekday: String,
    pub count: usize,
    pub total: f64,
}

#[derive(Debug, Clone, PartialEq, Serialize)]
pub struct ImpulseHeatCell {
    pub weekday: String,
    pub period: String,
    pub count: usize,
    pub total: f64,
}

#[derive(Debug, Clone, PartialEq, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct ImpulseReport {
    pub default_threshold: f64,
    pub threshold: f64,
    pub available_categories: Vec<ImpulseCategory>,
    pub active_categories: Vec<String>,
    pub current_month: String,
    pub rate: f64,
    pub total: f64,
    pub count: usize,
    pub average: f64,
    pub trend: Trend,
    pub trend_delta_pct: f64,
    pub top_categories: Vec<ImpulseCategory>,
    pub monthly: Vec<ImpulseMonthly>,
    pub weekday: Vec<ImpulseWeekday>,
    pub day_time: Vec<ImpulseHeatCell>,
}

#[derive(Default, Clone, Copy)]
struct Tally {
    count: usize,
    total: f64,
}

impl Tally {
    fn add(&mut self, amount: f64) {
        self.count += 1;
        self.total += amount;
    }
}

const DAY_PERIOD_ENDS: [u32; 3] = [NIGHT_ENDS_HOUR, MORNING_ENDS_HOUR, AFTERNOON_ENDS_HOUR];

fn period_of_hour(hour: u32) -> &'static str {
    let index = DAY_PERIOD_ENDS.iter().position(|end| hour < *end).unwrap_or(DAY_PERIOD_ENDS.len());
    DAY_PERIODS.get(index).copied().unwrap_or_default()
}

pub fn default_impulse_threshold(txns: &[Txn]) -> f64 {
    let amounts: Vec<f64> = txns.iter().map(|txn| txn.major()).collect();
    let p35 = percentile(&amounts, IMPULSE_PERCENTILE);
    if p35 == 0.0 || p35.is_nan() {
        return IMPULSE_FALLBACK_THRESHOLD;
    }
    (js_round(p35 / IMPULSE_THRESHOLD_STEP) * IMPULSE_THRESHOLD_STEP)
        .clamp(IMPULSE_MIN_THRESHOLD, IMPULSE_MAX_THRESHOLD)
}

fn trend_of(delta: f64) -> Trend {
    match delta {
        _ if delta.abs() < IMPULSE_FLAT_BAND_PCT => Trend::Flat,
        _ if delta > 0.0 => Trend::Up,
        _ => Trend::Down,
    }
}

fn rate_pct(part: usize, whole: usize) -> f64 {
    if whole == 0 {
        0.0
    } else {
        part as f64 / whole as f64 * PERCENT
    }
}

pub fn impulse_report(
    records: &[Expense],
    txns: &[Txn],
    threshold: Option<f64>,
    categories: &[String],
    zone: &LocalZone,
) -> ImpulseReport {
    let default_threshold = default_impulse_threshold(txns);
    let threshold = threshold.unwrap_or(default_threshold);
    let mut totals: OrderedMap<String, (String, Tally)> = OrderedMap::new();
    for txn in txns {
        totals.entry_or_insert_with(txn.category.clone(), || (txn.color.clone(), Tally::default())).1.add(txn.major());
    }
    let mut available_categories: Vec<ImpulseCategory> = totals
        .into_entries()
        .into_iter()
        .map(|(category, (color, tally))| ImpulseCategory {
            default_included: is_default_discretionary(&category),
            color: if color.is_empty() { DEFAULT_COLOR.to_string() } else { color },
            category,
            count: tally.count,
            total: tally.total,
        })
        .collect();
    available_categories.sort_by(|left, right| {
        right.count.cmp(&left.count).then(right.total.partial_cmp(&left.total).unwrap_or(std::cmp::Ordering::Equal))
    });
    let active_categories: Vec<String> = if categories.is_empty() {
        available_categories.iter().filter(|row| row.default_included).map(|row| row.category.clone()).collect()
    } else {
        categories.to_vec()
    };
    let active: HashSet<&str> = active_categories.iter().map(String::as_str).collect();
    let spent_at_by_id: HashMap<i64, &str> =
        records.iter().map(|record| (record.id, record.spent_at.as_str())).collect();
    let months = month_universe(dates_of(txns));
    let current_month = months.last().cloned().unwrap_or_default();
    let impulses: Vec<&Txn> =
        txns.iter().filter(|txn| txn.major() <= threshold && active.contains(txn.category.as_str())).collect();
    let impulse_ids: HashSet<i64> = impulses.iter().map(|txn| txn.id).collect();

    let monthly: Vec<ImpulseMonthly> = months
        .iter()
        .map(|month| {
            let all: Vec<&Txn> = txns.iter().filter(|txn| txn.month() == month).collect();
            let picked: Vec<f64> =
                all.iter().filter(|txn| impulse_ids.contains(&txn.id)).map(|txn| txn.major()).collect();
            ImpulseMonthly {
                month: month.clone(),
                impulse_count: picked.len(),
                total_count: all.len(),
                impulse_total: sum(&picked),
                rate: rate_pct(picked.len(), all.len()),
            }
        })
        .collect();
    let empty =
        ImpulseMonthly { month: String::new(), impulse_count: 0, total_count: 0, impulse_total: 0.0, rate: 0.0 };
    let current = monthly.last().cloned().unwrap_or(empty);
    let previous =
        monthly.len().checked_sub(2).and_then(|index| monthly.get(index)).cloned().unwrap_or_else(|| current.clone());
    let trend_delta_pct = current.rate - previous.rate;

    let mut by_category: OrderedMap<String, ImpulseCategory> = OrderedMap::new();
    for txn in impulses.iter().filter(|txn| txn.month() == current_month) {
        let row = by_category.entry_or_insert_with(txn.category.clone(), || ImpulseCategory {
            category: txn.category.clone(),
            color: txn.color.clone(),
            count: 0,
            total: 0.0,
            default_included: is_default_discretionary(&txn.category),
        });
        row.count += 1;
        row.total += txn.major();
    }
    let mut top_categories: Vec<ImpulseCategory> = by_category.into_entries().into_iter().map(|(_, row)| row).collect();
    top_categories.sort_by(|left, right| {
        right.count.cmp(&left.count).then(right.total.partial_cmp(&left.total).unwrap_or(std::cmp::Ordering::Equal))
    });

    let mut weekday_tallies: HashMap<&'static str, Tally> = HashMap::new();
    let mut heat_tallies: HashMap<(&'static str, &'static str), Tally> = HashMap::new();
    for txn in &impulses {
        let weekday = parse_date(&txn.date).map(weekday_of).unwrap_or_default();
        let hour = spent_at_by_id.get(&txn.id).and_then(|spent_at| zone.local_hour(spent_at)).unwrap_or(UNKNOWN_HOUR);
        weekday_tallies.entry(weekday).or_default().add(txn.major());
        heat_tallies.entry((weekday, period_of_hour(hour))).or_default().add(txn.major());
    }

    ImpulseReport {
        default_threshold,
        threshold,
        available_categories,
        active_categories,
        current_month,
        rate: current.rate,
        total: current.impulse_total,
        count: current.impulse_count,
        average: if current.impulse_count == 0 { 0.0 } else { current.impulse_total / current.impulse_count as f64 },
        trend: trend_of(trend_delta_pct),
        trend_delta_pct,
        top_categories,
        monthly,
        weekday: WEEKDAYS
            .iter()
            .map(|weekday| {
                let tally = weekday_tallies.get(weekday).copied().unwrap_or_default();
                ImpulseWeekday { weekday: weekday.to_string(), count: tally.count, total: tally.total }
            })
            .collect(),
        day_time: WEEKDAYS
            .iter()
            .flat_map(|weekday| {
                DAY_PERIODS.iter().map(|period| {
                    let tally = heat_tallies.get(&(*weekday, *period)).copied().unwrap_or_default();
                    ImpulseHeatCell {
                        weekday: weekday.to_string(),
                        period: period.to_string(),
                        count: tally.count,
                        total: tally.total,
                    }
                })
            })
            .collect(),
    }
}
