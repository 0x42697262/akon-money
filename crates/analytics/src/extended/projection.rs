use std::cmp::Ordering;
use std::collections::HashMap;

use serde::Serialize;

use crate::calendar::{
    add_months, day_of_year, days_in_year, month_end_day, month_universe, parse_date, MONTHS_PER_YEAR,
};
use crate::constants::{
    AVERAGE_MONTH_DAYS, DEFAULT_COLOR, FALLBACK_VOLATILITY_SHARE, PACE_STEP_DAYS, PERCENT, PROJECTION_HORIZON_MONTHS,
    PROJECTION_RECENT_MONTHS, PROJECTION_TRAILING_MONTHS, YEAR_END_AMBER_AT_MOST, YEAR_END_GREEN_BELOW,
};
use crate::extended::{dates_of, descending, group_by_category, year_of, ProjectionMethod};
use crate::normalize::Txn;
use crate::stats::{linear_slope, mean, std_pop, sum, weighted_average};

#[derive(Debug, Clone, PartialEq, Serialize)]
pub struct MonthlyTotal {
    pub month: String,
    pub total: f64,
}

#[derive(Debug, Clone, PartialEq, Serialize)]
pub struct ProjectionPoint {
    pub month: String,
    pub central: f64,
    pub low: f64,
    pub high: f64,
}

#[derive(Debug, Clone, PartialEq, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct CategoryProjection {
    pub category: String,
    pub color: String,
    pub recent: Vec<f64>,
    pub projected: f64,
    pub recent_max: f64,
    pub exceeds_recent_max: bool,
}

#[derive(Debug, Clone, PartialEq, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct ProjectionReport {
    pub method: ProjectionMethod,
    pub actual: Vec<MonthlyTotal>,
    pub forecast: Vec<ProjectionPoint>,
    pub next_month: Option<ProjectionPoint>,
    pub three_month_average: f64,
    pub direction_pct: f64,
    pub by_category: Vec<CategoryProjection>,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize)]
#[serde(rename_all = "lowercase")]
pub enum TrafficLight {
    Green,
    Amber,
    Red,
}

#[derive(Debug, Clone, PartialEq, Serialize)]
pub struct PacePoint {
    pub label: String,
    pub current: Option<f64>,
    pub prior: Option<f64>,
    pub projection: Option<f64>,
}

#[derive(Debug, Clone, PartialEq, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct YearEndCategoryProjection {
    pub category: String,
    pub color: String,
    pub projected_annual: f64,
    pub prior_annual: f64,
    pub growth_pct: Option<f64>,
    pub beat_prior: bool,
}

#[derive(Debug, Clone, PartialEq, Serialize)]
pub struct RemainingMonth {
    pub month: String,
    pub actual: Option<f64>,
    pub projected: Option<f64>,
}

#[derive(Debug, Clone, PartialEq, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct YearEndReport {
    pub year: i32,
    pub as_of_date: String,
    pub as_of_day: u32,
    pub days_in_year: u32,
    pub ytd: f64,
    pub projected_annual: f64,
    pub spent_pct_of_projection: f64,
    pub prior_year_annual: f64,
    pub traffic: TrafficLight,
    pub daily_run_rate: f64,
    pub monthly_run_rate: f64,
    pub pace: Vec<PacePoint>,
    pub categories: Vec<YearEndCategoryProjection>,
    pub remaining_months: Vec<RemainingMonth>,
}

pub(crate) fn last_n(values: &[f64], count: usize) -> &[f64] {
    values.get(values.len().saturating_sub(count)..).unwrap_or_default()
}

pub(crate) fn monthly_totals(txns: &[Txn]) -> Vec<MonthlyTotal> {
    let months = month_universe(dates_of(txns));
    let mut totals: HashMap<&str, f64> = months.iter().map(|month| (month.as_str(), 0.0)).collect();
    for txn in txns {
        if let Some(total) = totals.get_mut(txn.month()) {
            *total += txn.major();
        }
    }
    months
        .iter()
        .map(|month| MonthlyTotal {
            month: month.clone(),
            total: totals.get(month.as_str()).copied().unwrap_or_default(),
        })
        .collect()
}

fn or_if_zero(value: f64, fallback: f64) -> f64 {
    if value == 0.0 || value.is_nan() {
        fallback
    } else {
        value
    }
}

pub fn project_values(values: &[f64], method: ProjectionMethod, horizon: usize) -> Vec<ProjectionPoint> {
    let Some(last) = values.last().copied() else {
        return Vec::new();
    };
    let recent = last_n(values, PROJECTION_RECENT_MONTHS);
    let volatility = or_if_zero(std_pop(recent), mean(recent) * FALLBACK_VOLATILITY_SHARE);
    let slope = linear_slope(values);
    let trailing = mean(last_n(values, PROJECTION_TRAILING_MONTHS));
    let weighted = weighted_average(recent);
    (1..=horizon)
        .map(|step| {
            let central = match method {
                ProjectionMethod::Trailing => trailing,
                ProjectionMethod::Linear => last + slope * step as f64,
                ProjectionMethod::Weighted => weighted,
            }
            .max(0.0);
            let band = volatility * (step as f64).sqrt();
            ProjectionPoint { month: String::new(), central, low: (central - band).max(0.0), high: central + band }
        })
        .collect()
}

pub fn projection_report(txns: &[Txn], method: ProjectionMethod) -> ProjectionReport {
    let actual = monthly_totals(txns);
    let Some(last_month) = actual.last().map(|row| row.month.clone()) else {
        return ProjectionReport {
            method,
            actual,
            forecast: Vec::new(),
            next_month: None,
            three_month_average: 0.0,
            direction_pct: 0.0,
            by_category: Vec::new(),
        };
    };
    let totals: Vec<f64> = actual.iter().map(|row| row.total).collect();
    let forecast: Vec<ProjectionPoint> = project_values(&totals, method, PROJECTION_HORIZON_MONTHS)
        .into_iter()
        .enumerate()
        .map(|(step, point)| ProjectionPoint { month: add_months(&last_month, step as i32 + 1), ..point })
        .collect();
    let next_month = forecast.first().cloned();
    let three_month_average = mean(last_n(&totals, PROJECTION_TRAILING_MONTHS));
    let positions: HashMap<&str, usize> =
        actual.iter().enumerate().map(|(position, row)| (row.month.as_str(), position)).collect();
    let mut by_category: Vec<CategoryProjection> = group_by_category(txns)
        .into_iter()
        .map(|(category, rows)| {
            let mut values = vec![0.0; actual.len()];
            for txn in &rows {
                if let Some(value) = positions.get(txn.month()).and_then(|position| values.get_mut(*position)) {
                    *value += txn.major();
                }
            }
            let projected = project_values(&values, method, 1).first().map_or(0.0, |point| point.central);
            let recent = last_n(&values, PROJECTION_RECENT_MONTHS).to_vec();
            let recent_max = recent.iter().fold(0.0_f64, |high, value| high.max(*value));
            CategoryProjection {
                category,
                color: rows.first().map_or(DEFAULT_COLOR.to_string(), |txn| txn.color.clone()),
                recent,
                projected,
                recent_max,
                exceeds_recent_max: projected > recent_max && recent_max > 0.0,
            }
        })
        .collect();
    by_category.sort_by(|left, right| descending(left.projected, right.projected));
    let next_central = next_month.as_ref().map_or(0.0, |point| point.central);
    ProjectionReport {
        method,
        actual,
        forecast,
        direction_pct: if three_month_average == 0.0 {
            0.0
        } else {
            (next_central - three_month_average) / three_month_average * PERCENT
        },
        next_month,
        three_month_average,
        by_category,
    }
}

fn ordinal_of(date: &str) -> u32 {
    parse_date(date).map(day_of_year).unwrap_or_default()
}

fn cumulative_by_day(txns: &[Txn], year: i32, max_day: u32) -> Vec<f64> {
    let mut daily = vec![0.0; max_day as usize + 1];
    for txn in txns.iter().filter(|txn| year_of(&txn.date) == year) {
        let day = ordinal_of(&txn.date);
        if let Some(total) = daily.get_mut(day as usize) {
            *total += txn.major();
        }
    }
    let mut running = 0.0;
    daily
        .into_iter()
        .map(|value| {
            running += value;
            running
        })
        .collect()
}

fn traffic_for(projected: f64, prior: f64) -> TrafficLight {
    match projected {
        _ if prior == 0.0 => TrafficLight::Amber,
        _ if projected < prior * YEAR_END_GREEN_BELOW => TrafficLight::Green,
        _ if projected <= prior * YEAR_END_AMBER_AT_MOST => TrafficLight::Amber,
        _ => TrafficLight::Red,
    }
}

fn amounts_where(txns: &[&Txn], keep: impl Fn(&Txn) -> bool) -> f64 {
    let amounts: Vec<f64> = txns.iter().filter(|txn| keep(txn)).map(|txn| txn.major()).collect();
    sum(&amounts)
}

fn growth_order(left: Option<f64>, right: Option<f64>) -> Ordering {
    let left = left.unwrap_or(f64::NEG_INFINITY);
    let right = right.unwrap_or(f64::NEG_INFINITY);
    right.partial_cmp(&left).unwrap_or(Ordering::Equal)
}

pub fn year_end_report(txns: &[Txn]) -> Option<YearEndReport> {
    let latest = txns.last()?;
    let latest_date = latest.date.clone();
    let year = year_of(&latest_date);
    let as_of_day = ordinal_of(&latest_date);
    let year_days = days_in_year(year);
    let all: Vec<&Txn> = txns.iter().collect();
    let ytd = amounts_where(&all, |txn| year_of(&txn.date) == year && txn.day_index <= latest.day_index);
    let prior_year_annual = amounts_where(&all, |txn| year_of(&txn.date) == year - 1);
    let daily_run_rate = if as_of_day == 0 { 0.0 } else { ytd / as_of_day as f64 };
    let projected_annual = daily_run_rate * year_days as f64;
    let current_cum = cumulative_by_day(txns, year, as_of_day);
    let prior_cum = cumulative_by_day(txns, year - 1, year_days);

    let mut pace: Vec<PacePoint> = (1..=year_days)
        .step_by(PACE_STEP_DAYS)
        .map(|day| PacePoint {
            label: day.to_string(),
            current: (day <= as_of_day).then(|| current_cum.get(day as usize).copied().unwrap_or_default()),
            prior: prior_cum.get(day as usize).copied(),
            projection: (day >= as_of_day).then_some(ytd + daily_run_rate * (day as f64 - as_of_day as f64)),
        })
        .collect();
    if pace.last().map(|point| point.label.as_str()) != Some(year_days.to_string().as_str()) {
        pace.push(PacePoint {
            label: year_days.to_string(),
            current: None,
            prior: prior_cum.get(year_days as usize).copied(),
            projection: Some(projected_annual),
        });
    }

    let mut categories: Vec<YearEndCategoryProjection> = group_by_category(txns)
        .into_iter()
        .filter_map(|(category, rows)| {
            let ytd_category = amounts_where(&rows, |txn| year_of(&txn.date) == year);
            if ytd_category == 0.0 {
                return None;
            }
            let projected = ytd_category / as_of_day as f64 * year_days as f64;
            let prior = amounts_where(&rows, |txn| year_of(&txn.date) == year - 1);
            Some(YearEndCategoryProjection {
                category,
                color: rows.first().map_or(DEFAULT_COLOR.to_string(), |txn| txn.color.clone()),
                projected_annual: projected,
                prior_annual: prior,
                growth_pct: (prior != 0.0).then(|| (projected - prior) / prior * PERCENT),
                beat_prior: prior > 0.0 && projected > prior,
            })
        })
        .collect();
    categories.sort_by(|left, right| growth_order(left.growth_pct, right.growth_pct));

    let latest_month: u32 = latest_date.get(5..7).and_then(|month| month.parse().ok()).unwrap_or_default();
    let remaining_months = (1..=MONTHS_PER_YEAR as u32)
        .map(|month| {
            let key = format!("{year}-{month:02}");
            let actual = amounts_where(&all, |txn| txn.month() == key);
            RemainingMonth {
                actual: (month <= latest_month).then_some(actual),
                projected: (month > latest_month).then(|| daily_run_rate * month_end_day(year, month) as f64),
                month: key,
            }
        })
        .collect();

    Some(YearEndReport {
        year,
        as_of_date: latest_date,
        as_of_day,
        days_in_year: year_days,
        ytd,
        projected_annual,
        spent_pct_of_projection: if projected_annual == 0.0 { 0.0 } else { ytd / projected_annual * PERCENT },
        prior_year_annual,
        traffic: traffic_for(projected_annual, prior_year_annual),
        daily_run_rate,
        monthly_run_rate: daily_run_rate * AVERAGE_MONTH_DAYS,
        pace,
        categories,
        remaining_months,
    })
}
