pub mod anomalies;
pub mod impulse;
pub mod insights;
pub mod js;
pub mod momentum;
pub mod projection;
pub mod scenarios;

use std::cmp::Ordering;

use serde::Serialize;

use crate::calendar::{date_from_day_index, format_date};
use crate::constants::ESSENTIAL_KEYWORDS;
use crate::input::Expense;
use crate::normalize::{filter_by_date_range, normalize, LocalZone, Txn};
use crate::stats::group_by;

use self::anomalies::{rolling_report, z_score_report, RollingReport, ZScoreReport};
use self::impulse::{impulse_report, ImpulseReport};
use self::insights::{dashboard_insights, InsightSources, MetricLinkInsight};
use self::momentum::{momentum_report, MomentumReport};
use self::projection::{projection_report, year_end_report, ProjectionReport, YearEndReport};
use self::scenarios::{scenario_report, ScenarioReport};

#[derive(Debug, Clone, Copy, Default, PartialEq, Eq, Serialize)]
#[serde(rename_all = "lowercase")]
pub enum ProjectionMethod {
    Trailing,
    Linear,
    #[default]
    Weighted,
}

#[derive(Debug, Clone, Default, PartialEq)]
pub struct ExtendedOptions {
    pub impulse_threshold: Option<f64>,
    pub impulse_categories: Vec<String>,
    pub projection_method: ProjectionMethod,
    pub from: String,
    pub to: String,
}

#[derive(Debug, Clone, PartialEq, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct ExtendedReport {
    pub transactions: Vec<Txn>,
    pub z_score: ZScoreReport,
    pub rolling: RollingReport,
    pub impulse: ImpulseReport,
    pub momentum: MomentumReport,
    pub projection: ProjectionReport,
    pub year_end: Option<YearEndReport>,
    pub scenarios: ScenarioReport,
    pub insights: Vec<MetricLinkInsight>,
}

pub(crate) fn group_by_category(txns: &[Txn]) -> Vec<(String, Vec<&Txn>)> {
    group_by(txns.iter(), |txn| txn.category.clone())
}

pub(crate) fn dates_of(txns: &[Txn]) -> impl Iterator<Item = &str> {
    txns.iter().map(|txn| txn.date.as_str())
}

pub(crate) fn iso_from_day_index(index: i64) -> String {
    format_date(date_from_day_index(index))
}

pub(crate) fn newest_first(left: (i64, i64), right: (i64, i64)) -> Ordering {
    right.cmp(&left)
}

pub(crate) fn year_of(date: &str) -> i32 {
    date.get(..4).and_then(|year| year.parse().ok()).unwrap_or_default()
}

pub(crate) fn descending(left: f64, right: f64) -> Ordering {
    right.partial_cmp(&left).unwrap_or(Ordering::Equal)
}

pub fn is_default_discretionary(category: &str) -> bool {
    let lowered = category.to_lowercase();
    !ESSENTIAL_KEYWORDS.iter().any(|keyword| lowered.contains(keyword))
}

fn spending_txns(records: &[Expense], zone: &LocalZone) -> Vec<Txn> {
    normalize(records, zone).into_iter().filter(|txn| txn.is_spending).collect()
}

pub fn extended_metrics(records: &[Expense], options: &ExtendedOptions, zone: &LocalZone) -> ExtendedReport {
    let unfiltered = options.from.is_empty() && options.to.is_empty();
    let scoped_records =
        if unfiltered { records.to_vec() } else { filter_by_date_range(records, &options.from, &options.to, zone) };
    let scoped = spending_txns(&scoped_records, zone);
    let full = if unfiltered { scoped.clone() } else { spending_txns(records, zone) };

    let projection = projection_report(&scoped, options.projection_method);
    let full_projection =
        if unfiltered { projection.clone() } else { projection_report(&full, options.projection_method) };

    let z_score = z_score_report(&scoped);
    let impulse =
        impulse_report(&scoped_records, &scoped, options.impulse_threshold, &options.impulse_categories, zone);
    let momentum = momentum_report(&scoped);
    let year_end = year_end_report(&full);
    let scenarios = scenario_report(&full, &full_projection);
    let insights = dashboard_insights(&InsightSources {
        z_score: &z_score,
        impulse: &impulse,
        momentum: &momentum,
        projection: &projection,
        year_end: year_end.as_ref(),
        scenarios: &scenarios,
    });

    ExtendedReport {
        rolling: rolling_report(&scoped),
        transactions: scoped,
        z_score,
        impulse,
        momentum,
        projection,
        year_end,
        scenarios,
        insights,
    }
}
