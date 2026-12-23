use serde::Serialize;

use crate::constants::{
    INSIGHT_IMPULSE_MONTHS, INSIGHT_MIN_EVENTS, INSIGHT_RECENT_EVENTS, INSIGHT_TOP_ANOMALY_CATEGORIES, MAX_INSIGHTS,
    MOMENTUM_HIGH_RATIO, TRIM_PRESET_NAME,
};
use crate::extended::anomalies::ZScoreReport;
use crate::extended::impulse::ImpulseReport;
use crate::extended::js::{group_thousands, js_round, to_fixed};
use crate::extended::momentum::MomentumReport;
use crate::extended::projection::{ProjectionReport, YearEndReport};
use crate::extended::scenarios::ScenarioReport;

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

#[derive(Debug, Clone, PartialEq, Serialize)]
pub struct MetricLinkInsight {
    pub metric: InsightMetric,
    pub text: String,
}

pub struct InsightSources<'a> {
    pub z_score: &'a ZScoreReport,
    pub impulse: &'a ImpulseReport,
    pub momentum: &'a MomentumReport,
    pub projection: &'a ProjectionReport,
    pub year_end: Option<&'a YearEndReport>,
    pub scenarios: &'a ScenarioReport,
}

fn momentum_insight(momentum: &MomentumReport) -> Option<String> {
    let recent = momentum.events.get(..momentum.events.len().min(INSIGHT_RECENT_EVENTS)).unwrap_or_default();
    let top = momentum.by_category.first()?;
    if recent.len() < INSIGHT_MIN_EVENTS {
        return None;
    }
    let high = recent.iter().filter(|event| event.ratio >= MOMENTUM_HIGH_RATIO).count();
    Some(format!(
        "{high} of your last {} large purchases triggered high spending momentum. {} has the highest category ratio at {}x.",
        recent.len(),
        top.category,
        to_fixed(top.average_ratio, 1)
    ))
}

fn anomaly_insight(z_score: &ZScoreReport) -> Option<String> {
    let rates = &z_score.monthly_rates;
    let current = rates.last().filter(|rate| rate.flagged > 0)?;
    let previous = rates.len().checked_sub(2).and_then(|index| rates.get(index));
    let change = previous.map_or(String::new(), |previous| {
        let direction = if current.flagged >= previous.flagged { "up" } else { "down" };
        format!(", {direction} from {} last month", previous.flagged)
    });
    let top = z_score.heatmap_categories.iter().take(INSIGHT_TOP_ANOMALY_CATEGORIES).cloned().collect::<Vec<_>>().join(" and ");
    let top = if top.is_empty() { "your largest categories".to_string() } else { top };
    Some(format!("You flagged {} anomalies this month{change}. Most were in {top}.", current.flagged))
}

fn impulse_insight(impulse: &ImpulseReport) -> Option<String> {
    let monthly = &impulse.monthly;
    if monthly.len() < INSIGHT_IMPULSE_MONTHS {
        return None;
    }
    let first = monthly.get(monthly.len() - INSIGHT_IMPULSE_MONTHS)?;
    let last = monthly.last()?;
    let driver = impulse
        .top_categories
        .first()
        .filter(|top| !top.category.is_empty())
        .map_or(String::new(), |top| format!(", mostly driven by {}", top.category));
    Some(format!(
        "Your impulse rate moved from {}% to {}% over the past 3 months{driver}.",
        to_fixed(first.rate, 0),
        to_fixed(last.rate, 0)
    ))
}

fn year_end_insight(year_end: Option<&YearEndReport>) -> Option<String> {
    let year_end = year_end?;
    let runaway = year_end.categories.iter().find(|category| category.beat_prior && category.prior_annual > 0.0)?;
    let days = year_end.days_in_year as f64;
    let day = js_round(runaway.prior_annual / runaway.projected_annual * days).max(1.0).min(days);
    Some(format!(
        "At current pace, your {} spending will exceed last year's total by day {day}.",
        runaway.category
    ))
}

fn scenario_insight(scenarios: &ScenarioReport) -> Option<String> {
    let trim = scenarios.presets.iter().find(|preset| preset.name == TRIM_PRESET_NAME)?;
    (trim.impact.savings > 0.0).then(|| {
        format!(
            "If you applied \"{TRIM_PRESET_NAME}\" for a year, projected savings would be {}.",
            group_thousands(js_round(trim.impact.savings))
        )
    })
}

fn projection_insight(projection: &ProjectionReport) -> Option<String> {
    projection.next_month.as_ref()?;
    let direction = if projection.direction_pct >= 0.0 { "above" } else { "below" };
    Some(format!(
        "Next month is projecting {direction} your 3-month average by {}%.",
        to_fixed(projection.direction_pct.abs(), 0)
    ))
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
