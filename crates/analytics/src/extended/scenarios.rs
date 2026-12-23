use std::collections::HashMap;

use serde::{Deserialize, Serialize};

use crate::constants::{
    PERCENT, COMPOUND_RATE, COMPOUND_YEARS, DAYS_PER_YEAR, MOMENTUM_LARGE_FLOOR, MONTHS_PER_YEAR_F64, SHOPPING_KEYWORD,
    SOLVER_MAX_CUT_SHARE, SOLVER_MIN_MULTIPLIER, TRIM_MULTIPLIER, TRIM_TOP_COUNT, ZERO_SHOPPING_MONTHS,
};
use crate::extended::projection::monthly_totals;
use crate::extended::{descending, group_by_category, is_default_discretionary, year_of};
use crate::normalize::Txn;
use crate::stats::{median, sum};

use super::projection::ProjectionReport;

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "kebab-case")]
pub enum ScenarioRuleType {
    Multiplier,
    CapMonthly,
    ZeroMonths,
}

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
pub struct ScenarioRule {
    pub category: String,
    #[serde(rename = "type")]
    pub rule_type: ScenarioRuleType,
    pub value: f64,
}

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct ScenarioCategory {
    pub category: String,
    pub color: String,
    pub baseline_monthly: f64,
    pub baseline_annual: f64,
    pub median_monthly: f64,
    pub prior_annual: f64,
}

#[derive(Debug, Clone, PartialEq, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct ScenarioImpactCategory {
    pub category: String,
    pub color: String,
    pub baseline_annual: f64,
    pub scenario_annual: f64,
    pub savings: f64,
}

#[derive(Debug, Clone, PartialEq, Serialize)]
pub struct CompoundPoint {
    pub year: u32,
    pub value: f64,
}

#[derive(Debug, Clone, PartialEq, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct ScenarioImpact {
    pub baseline_annual: f64,
    pub scenario_annual: f64,
    pub savings: f64,
    pub categories: Vec<ScenarioImpactCategory>,
    pub compound: Vec<CompoundPoint>,
}

/// Which built-in scenario a preset is, with the values its name and description need; the entry
/// layer renders both from its catalog.
#[derive(Debug, Clone, PartialEq, Serialize)]
#[serde(tag = "code", rename_all = "kebab-case", rename_all_fields = "camelCase")]
pub enum ScenarioPresetKind {
    /// Cut the `count` largest discretionary categories by `cut_pct` percent.
    TrimTop { count: usize, cut_pct: f64 },
    /// Cap every category at its own median active month.
    CapSpikes,
    /// Scale this year's projected pace down to last year's level.
    MatchLastYear,
    /// `category` (none when no shopping-like category exists) goes to zero for `months` months.
    ZeroShopping { category: Option<String>, months: f64 },
    /// Redirect the annualized value of transactions of at least `floor` (major units).
    BankLarge { floor: f64 },
}

#[derive(Debug, Clone, PartialEq, Serialize)]
pub struct ScenarioPreset {
    pub preset: ScenarioPresetKind,
    pub rules: Vec<ScenarioRule>,
    pub impact: ScenarioImpact,
}

#[derive(Debug, Clone, PartialEq, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct ScenarioReport {
    pub categories: Vec<ScenarioCategory>,
    pub baseline_annual: f64,
    pub prior_annual: f64,
    pub presets: Vec<ScenarioPreset>,
}

#[derive(Debug, Clone, PartialEq, Serialize)]
pub struct SavingsProposal {
    pub rules: Vec<ScenarioRule>,
    pub achieved: f64,
}

#[derive(Debug, Clone, Copy, PartialEq, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct GoalTimeline {
    pub baseline_months: f64,
    pub scenario_months: f64,
}

fn scenario_categories(txns: &[Txn], projection: &ProjectionReport) -> Vec<ScenarioCategory> {
    let months: Vec<String> = monthly_totals(txns).into_iter().map(|row| row.month).collect();
    let groups: HashMap<String, Vec<&Txn>> = group_by_category(txns).into_iter().collect();
    let prior_year = txns.last().map(|txn| year_of(&txn.date) - 1);
    let mut categories: Vec<ScenarioCategory> = projection
        .by_category
        .iter()
        .map(|row| {
            let rows = groups.get(&row.category).map(Vec::as_slice).unwrap_or_default();
            let active: Vec<f64> = months
                .iter()
                .map(|month| {
                    let amounts: Vec<f64> =
                        rows.iter().filter(|txn| txn.month() == month).map(|txn| txn.major()).collect();
                    sum(&amounts)
                })
                .filter(|total| *total > 0.0)
                .collect();
            let prior: Vec<f64> =
                rows.iter().filter(|txn| Some(year_of(&txn.date)) == prior_year).map(|txn| txn.major()).collect();
            ScenarioCategory {
                category: row.category.clone(),
                color: row.color.clone(),
                baseline_monthly: row.projected,
                baseline_annual: row.projected * MONTHS_PER_YEAR_F64,
                median_monthly: if active.is_empty() { 0.0 } else { median(&active) },
                prior_annual: sum(&prior),
            }
        })
        .collect();
    categories.sort_by(|left, right| descending(left.baseline_annual, right.baseline_annual));
    categories
}

fn future_value_of_annual_contribution(annual_savings: f64, years: u32) -> f64 {
    if years <= 1 {
        return annual_savings;
    }
    annual_savings * (((1.0 + COMPOUND_RATE).powf(years as f64) - 1.0) / COMPOUND_RATE)
}

pub fn apply_scenario(categories: &[ScenarioCategory], rules: &[ScenarioRule]) -> ScenarioImpact {
    let mut impact_categories: Vec<ScenarioImpactCategory> = categories
        .iter()
        .map(|category| {
            let mut annual = category.baseline_annual;
            for rule in rules.iter().filter(|rule| rule.category == category.category) {
                annual = match rule.rule_type {
                    ScenarioRuleType::Multiplier => annual * rule.value,
                    ScenarioRuleType::CapMonthly => annual.min(rule.value.max(0.0) * MONTHS_PER_YEAR_F64),
                    ScenarioRuleType::ZeroMonths => {
                        category.baseline_monthly * (MONTHS_PER_YEAR_F64 - rule.value).max(0.0)
                    }
                };
            }
            let annual = annual.max(0.0);
            ScenarioImpactCategory {
                category: category.category.clone(),
                color: category.color.clone(),
                baseline_annual: category.baseline_annual,
                scenario_annual: annual,
                savings: (category.baseline_annual - annual).max(0.0),
            }
        })
        .collect();
    let baseline_annual = sum(&impact_categories.iter().map(|row| row.baseline_annual).collect::<Vec<f64>>());
    let scenario_annual = sum(&impact_categories.iter().map(|row| row.scenario_annual).collect::<Vec<f64>>());
    let savings = (baseline_annual - scenario_annual).max(0.0);
    impact_categories.sort_by(|left, right| descending(left.savings, right.savings));
    ScenarioImpact {
        baseline_annual,
        scenario_annual,
        savings,
        categories: impact_categories,
        compound: COMPOUND_YEARS
            .iter()
            .map(|year| CompoundPoint { year: *year, value: future_value_of_annual_contribution(savings, *year) })
            .collect(),
    }
}

pub fn solve_for_savings(categories: &[ScenarioCategory], target: f64) -> SavingsProposal {
    if target.is_nan() || target <= 0.0 {
        return SavingsProposal { rules: Vec::new(), achieved: 0.0 };
    }
    let mut rules = Vec::new();
    let mut remaining = target;
    for category in categories {
        if remaining <= 0.0 {
            break;
        }
        let savings = remaining.min(category.baseline_annual * SOLVER_MAX_CUT_SHARE);
        let multiplier =
            if category.baseline_annual > 0.0 { 1.0 - savings / category.baseline_annual } else { 1.0 };
        rules.push(ScenarioRule {
            category: category.category.clone(),
            rule_type: ScenarioRuleType::Multiplier,
            value: multiplier.max(SOLVER_MIN_MULTIPLIER),
        });
        remaining -= savings;
    }
    SavingsProposal { rules, achieved: target - remaining.max(0.0) }
}

pub fn goal_timeline(goal: f64, current_monthly_savings: f64, scenario_annual_savings: f64) -> Option<GoalTimeline> {
    if goal.is_nan() || current_monthly_savings.is_nan() || goal <= 0.0 || current_monthly_savings <= 0.0 {
        return None;
    }
    let scenario_monthly = current_monthly_savings + scenario_annual_savings / MONTHS_PER_YEAR_F64;
    Some(GoalTimeline {
        baseline_months: (goal / current_monthly_savings).ceil(),
        scenario_months: (goal / scenario_monthly).ceil(),
    })
}

fn rules_for<'a>(
    categories: impl IntoIterator<Item = &'a ScenarioCategory>,
    rule_type: ScenarioRuleType,
    value_of: impl Fn(&ScenarioCategory) -> f64,
) -> Vec<ScenarioRule> {
    categories
        .into_iter()
        .map(|category| ScenarioRule { category: category.category.clone(), rule_type, value: value_of(category) })
        .collect()
}

pub fn scenario_report(txns: &[Txn], projection: &ProjectionReport) -> ScenarioReport {
    let categories = scenario_categories(txns, projection);
    let baseline_annual = sum(&categories.iter().map(|row| row.baseline_annual).collect::<Vec<f64>>());
    let prior_annual = sum(&categories.iter().map(|row| row.prior_annual).collect::<Vec<f64>>());
    let discretionary: Vec<&ScenarioCategory> =
        categories.iter().filter(|row| is_default_discretionary(&row.category)).collect();
    let shopping = categories
        .iter()
        .find(|row| row.category.to_lowercase().contains(SHOPPING_KEYWORD))
        .or_else(|| discretionary.first().copied());
    let prior_multiplier = if baseline_annual > 0.0 && prior_annual > 0.0 {
        (prior_annual / baseline_annual).min(1.0)
    } else {
        1.0
    };
    let first_day = txns.first().map_or(0, |txn| txn.day_index);
    let last_day = txns.last().map_or(0, |txn| txn.day_index);
    let range_years = (last_day - first_day + 1).max(1) as f64 / DAYS_PER_YEAR;
    let mut large_by_category: HashMap<&str, f64> = HashMap::new();
    for txn in txns.iter().filter(|txn| txn.major() >= MOMENTUM_LARGE_FLOOR) {
        *large_by_category.entry(txn.category.as_str()).or_insert(0.0) += txn.major() / range_years;
    }
    let large_of = |category: &ScenarioCategory| large_by_category.get(category.category.as_str()).copied().unwrap_or_default();

    let presets = [
        (
            ScenarioPresetKind::TrimTop { count: TRIM_TOP_COUNT, cut_pct: (1.0 - TRIM_MULTIPLIER) * PERCENT },
            rules_for(discretionary.iter().copied().take(TRIM_TOP_COUNT), ScenarioRuleType::Multiplier, |_| {
                TRIM_MULTIPLIER
            }),
        ),
        (
            ScenarioPresetKind::CapSpikes,
            rules_for(categories.iter().filter(|row| row.median_monthly > 0.0), ScenarioRuleType::CapMonthly, |row| {
                row.median_monthly
            }),
        ),
        (
            ScenarioPresetKind::MatchLastYear,
            if prior_multiplier < 1.0 {
                rules_for(&categories, ScenarioRuleType::Multiplier, |_| prior_multiplier)
            } else {
                Vec::new()
            },
        ),
        (
            ScenarioPresetKind::ZeroShopping {
                category: shopping.map(|row| row.category.clone()),
                months: ZERO_SHOPPING_MONTHS,
            },
            rules_for(shopping, ScenarioRuleType::ZeroMonths, |_| ZERO_SHOPPING_MONTHS),
        ),
        (
            ScenarioPresetKind::BankLarge { floor: MOMENTUM_LARGE_FLOOR },
            rules_for(categories.iter().filter(|row| large_of(row) > 0.0), ScenarioRuleType::CapMonthly, |row| {
                (row.baseline_monthly - large_of(row) / MONTHS_PER_YEAR_F64).max(0.0)
            }),
        ),
    ]
    .into_iter()
    .map(|(preset, rules)| {
        let impact = apply_scenario(&categories, &rules);
        ScenarioPreset { preset, rules, impact }
    })
    .collect();

    ScenarioReport { categories, baseline_annual, prior_annual, presets }
}
