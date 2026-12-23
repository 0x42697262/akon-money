use std::collections::HashMap;

use serde::Serialize;

use crate::constants::{
    DAYS_PER_WEEK, MOMENTUM_HIGH_RATIO, MOMENTUM_LARGE_FLOOR, MOMENTUM_LOW_RATIO, MOMENTUM_RATIO_BINS, NEUTRAL_RATIO,
    P90, PERCENT,
};
use crate::extended::{descending, iso_from_day_index, newest_first};
use crate::normalize::Txn;
use crate::ordered::OrderedMap;
use crate::stats::{mean, percentile, sum};

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize)]
pub enum MomentumLabel {
    #[serde(rename = "restraint spender")]
    Restraint,
    #[serde(rename = "neutral spender")]
    Neutral,
    #[serde(rename = "momentum spender")]
    Momentum,
}

#[derive(Debug, Clone, PartialEq, Serialize)]
pub struct MomentumBar {
    pub date: String,
    pub total: f64,
}

#[derive(Debug, Clone, PartialEq, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct MomentumEvent {
    pub id: i64,
    pub date: String,
    pub day_index: i64,
    pub amount: f64,
    pub category: String,
    pub color: String,
    pub pre_total: f64,
    pub post_total: f64,
    pub baseline_week: f64,
    pub ratio: f64,
    pub pre_bars: Vec<MomentumBar>,
    pub post_bars: Vec<MomentumBar>,
}

#[derive(Debug, Clone, PartialEq, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct MomentumCategory {
    pub category: String,
    pub color: String,
    pub count: usize,
    pub average_ratio: f64,
}

#[derive(Debug, Clone, PartialEq, Serialize)]
pub struct RatioBin {
    pub label: String,
    pub count: usize,
}

#[derive(Debug, Clone, PartialEq, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct MomentumReport {
    pub label: MomentumLabel,
    pub average_ratio: f64,
    pub change_pct: f64,
    pub large_threshold: f64,
    pub normal_week: f64,
    pub events: Vec<MomentumEvent>,
    pub ratio_bins: Vec<RatioBin>,
    pub by_category: Vec<MomentumCategory>,
}

pub(crate) fn daily_totals(txns: &[Txn]) -> HashMap<i64, f64> {
    let mut totals = HashMap::new();
    for txn in txns {
        *totals.entry(txn.day_index).or_insert(0.0) += txn.major();
    }
    totals
}

fn sum_day_range(totals: &HashMap<i64, f64>, start: i64, end: i64) -> f64 {
    (start..=end).fold(0.0, |total, day| total + totals.get(&day).copied().unwrap_or_default())
}

fn bars_for_range(totals: &HashMap<i64, f64>, start: i64, end: i64) -> Vec<MomentumBar> {
    (start..=end)
        .map(|day| MomentumBar { date: iso_from_day_index(day), total: totals.get(&day).copied().unwrap_or_default() })
        .collect()
}

fn truthy_or(value: f64, fallback: f64) -> f64 {
    if value == 0.0 || value.is_nan() {
        fallback
    } else {
        value
    }
}

fn label_for(average_ratio: f64) -> MomentumLabel {
    match average_ratio {
        _ if average_ratio >= MOMENTUM_HIGH_RATIO => MomentumLabel::Momentum,
        _ if average_ratio <= MOMENTUM_LOW_RATIO => MomentumLabel::Restraint,
        _ => MomentumLabel::Neutral,
    }
}

pub fn momentum_report(txns: &[Txn]) -> MomentumReport {
    let amounts: Vec<f64> = txns.iter().map(|txn| txn.major()).collect();
    let large_threshold = MOMENTUM_LARGE_FLOOR.max(percentile(&amounts, P90));
    let totals = daily_totals(txns);
    let first_day = txns.first().map_or(0, |txn| txn.day_index);
    let last_day = txns.last().map_or(first_day, |txn| txn.day_index);
    let range_days = (last_day - first_day + 1).max(1);
    let normal_week = sum(&amounts) / range_days as f64 * DAYS_PER_WEEK as f64;
    let mut events: Vec<MomentumEvent> = txns
        .iter()
        .filter(|txn| txn.major() >= large_threshold)
        .map(|txn| {
            let pre = (txn.day_index - DAYS_PER_WEEK, txn.day_index - 1);
            let post = (txn.day_index + 1, txn.day_index + DAYS_PER_WEEK);
            let pre_total = sum_day_range(&totals, pre.0, pre.1);
            let post_total = sum_day_range(&totals, post.0, post.1);
            let baseline_week = truthy_or(normal_week, truthy_or(pre_total, 1.0));
            MomentumEvent {
                id: txn.id,
                date: txn.date.clone(),
                day_index: txn.day_index,
                amount: txn.major(),
                category: txn.category.clone(),
                color: txn.color.clone(),
                pre_total,
                post_total,
                baseline_week,
                ratio: post_total / baseline_week,
                pre_bars: bars_for_range(&totals, pre.0, pre.1),
                post_bars: bars_for_range(&totals, post.0, post.1),
            }
        })
        .collect();
    events.sort_by(|left, right| newest_first((left.day_index, left.id), (right.day_index, right.id)));

    let ratios: Vec<f64> = events.iter().map(|event| event.ratio).collect();
    let average_ratio = if events.is_empty() { NEUTRAL_RATIO } else { mean(&ratios) };
    let mut by_category: OrderedMap<String, (String, Vec<f64>)> = OrderedMap::new();
    for event in &events {
        by_category
            .entry_or_insert_with(event.category.clone(), || (event.color.clone(), Vec::new()))
            .1
            .push(event.ratio);
    }
    let mut by_category: Vec<MomentumCategory> = by_category
        .into_entries()
        .into_iter()
        .map(|(category, (color, ratios))| MomentumCategory {
            category,
            color,
            count: ratios.len(),
            average_ratio: mean(&ratios),
        })
        .collect();
    by_category.sort_by(|left, right| descending(left.average_ratio, right.average_ratio));

    MomentumReport {
        label: label_for(average_ratio),
        average_ratio,
        change_pct: (average_ratio - NEUTRAL_RATIO) * PERCENT,
        large_threshold,
        normal_week,
        ratio_bins: MOMENTUM_RATIO_BINS
            .iter()
            .map(|(label, min, max)| RatioBin {
                label: label.to_string(),
                count: ratios.iter().filter(|ratio| **ratio >= *min && **ratio < *max).count(),
            })
            .collect(),
        events,
        by_category,
    }
}
