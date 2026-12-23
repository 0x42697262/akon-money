use std::collections::HashMap;

use serde::{Serialize, Serializer};

use crate::calendar::month_universe;
use crate::constants::{
    ANOMALY_BASELINE_PCT, ANOMALY_MIN_ROWS, ANOMALY_MIN_Z, ANOMALY_Z_AT, DEFAULT_COLOR, EXTREME_Z_AT,
    HEATMAP_MAX_CATEGORIES, PERCENT, REACTIVATION_GAP_DAYS, ROLLING_WINDOW_DAYS, SPIKE_MULTIPLE,
};
use crate::extended::js::locale_compare;
use crate::extended::{dates_of, group_by_category, iso_from_day_index, newest_first};
use crate::normalize::Txn;
use crate::stats::{mean, median, std_pop};

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize)]
pub enum AnomalyBadge {
    Notable,
    Anomaly,
    Extreme,
}

#[derive(Debug, Clone, PartialEq, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct ZScoreAnomaly {
    pub id: i64,
    pub date: String,
    pub day_index: i64,
    pub amount: f64,
    pub category: String,
    pub color: String,
    #[serde(rename = "z")]
    pub z_score: f64,
    pub badge: AnomalyBadge,
    pub mean: f64,
    pub median: f64,
    pub std: f64,
    pub multiple_of_median: Option<f64>,
}

#[derive(Debug, Clone, PartialEq, Serialize)]
pub struct MonthlyAnomalyRate {
    pub month: String,
    pub flagged: usize,
    pub total: usize,
    pub rate: f64,
}

#[derive(Debug, Clone, PartialEq, Serialize)]
pub struct HeatmapCell {
    pub category: String,
    pub month: String,
    pub count: usize,
}

#[derive(Debug, Clone, PartialEq, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct ZScoreReport {
    pub anomalies: Vec<ZScoreAnomaly>,
    pub monthly_rates: Vec<MonthlyAnomalyRate>,
    pub heatmap_months: Vec<String>,
    pub heatmap_categories: Vec<String>,
    pub heatmap: Vec<HeatmapCell>,
    pub baseline_pct: f64,
}

#[derive(Debug, Clone, PartialEq, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct RollingPoint {
    pub id: i64,
    pub date: String,
    pub day_index: i64,
    pub amount: f64,
    pub rolling_median: f64,
    pub last30_max: f64,
    pub is_flagged: bool,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize)]
pub enum RollingLabel {
    #[serde(rename = "Fresh return")]
    FreshReturn,
    Spike,
    #[serde(rename = "Fresh spike")]
    FreshSpike,
}

#[derive(Debug, Clone, PartialEq, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct RollingAnomaly {
    pub id: i64,
    pub date: String,
    pub day_index: i64,
    pub amount: f64,
    pub category: String,
    pub color: String,
    pub rolling_median: f64,
    pub last30_max: f64,
    pub gap_days: Option<i64>,
    pub ratio_to_median: Option<f64>,
    pub ratio_to_max: Option<f64>,
    pub flags_both: bool,
    pub label: RollingLabel,
}

#[derive(Debug, Clone, PartialEq, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct ReactivationPeriod {
    pub start: String,
    pub end: String,
    pub start_day: i64,
    pub end_day: i64,
}

#[derive(Debug, Clone, PartialEq, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct ReactivationMark {
    pub date: String,
    pub day_index: i64,
    pub gap_days: i64,
}

#[derive(Debug, Clone, PartialEq, Serialize)]
pub struct ReactivationLane {
    pub category: String,
    pub color: String,
    pub periods: Vec<ReactivationPeriod>,
    pub marks: Vec<ReactivationMark>,
}

#[derive(Debug, Clone, PartialEq)]
pub struct CategoryRollingSeries {
    pub category: String,
    pub points: Vec<RollingPoint>,
}

#[derive(Debug, Clone, PartialEq, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct RollingReport {
    pub anomalies: Vec<RollingAnomaly>,
    pub categories: Vec<String>,
    #[serde(serialize_with = "series_as_map")]
    pub series_by_category: Vec<CategoryRollingSeries>,
    pub reactivations: Vec<ReactivationLane>,
    pub min_day: i64,
    pub max_day: i64,
}

fn series_as_map<S: Serializer>(series: &[CategoryRollingSeries], serializer: S) -> Result<S::Ok, S::Error> {
    serializer.collect_map(series.iter().map(|entry| (&entry.category, &entry.points)))
}

fn badge_for(z_score: f64) -> AnomalyBadge {
    match z_score {
        _ if z_score >= EXTREME_Z_AT => AnomalyBadge::Extreme,
        _ if z_score >= ANOMALY_Z_AT => AnomalyBadge::Anomaly,
        _ => AnomalyBadge::Notable,
    }
}

fn count_into(counts: &mut HashMap<String, usize>, key: &str) {
    *counts.entry(key.to_string()).or_default() += 1;
}

pub fn z_score_report(txns: &[Txn]) -> ZScoreReport {
    let mut anomalies = Vec::new();
    for (category, rows) in group_by_category(txns) {
        if rows.len() < ANOMALY_MIN_ROWS {
            continue;
        }
        let amounts: Vec<f64> = rows.iter().map(|txn| txn.major()).collect();
        let average = mean(&amounts);
        let sigma = std_pop(&amounts);
        let middle = median(&amounts);
        for txn in rows {
            let z_score = if sigma == 0.0 { 0.0 } else { (txn.major() - average) / sigma };
            if z_score <= ANOMALY_MIN_Z {
                continue;
            }
            anomalies.push(ZScoreAnomaly {
                id: txn.id,
                date: txn.date.clone(),
                day_index: txn.day_index,
                amount: txn.major(),
                category: category.clone(),
                color: txn.color.clone(),
                z_score,
                badge: badge_for(z_score),
                mean: average,
                median: middle,
                std: sigma,
                multiple_of_median: (middle > 0.0).then(|| txn.major() / middle),
            });
        }
    }
    anomalies.sort_by(|left, right| newest_first((left.day_index, left.id), (right.day_index, right.id)));

    let months = month_universe(dates_of(txns));
    let mut total_by_month = HashMap::new();
    for txn in txns {
        count_into(&mut total_by_month, txn.month());
    }
    let mut flagged_by_month = HashMap::new();
    let mut heat_counts: HashMap<(String, String), usize> = HashMap::new();
    let mut category_counts: Vec<(String, usize)> = Vec::new();
    for anomaly in &anomalies {
        let month = crate::calendar::month_of(&anomaly.date).to_string();
        count_into(&mut flagged_by_month, &month);
        *heat_counts.entry((anomaly.category.clone(), month)).or_default() += 1;
        match category_counts.iter_mut().find(|(category, _)| *category == anomaly.category) {
            Some((_, count)) => *count += 1,
            None => category_counts.push((anomaly.category.clone(), 1)),
        }
    }
    category_counts.sort_by_key(|(_, count)| std::cmp::Reverse(*count));
    let heatmap_categories: Vec<String> =
        category_counts.into_iter().map(|(category, _)| category).take(HEATMAP_MAX_CATEGORIES).collect();
    let heatmap = heatmap_categories
        .iter()
        .flat_map(|category| {
            months.iter().map(|month| HeatmapCell {
                category: category.clone(),
                month: month.clone(),
                count: heat_counts.get(&(category.clone(), month.clone())).copied().unwrap_or_default(),
            })
        })
        .collect();
    let monthly_rates = months
        .iter()
        .map(|month| {
            let total = total_by_month.get(month).copied().unwrap_or_default();
            let flagged = flagged_by_month.get(month).copied().unwrap_or_default();
            let rate = if total == 0 { 0.0 } else { flagged as f64 / total as f64 * PERCENT };
            MonthlyAnomalyRate { month: month.clone(), flagged, total, rate }
        })
        .collect();

    ZScoreReport {
        anomalies,
        monthly_rates,
        heatmap_months: months,
        heatmap_categories,
        heatmap,
        baseline_pct: ANOMALY_BASELINE_PCT,
    }
}

fn rolling_label(fresh_return: bool, spike: bool) -> RollingLabel {
    match (fresh_return, spike) {
        (true, true) => RollingLabel::FreshSpike,
        (true, false) => RollingLabel::FreshReturn,
        _ => RollingLabel::Spike,
    }
}

pub fn rolling_report(txns: &[Txn]) -> RollingReport {
    let groups = group_by_category(txns);
    let mut anomalies = Vec::new();
    let mut series_by_category = Vec::new();
    let mut reactivations = Vec::new();
    let min_day = txns.first().map_or(0, |txn| txn.day_index);
    let max_day = txns.last().map_or(min_day, |txn| txn.day_index);

    for (category, rows) in &groups {
        let mut sorted = rows.clone();
        sorted.sort_by(|left, right| left.day_index.cmp(&right.day_index).then(left.id.cmp(&right.id)));
        let mut points = Vec::new();
        let mut lane = ReactivationLane {
            category: category.clone(),
            color: sorted.first().map_or(DEFAULT_COLOR.to_string(), |txn| txn.color.clone()),
            periods: Vec::new(),
            marks: Vec::new(),
        };
        let mut period_start = sorted.first().map_or(0, |txn| txn.day_index);
        let mut recent_start = 0;

        for (position, txn) in sorted.iter().enumerate() {
            let history = sorted.get(..position).unwrap_or_default();
            while history.get(recent_start).is_some_and(|row| row.day_index < txn.day_index - ROLLING_WINDOW_DAYS) {
                recent_start += 1;
            }
            let recent: Vec<f64> =
                history.get(recent_start..).unwrap_or_default().iter().map(|row| row.major()).collect();
            let rolling_median = if recent.is_empty() {
                median(&history.iter().map(|row| row.major()).collect::<Vec<f64>>())
            } else {
                median(&recent)
            };
            let last30_max = recent.iter().fold(0.0_f64, |high, amount| high.max(*amount));
            let previous = position.checked_sub(1).and_then(|index| sorted.get(index)).copied();
            let gap_days = previous.map(|row| txn.day_index - row.day_index);
            let fresh_return = gap_days.is_some_and(|gap| gap >= REACTIVATION_GAP_DAYS);
            let median_spike = rolling_median > 0.0 && txn.major() >= rolling_median * SPIKE_MULTIPLE;
            let max_spike = last30_max > 0.0 && txn.major() >= last30_max * SPIKE_MULTIPLE;
            let spike = median_spike || max_spike;
            let is_flagged = fresh_return || spike;

            if let (Some(previous), Some(gap)) = (previous, gap_days.filter(|_| fresh_return)) {
                lane.periods.push(ReactivationPeriod {
                    start: iso_from_day_index(period_start),
                    end: previous.date.clone(),
                    start_day: period_start,
                    end_day: previous.day_index,
                });
                lane.marks.push(ReactivationMark { date: txn.date.clone(), day_index: txn.day_index, gap_days: gap });
                period_start = txn.day_index;
            }

            points.push(RollingPoint {
                id: txn.id,
                date: txn.date.clone(),
                day_index: txn.day_index,
                amount: txn.major(),
                rolling_median,
                last30_max,
                is_flagged,
            });
            if is_flagged {
                anomalies.push(RollingAnomaly {
                    id: txn.id,
                    date: txn.date.clone(),
                    day_index: txn.day_index,
                    amount: txn.major(),
                    category: category.clone(),
                    color: txn.color.clone(),
                    rolling_median,
                    last30_max,
                    gap_days,
                    ratio_to_median: (rolling_median > 0.0).then(|| txn.major() / rolling_median),
                    ratio_to_max: (last30_max > 0.0).then(|| txn.major() / last30_max),
                    flags_both: fresh_return && spike,
                    label: rolling_label(fresh_return, spike),
                });
            }
        }

        if let Some(last) = sorted.last() {
            lane.periods.push(ReactivationPeriod {
                start: iso_from_day_index(period_start),
                end: last.date.clone(),
                start_day: period_start,
                end_day: last.day_index,
            });
        }
        series_by_category.push(CategoryRollingSeries { category: category.clone(), points });
        if !lane.marks.is_empty() {
            reactivations.push(lane);
        }
    }

    anomalies.sort_by(|left, right| newest_first((left.day_index, left.id), (right.day_index, right.id)));
    let mut by_size: Vec<(&String, usize)> = groups.iter().map(|(category, rows)| (category, rows.len())).collect();
    by_size.sort_by_key(|(_, size)| std::cmp::Reverse(*size));
    reactivations.sort_by(|left: &ReactivationLane, right: &ReactivationLane| {
        right.marks.len().cmp(&left.marks.len()).then_with(|| locale_compare(&left.category, &right.category))
    });
    RollingReport {
        anomalies,
        categories: by_size.into_iter().map(|(category, _)| category.clone()).collect(),
        series_by_category,
        reactivations,
        min_day,
        max_day,
    }
}
