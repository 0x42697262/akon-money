use serde::Serialize;

use crate::constants::{
    INSIGHT_IMPULSE_MONTHS, INSIGHT_MIN_EVENTS, INSIGHT_RECENT_EVENTS, INSIGHT_TOP_ANOMALY_CATEGORIES, MAX_INSIGHTS,
    MOMENTUM_HIGH_RATIO, PROJECTION_TRAILING_MONTHS,
};
use crate::extended::anomalies::ZScoreReport;
use crate::extended::impulse::ImpulseReport;
use crate::extended::js::js_round;
use crate::extended::momentum::MomentumReport;
use crate::extended::projection::{ProjectionReport, YearEndReport};
use crate::extended::scenarios::{ScenarioPresetKind, ScenarioReport};

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize)]
#[serde(rename_all = "kebab-case")]
pub enum InsightMetric {
    Anomalies,
    Rolling,
    Impulse,
    Momentum,
    Projection,
    YearEnd,
    Scenarios,
}

/// One dashboard sentence as a code with its values; the entry layer renders it from its catalog.
#[derive(Debug, Clone, PartialEq, Serialize)]
#[serde(tag = "code", rename_all = "kebab-case", rename_all_fields = "camelCase")]
pub enum InsightText {
    /// `high` of the last `recent` large purchases had a high momentum ratio; `category` has the
    /// highest average ratio.
    Momentum { high: usize, recent: usize, category: String, ratio: f64 },
    /// `flagged` anomalies this month, `previous` last month, mostly in `categories` (empty when
    /// no category stands out).
    Anomalies { flagged: usize, previous: Option<usize>, categories: Vec<String> },
    /// The impulse rate moved from `from_pct` to `to_pct` over the last `months` months.
    Impulse { from_pct: f64, to_pct: f64, months: usize, driver: Option<String> },
    /// At the current pace `category` passes last year's total on day `day` of the year.
    YearEnd { category: String, day: u32 },
    /// Applying `preset` for a year saves `savings` (major units).
    Scenario { preset: ScenarioPresetKind, savings: f64 },
    /// Next month projects `pct` percent above (or below) the trailing `months`-month average.
    Projection { above: bool, pct: f64, months: usize },
}

#[derive(Debug, Clone, PartialEq, Serialize)]
pub struct MetricLinkInsight {
    pub metric: InsightMetric,
    pub text: InsightText,
}

pub struct InsightSources<'a> {
    pub z_score: &'a ZScoreReport,
    pub impulse: &'a ImpulseReport,
    pub momentum: &'a MomentumReport,
    pub projection: &'a ProjectionReport,
    pub year_end: Option<&'a YearEndReport>,
    pub scenarios: &'a ScenarioReport,
}

fn momentum_insight(momentum: &MomentumReport) -> Option<InsightText> {
    let recent = momentum.events.get(..momentum.events.len().min(INSIGHT_RECENT_EVENTS)).unwrap_or_default();
    let top = momentum.by_category.first()?;
    if recent.len() < INSIGHT_MIN_EVENTS {
        return None;
    }
    let high = recent.iter().filter(|event| event.ratio >= MOMENTUM_HIGH_RATIO).count();
    Some(InsightText::Momentum {
        high,
        recent: recent.len(),
        category: top.category.clone(),
        ratio: top.average_ratio,
    })
}

fn anomaly_insight(z_score: &ZScoreReport) -> Option<InsightText> {
    let rates = &z_score.monthly_rates;
    let current = rates.last().filter(|rate| rate.flagged > 0)?;
    let previous = rates.len().checked_sub(2).and_then(|index| rates.get(index)).map(|previous| previous.flagged);
    let categories = z_score.heatmap_categories.iter().take(INSIGHT_TOP_ANOMALY_CATEGORIES).cloned().collect();
    Some(InsightText::Anomalies { flagged: current.flagged, previous, categories })
}

fn impulse_insight(impulse: &ImpulseReport) -> Option<InsightText> {
    let monthly = &impulse.monthly;
    if monthly.len() < INSIGHT_IMPULSE_MONTHS {
        return None;
    }
    let first = monthly.get(monthly.len() - INSIGHT_IMPULSE_MONTHS)?;
    let last = monthly.last()?;
    let driver = impulse.top_categories.first().filter(|top| !top.category.is_empty()).map(|top| top.category.clone());
    Some(InsightText::Impulse { from_pct: first.rate, to_pct: last.rate, months: INSIGHT_IMPULSE_MONTHS, driver })
}

fn year_end_insight(year_end: Option<&YearEndReport>) -> Option<InsightText> {
    let year_end = year_end?;
    let runaway = year_end.categories.iter().find(|category| category.beat_prior && category.prior_annual > 0.0)?;
    let days = year_end.days_in_year as f64;
    let day = js_round(runaway.prior_annual / runaway.projected_annual * days).max(1.0).min(days);
    Some(InsightText::YearEnd { category: runaway.category.clone(), day: day as u32 })
}

fn scenario_insight(scenarios: &ScenarioReport) -> Option<InsightText> {
    let trim = scenarios.presets.iter().find(|preset| matches!(preset.preset, ScenarioPresetKind::TrimTop { .. }))?;
    (trim.impact.savings > 0.0)
        .then(|| InsightText::Scenario { preset: trim.preset.clone(), savings: trim.impact.savings })
}

fn projection_insight(projection: &ProjectionReport) -> Option<InsightText> {
    projection.next_month.as_ref()?;
    Some(InsightText::Projection {
        above: projection.direction_pct >= 0.0,
        pct: projection.direction_pct.abs(),
        months: PROJECTION_TRAILING_MONTHS,
    })
}

pub fn dashboard_insights(sources: &InsightSources) -> Vec<MetricLinkInsight> {
    let candidates = [
        (InsightMetric::Momentum, momentum_insight(sources.momentum)),
        (InsightMetric::Anomalies, anomaly_insight(sources.z_score)),
        (InsightMetric::Impulse, impulse_insight(sources.impulse)),
        (InsightMetric::YearEnd, year_end_insight(sources.year_end)),
        (InsightMetric::Scenarios, scenario_insight(sources.scenarios)),
    ];
    let mut insights: Vec<MetricLinkInsight> = candidates
        .into_iter()
        .filter_map(|(metric, text)| text.map(|text| MetricLinkInsight { metric, text }))
        .collect();
    if insights.is_empty() {
        if let Some(text) = projection_insight(sources.projection) {
            insights.push(MetricLinkInsight { metric: InsightMetric::Projection, text });
        }
    }
    insights.truncate(MAX_INSIGHTS);
    insights
}
