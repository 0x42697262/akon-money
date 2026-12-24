//! Scenarios (what-ifs): a monthly baseline per tag from the last complete months, the rules that
//! change it, presets, a solver, growth and a goal timeline, all money in minor units.

use std::collections::{HashMap, HashSet};

use chrono::{Datelike, NaiveDate};
use serde::Serialize;

use crate::calendar::{add_months, format_date, month_of, month_range};
use crate::constants::{
    DAYS_PER_YEAR, MOMENTUM_LARGE_FLOOR, MONTHS_PER_YEAR_F64, PERCENT, PROJECTION_RECENT_MONTHS, SHOPPING_KEYWORD,
    SOLVER_MAX_CUT_SHARE, SOLVER_MIN_MULTIPLIER, TRIM_MULTIPLIER, TRIM_TOP_COUNT, ZERO_SHOPPING_MONTHS,
};
use crate::extended::is_default_discretionary;
use crate::input::{Expense, TagRef};
use crate::money::{major_to_minor, minor_to_major, report_exponent, round_minor, total_minor};
use crate::normalize::LocalZone;
use crate::stats::median;
use crate::tag_defaults::{tag_ids_named, IMPULSE_PRONE_TAG_NAMES};

/// The name Scenarios adds to Impulse's default names for its flexible tags.
pub const SHOPPING_TAG_NAME: &str = "Shopping";
const MONTHS_PER_YEAR: i64 = 12;
const BASIS_POINTS: f64 = 10_000.0;
const WHOLE_PERCENT: i64 = 100;
const GROWTH_DEFAULT_BP: u32 = 600;
const GROWTH_MAX_BP: u32 = 1_200;
const GROWTH_STEP_BP: u32 = 50;
const CHART_YEARS: [u32; 3] = [5, 10, 20];
const CHART_YEARS_DEFAULT: u32 = 10;
const PAUSE_MAX_MONTHS: u32 = 12;
const PAUSE_MIN_MONTHS: u32 = 1;
const CUT_STEP_PCT: u32 = 5;
const QUICK_CUTS_PCT: [u32; 4] = [10, 25, 50, 100];
const CAP_STEP_MAJOR: f64 = 100.0;
const CAP_SLIDER_PCT: i64 = 120;
const DEFAULT_CUT_PCT: u32 = 25;
const DEFAULT_CAP_PCT: i64 = 75;
const DEFAULT_PAUSE_MONTHS: u32 = 2;

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize)]
pub enum ScenarioRuleKind {
    /// Keeps `value` of the spending (0.5 = half).
    Multiplier,
    /// At most `value` major units a month.
    CapMonthly,
    /// No spending for `value` months of the next 12.
    ZeroMonths,
}

/// One saved rule as the old app wrote it: the tag by name and the value in its own unit.
#[derive(Debug, Clone, PartialEq, Serialize)]
pub struct ScenarioRule {
    pub tag: String,
    pub kind: ScenarioRuleKind,
    pub value: f64,
}

/// A change made in the tag sheet, in the units the controls use.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum ScenarioEdit {
    Cut { percent: u32 },
    Cap { monthly_minor: i64 },
    Pause { months: u32 },
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize)]
pub struct ScenarioTag {
    pub tag_id: i64,
    pub name: String,
    pub color: String,
    pub monthly_minor: i64,
    pub annual_minor: i64,
    pub median_monthly_minor: i64,
    pub prior_annual_minor: i64,
    pub essential: bool,
    pub flexible: bool,
    pub cap_max_minor: i64,
    pub default_cap_minor: i64,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize)]
pub struct ScenarioBaseline {
    pub exponent: u32,
    pub tags: Vec<ScenarioTag>,
    pub untagged_monthly_minor: i64,
}

impl ScenarioBaseline {
    /// Every tag's year plus the untagged spending's year.
    pub fn annual_minor(&self) -> i64 {
        total_minor(self.tags.iter().map(|tag| tag.annual_minor)).saturating_add(self.untagged_annual_minor())
    }

    fn untagged_annual_minor(&self) -> i64 {
        self.untagged_monthly_minor.saturating_mul(MONTHS_PER_YEAR)
    }
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize)]
pub enum ScenarioPresetCode {
    TrimTop,
    CapSpikes,
    MatchLastYear,
    PauseTag,
    BankLarge,
}

/// Why a preset is offered but disabled.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize)]
pub enum ScenarioPresetBlock {
    NoFlexibleTags,
    NoLastYear,
    AtOrBelowLastYear,
    NoLargeBuys,
    SavesNothing,
}

#[derive(Debug, Clone, PartialEq, Serialize)]
pub struct ScenarioPreset {
    pub code: ScenarioPresetCode,
    pub rules: Vec<ScenarioRule>,
    pub savings_annual_minor: i64,
    pub tag_count: usize,
    pub paused_tag: Option<String>,
    pub block: Option<ScenarioPresetBlock>,
}

#[derive(Debug, Clone, PartialEq, Serialize)]
pub struct ScenarioRules {
    pub window_months: u32,
    pub trim_count: u32,
    pub trim_cut_pct: u32,
    pub pause_preset_months: u32,
    pub pause_min_months: u32,
    pub pause_max_months: u32,
    pub large_floor_minor: i64,
    pub solver_max_cut_pct: u32,
    pub growth_default_bp: u32,
    pub growth_max_bp: u32,
    pub growth_step_bp: u32,
    pub chart_years: Vec<u32>,
    pub chart_years_default: u32,
    pub cut_step_pct: u32,
    pub quick_cuts_pct: Vec<u32>,
    pub cap_step_minor: i64,
    pub cap_slider_pct: u32,
    pub default_cut_pct: u32,
    pub default_pause_months: u32,
}

#[derive(Debug, Clone, PartialEq, Serialize)]
pub struct Scenarios {
    pub rules: ScenarioRules,
    pub baseline: ScenarioBaseline,
    pub baseline_annual_minor: i64,
    pub presets: Vec<ScenarioPreset>,
    pub history_count: usize,
    pub window: Vec<String>,
}

/// How one tag's rules read in the editor; `kind` is the last rule's and `rule_count` tells an old
/// combined entry apart.
#[derive(Debug, Clone, PartialEq, Eq, Serialize)]
pub struct ScenarioChange {
    pub kind: ScenarioRuleKind,
    pub rule_count: usize,
    pub cut_pct: i64,
    pub cap_monthly_minor: i64,
    pub pause_months: u32,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize)]
pub struct ScenarioTagImpact {
    pub name: String,
    pub tag_id: Option<i64>,
    pub monthly_minor: i64,
    pub scenario_monthly_minor: i64,
    pub annual_minor: i64,
    pub scenario_annual_minor: i64,
    pub savings_annual_minor: i64,
    pub change: Option<ScenarioChange>,
    pub has_spending: bool,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize)]
pub struct GrowthPoint {
    pub year: u32,
    pub value_minor: i64,
}

#[derive(Debug, Clone, PartialEq, Serialize)]
pub struct ScenarioImpact {
    pub baseline_annual_minor: i64,
    pub scenario_annual_minor: i64,
    pub savings_annual_minor: i64,
    pub savings_monthly_minor: i64,
    pub savings_share_pct: f64,
    pub tags: Vec<ScenarioTagImpact>,
    pub growth: Vec<GrowthPoint>,
}

#[derive(Debug, Clone, PartialEq, Serialize)]
pub struct ScenarioProposal {
    pub rules: Vec<ScenarioRule>,
    pub target_minor: i64,
    pub achieved_minor: i64,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize)]
pub struct GoalTimeline {
    pub baseline_months: i64,
    pub scenario_months: i64,
}

/// The rules Scenarios uses at `exponent`, without any data.
pub fn rules(exponent: u32) -> ScenarioRules {
    ScenarioRules {
        window_months: count_u32(PROJECTION_RECENT_MONTHS),
        trim_count: count_u32(TRIM_TOP_COUNT),
        trim_cut_pct: whole_pct(1.0 - TRIM_MULTIPLIER),
        pause_preset_months: ZERO_SHOPPING_MONTHS as u32,
        pause_min_months: PAUSE_MIN_MONTHS,
        pause_max_months: PAUSE_MAX_MONTHS,
        large_floor_minor: major_to_minor(MOMENTUM_LARGE_FLOOR, exponent),
        solver_max_cut_pct: whole_pct(SOLVER_MAX_CUT_SHARE),
        growth_default_bp: GROWTH_DEFAULT_BP,
        growth_max_bp: GROWTH_MAX_BP,
        growth_step_bp: GROWTH_STEP_BP,
        chart_years: CHART_YEARS.to_vec(),
        chart_years_default: CHART_YEARS_DEFAULT,
        cut_step_pct: CUT_STEP_PCT,
        quick_cuts_pct: QUICK_CUTS_PCT.to_vec(),
        cap_step_minor: major_to_minor(CAP_STEP_MAJOR, exponent),
        cap_slider_pct: CAP_SLIDER_PCT as u32,
        default_cut_pct: DEFAULT_CUT_PCT,
        default_pause_months: DEFAULT_PAUSE_MONTHS,
    }
}

fn count_u32(count: usize) -> u32 {
    u32::try_from(count).unwrap_or(u32::MAX)
}

fn whole_pct(share: f64) -> u32 {
    u32::try_from(round_minor(share * PERCENT)).unwrap_or_default()
}

/// The weighted average of `months`, oldest first, the newest weighing most (1, 2, …, n).
fn weighted_average(months: &[i64]) -> f64 {
    let (numerator, denominator) = months.iter().zip(1_u32..).fold((0.0, 0.0), |(sum, weights), (value, weight)| {
        (sum + *value as f64 * f64::from(weight), weights + f64::from(weight))
    });
    if denominator > 0.0 {
        numerator / denominator
    } else {
        0.0
    }
}

/// `value` rounded up to a whole number of `step`s; at least one step.
fn step_up(value: i64, step: i64) -> i64 {
    if step <= 0 {
        return value.max(0);
    }
    let steps = value.max(0).saturating_add(step - 1) / step;
    steps.max(1).saturating_mul(step)
}

/// `value` rounded to the nearest whole number of `step`s, a half rounding up.
fn step_round(value: i64, step: i64) -> i64 {
    if step <= 0 {
        return value.max(0);
    }
    round_minor(value.max(0) as f64 / step as f64).saturating_mul(step)
}

fn share_of(value: i64, percent: i64) -> i64 {
    round_minor(value as f64 * percent as f64 / WHOLE_PERCENT as f64)
}

struct Spend<'a> {
    date: NaiveDate,
    month: String,
    amount: i64,
    tag: Option<&'a TagRef>,
}

fn spends<'a>(records: &'a [Expense], zone: &LocalZone, exponent: u32) -> Vec<Spend<'a>> {
    let mut rows: Vec<Spend<'a>> = records
        .iter()
        .filter(|expense| expense.tags.iter().all(|tag| !tag.is_transfer))
        .filter_map(|expense| {
            let amount = crate::money::minor_amount(expense, exponent);
            if amount <= 0 {
                return None;
            }
            let date = zone.local_date(&expense.spent_at)?;
            let text = format_date(date);
            Some(Spend { date, month: month_of(&text).to_string(), amount, tag: expense.tags.first() })
        })
        .collect();
    rows.sort_by_key(|row| row.date);
    rows
}

struct TagTotals<'a> {
    tag: &'a TagRef,
    window: Vec<i64>,
    months: HashMap<String, i64>,
    prior: i64,
    large: i64,
}

/// The baseline and the presets over every spending expense above zero (a restored row that counts
/// as 0 counts nowhere): the window is the last `window_months` complete calendar months before
/// `today`'s month, starting no earlier than the first spending month; a month without spending
/// counts as 0. `tags` are every tag in the store, for the flexible names.
pub fn report(records: &[Expense], tags: &[TagRef], today: NaiveDate, zone: &LocalZone) -> Scenarios {
    let exponent = report_exponent(records);
    let rules = rules(exponent);
    let rows = spends(records, zone, exponent);
    let current = month_of(&format_date(today)).to_string();
    let last_complete = add_months(&current, -1);
    let window: Vec<String> = match rows.first() {
        Some(first) if first.month <= last_complete => {
            let earliest = add_months(&current, -(rules.window_months as i32));
            let start = if first.month > earliest { first.month.clone() } else { earliest };
            month_range(&start, &last_complete)
        }
        _ => Vec::new(),
    };
    let flexible_names: Vec<&str> = IMPULSE_PRONE_TAG_NAMES.iter().copied().chain([SHOPPING_TAG_NAME]).collect();
    let flexible: HashSet<i64> = tag_ids_named(tags, &flexible_names).into_iter().collect();
    let prior_year = rows.last().map(|row| row.date.year() - 1);
    let range_years = match (rows.first(), rows.last()) {
        (Some(first), Some(last)) => ((last.date - first.date).num_days() + 1).max(1) as f64 / DAYS_PER_YEAR,
        _ => 1.0,
    };

    let mut totals: Vec<TagTotals> = Vec::new();
    let mut untagged = vec![0_i64; window.len()];
    let mut prior_total: i64 = 0;
    for row in &rows {
        let slot = window.iter().position(|month| *month == row.month);
        let in_prior = Some(row.date.year()) == prior_year;
        if in_prior {
            prior_total = prior_total.saturating_add(row.amount);
        }
        let Some(tag) = row.tag else {
            if let Some(cell) = slot.and_then(|index| untagged.get_mut(index)) {
                *cell = cell.saturating_add(row.amount);
            }
            continue;
        };
        let position = match totals.iter().position(|entry| entry.tag.id == tag.id) {
            Some(position) => position,
            None => {
                totals.push(TagTotals {
                    tag,
                    window: vec![0; window.len()],
                    months: HashMap::new(),
                    prior: 0,
                    large: 0,
                });
                totals.len().saturating_sub(1)
            }
        };
        let Some(entry) = totals.get_mut(position) else { continue };
        if let Some(cell) = slot.and_then(|index| entry.window.get_mut(index)) {
            *cell = cell.saturating_add(row.amount);
        }
        let month = entry.months.entry(row.month.clone()).or_insert(0);
        *month = month.saturating_add(row.amount);
        if in_prior {
            entry.prior = entry.prior.saturating_add(row.amount);
        }
        if row.amount >= rules.large_floor_minor {
            entry.large = entry.large.saturating_add(row.amount);
        }
    }

    let mut baseline_tags: Vec<(ScenarioTag, i64)> = totals
        .iter()
        .filter_map(|entry| {
            let monthly_minor = round_minor(weighted_average(&entry.window).max(0.0));
            if monthly_minor <= 0 {
                return None;
            }
            let active: Vec<f64> =
                entry.months.values().filter(|total| **total > 0).map(|total| *total as f64).collect();
            let large_annual = round_minor(entry.large as f64 / range_years);
            Some((
                ScenarioTag {
                    tag_id: entry.tag.id,
                    name: entry.tag.name.clone(),
                    color: entry.tag.color.clone(),
                    monthly_minor,
                    annual_minor: monthly_minor.saturating_mul(MONTHS_PER_YEAR),
                    median_monthly_minor: if active.is_empty() { 0 } else { round_minor(median(&active)) },
                    prior_annual_minor: entry.prior,
                    essential: !is_default_discretionary(&entry.tag.name),
                    flexible: flexible.contains(&entry.tag.id),
                    cap_max_minor: step_up(share_of(monthly_minor, CAP_SLIDER_PCT), rules.cap_step_minor),
                    default_cap_minor: step_round(share_of(monthly_minor, DEFAULT_CAP_PCT), rules.cap_step_minor),
                },
                large_annual,
            ))
        })
        .collect();
    baseline_tags.sort_by(|(left, _), (right, _)| {
        right.monthly_minor.cmp(&left.monthly_minor).then_with(|| left.name.cmp(&right.name))
    });
    let large: HashMap<String, i64> =
        baseline_tags.iter().map(|(tag, large_annual)| (tag.name.clone(), *large_annual)).collect();
    let baseline = ScenarioBaseline {
        exponent,
        tags: baseline_tags.into_iter().map(|(tag, _)| tag).collect(),
        untagged_monthly_minor: round_minor(weighted_average(&untagged).max(0.0)),
    };
    let baseline_annual_minor = baseline.annual_minor();
    let presets = presets(&baseline, &rules, prior_total, &large);
    Scenarios { rules, baseline, baseline_annual_minor, presets, history_count: rows.len(), window }
}

fn rule(tag: &ScenarioTag, kind: ScenarioRuleKind, value: f64) -> ScenarioRule {
    ScenarioRule { tag: tag.name.clone(), kind, value }
}

fn cap_value(minor: i64, exponent: u32) -> f64 {
    minor_to_major(minor.max(0), exponent)
}

fn presets(
    baseline: &ScenarioBaseline,
    rules: &ScenarioRules,
    prior_total: i64,
    large: &HashMap<String, i64>,
) -> Vec<ScenarioPreset> {
    let exponent = baseline.exponent;
    let flexible: Vec<&ScenarioTag> = baseline.tags.iter().filter(|tag| tag.flexible).collect();
    let no_flexible = flexible.is_empty().then_some(ScenarioPresetBlock::NoFlexibleTags);

    let trim: Vec<ScenarioRule> = flexible
        .iter()
        .take(TRIM_TOP_COUNT)
        .map(|tag| rule(tag, ScenarioRuleKind::Multiplier, TRIM_MULTIPLIER))
        .collect();

    let spikes: Vec<ScenarioRule> = baseline
        .tags
        .iter()
        .filter(|tag| tag.median_monthly_minor > 0)
        .map(|tag| rule(tag, ScenarioRuleKind::CapMonthly, cap_value(tag.median_monthly_minor, exponent)))
        .collect();

    let baseline_annual = baseline.annual_minor();
    let last_year_share = if baseline_annual > 0 { prior_total as f64 / baseline_annual as f64 } else { 0.0 };
    let (last_year, last_year_block) = match () {
        _ if prior_total <= 0 || baseline_annual <= 0 => (Vec::new(), Some(ScenarioPresetBlock::NoLastYear)),
        _ if last_year_share >= 1.0 => (Vec::new(), Some(ScenarioPresetBlock::AtOrBelowLastYear)),
        _ => (baseline.tags.iter().map(|tag| rule(tag, ScenarioRuleKind::Multiplier, last_year_share)).collect(), None),
    };

    let paused = flexible
        .iter()
        .find(|tag| tag.name.to_lowercase().contains(SHOPPING_KEYWORD))
        .or_else(|| flexible.first())
        .copied();
    let pause: Vec<ScenarioRule> =
        paused.iter().map(|tag| rule(tag, ScenarioRuleKind::ZeroMonths, ZERO_SHOPPING_MONTHS)).collect();

    let bank: Vec<ScenarioRule> = baseline
        .tags
        .iter()
        .filter(|tag| !tag.essential)
        .filter_map(|tag| {
            let annual = large.get(&tag.name).copied().filter(|annual| *annual > 0)?;
            let cap = tag.monthly_minor.saturating_sub(round_minor(annual as f64 / MONTHS_PER_YEAR_F64)).max(0);
            Some(rule(tag, ScenarioRuleKind::CapMonthly, cap_value(cap, exponent)))
        })
        .collect();
    let no_large = bank.is_empty().then_some(ScenarioPresetBlock::NoLargeBuys);

    [
        (ScenarioPresetCode::TrimTop, trim, no_flexible, None),
        (ScenarioPresetCode::CapSpikes, spikes, None, None),
        (ScenarioPresetCode::MatchLastYear, last_year, last_year_block, None),
        (ScenarioPresetCode::PauseTag, pause, no_flexible, paused.map(|tag| tag.name.clone())),
        (ScenarioPresetCode::BankLarge, bank, no_large, None),
    ]
    .into_iter()
    .map(|(code, preset_rules, block, paused_tag)| {
        let savings_annual_minor = apply(baseline, &preset_rules, rules.growth_default_bp, 0).savings_annual_minor;
        let tag_count = preset_rules.iter().map(|rule| rule.tag.as_str()).collect::<HashSet<_>>().len();
        let block = block.or((savings_annual_minor <= 0).then_some(ScenarioPresetBlock::SavesNothing));
        ScenarioPreset { code, rules: preset_rules, savings_annual_minor, tag_count, paused_tag, block }
    })
    .collect()
}

fn rule_annual(annual: i64, monthly: i64, rule: &ScenarioRule, exponent: u32) -> i64 {
    let next = match rule.kind {
        ScenarioRuleKind::Multiplier => round_minor(annual as f64 * rule.value),
        ScenarioRuleKind::CapMonthly => {
            annual.min(major_to_minor(rule.value.max(0.0), exponent).saturating_mul(MONTHS_PER_YEAR))
        }
        ScenarioRuleKind::ZeroMonths => round_minor(monthly as f64 * (MONTHS_PER_YEAR_F64 - rule.value).max(0.0)),
    };
    next.max(0)
}

fn change_of(rules: &[&ScenarioRule], exponent: u32) -> Option<ScenarioChange> {
    let last = rules.last()?;
    Some(ScenarioChange {
        kind: last.kind,
        rule_count: rules.len(),
        cut_pct: if last.kind == ScenarioRuleKind::Multiplier { round_minor((1.0 - last.value) * PERCENT) } else { 0 },
        cap_monthly_minor: if last.kind == ScenarioRuleKind::CapMonthly {
            major_to_minor(last.value.max(0.0), exponent)
        } else {
            0
        },
        pause_months: if last.kind == ScenarioRuleKind::ZeroMonths {
            u32::try_from(round_minor(last.value.max(0.0))).unwrap_or(u32::MAX)
        } else {
            0
        },
    })
}

/// The future value of putting `annual` aside at the end of each year for `years` years.
fn future_value(annual: i64, years: u32, rate: f64) -> i64 {
    if rate <= 0.0 {
        return annual.saturating_mul(i64::from(years));
    }
    round_minor(annual as f64 * (((1.0 + rate).powf(f64::from(years)) - 1.0) / rate))
}

/// `rules` applied to `baseline` in order, per tag (by exact name); a rule of a tag without spending
/// in the baseline changes nothing and is still returned, after the baseline's tags. The growth
/// runs from year 0 to `years` at `growth_bp` basis points a year.
pub fn apply(baseline: &ScenarioBaseline, rules: &[ScenarioRule], growth_bp: u32, years: u32) -> ScenarioImpact {
    let exponent = baseline.exponent;
    let mut names: Vec<(&str, Option<&ScenarioTag>)> =
        baseline.tags.iter().map(|tag| (tag.name.as_str(), Some(tag))).collect();
    for rule in rules {
        if !names.iter().any(|(name, _)| *name == rule.tag) {
            names.push((rule.tag.as_str(), None));
        }
    }
    let tags: Vec<ScenarioTagImpact> = names
        .into_iter()
        .map(|(name, tag)| {
            let own: Vec<&ScenarioRule> = rules.iter().filter(|rule| rule.tag == name).collect();
            let monthly = tag.map_or(0, |tag| tag.monthly_minor);
            let annual = tag.map_or(0, |tag| tag.annual_minor);
            let scenario = own.iter().fold(annual, |current, rule| rule_annual(current, monthly, rule, exponent));
            ScenarioTagImpact {
                name: name.to_string(),
                tag_id: tag.map(|tag| tag.tag_id),
                monthly_minor: monthly,
                scenario_monthly_minor: round_minor(scenario as f64 / MONTHS_PER_YEAR_F64),
                annual_minor: annual,
                scenario_annual_minor: scenario,
                savings_annual_minor: annual.saturating_sub(scenario).max(0),
                change: change_of(&own, exponent),
                has_spending: monthly > 0,
            }
        })
        .collect();
    let untagged = baseline.untagged_annual_minor();
    let baseline_annual_minor = total_minor(tags.iter().map(|tag| tag.annual_minor)).saturating_add(untagged);
    let scenario_annual_minor = total_minor(tags.iter().map(|tag| tag.scenario_annual_minor)).saturating_add(untagged);
    let savings_annual_minor = baseline_annual_minor.saturating_sub(scenario_annual_minor).max(0);
    let rate = f64::from(growth_bp) / BASIS_POINTS;
    ScenarioImpact {
        baseline_annual_minor,
        scenario_annual_minor,
        savings_annual_minor,
        savings_monthly_minor: round_minor(savings_annual_minor as f64 / MONTHS_PER_YEAR_F64),
        savings_share_pct: if baseline_annual_minor > 0 {
            savings_annual_minor as f64 / baseline_annual_minor as f64 * PERCENT
        } else {
            0.0
        },
        tags,
        growth: (0..=years)
            .map(|year| GrowthPoint { year, value_minor: future_value(savings_annual_minor, year, rate) })
            .collect(),
    }
}

/// Spends less on the biggest tags first, at most half of each, until `target_minor` a year is
/// reached; with `leave_bills` the tags with an essential keyword (bills, rent, …) are left alone.
pub fn solve(baseline: &ScenarioBaseline, target_minor: i64, leave_bills: bool) -> ScenarioProposal {
    let mut rules = Vec::new();
    let mut remaining = target_minor.max(0);
    for tag in baseline.tags.iter().filter(|tag| tag.annual_minor > 0 && !(leave_bills && tag.essential)) {
        if remaining <= 0 {
            break;
        }
        let savings = remaining.min(round_minor(tag.annual_minor as f64 * SOLVER_MAX_CUT_SHARE));
        let kept = (1.0 - savings as f64 / tag.annual_minor as f64).max(SOLVER_MIN_MULTIPLIER);
        rules.push(rule(tag, ScenarioRuleKind::Multiplier, kept));
        remaining = remaining.saturating_sub(savings);
    }
    let target = target_minor.max(0);
    ScenarioProposal { rules, target_minor: target, achieved_minor: target.saturating_sub(remaining.max(0)) }
}

fn ceil_div(numerator: i128, denominator: i128) -> i64 {
    if denominator <= 0 {
        return 0;
    }
    let quotient = numerator / denominator;
    let whole = if numerator % denominator > 0 { quotient + 1 } else { quotient };
    i64::try_from(whole).unwrap_or(i64::MAX)
}

/// Months to reach `goal_minor` putting `set_aside_minor` aside a month, now and with the
/// what-if's yearly savings added; none without a goal or a monthly amount above zero.
pub fn goal(goal_minor: i64, set_aside_minor: i64, savings_annual_minor: i64) -> Option<GoalTimeline> {
    if goal_minor <= 0 || set_aside_minor <= 0 {
        return None;
    }
    let goal = i128::from(goal_minor);
    let monthly = i128::from(set_aside_minor);
    let yearly = monthly * i128::from(MONTHS_PER_YEAR) + i128::from(savings_annual_minor.max(0));
    Some(GoalTimeline {
        baseline_months: ceil_div(goal, monthly),
        scenario_months: ceil_div(goal * i128::from(MONTHS_PER_YEAR), yearly),
    })
}

/// The rule a tag-sheet change saves, in the old app's units: the kept fraction, major units a
/// month, or a month count.
pub fn rule_for(tag: &str, edit: ScenarioEdit, exponent: u32) -> ScenarioRule {
    let (kind, value) = match edit {
        ScenarioEdit::Cut { percent } => {
            let kept = WHOLE_PERCENT.saturating_sub(i64::from(percent.min(WHOLE_PERCENT as u32)));
            (ScenarioRuleKind::Multiplier, kept as f64 / PERCENT)
        }
        ScenarioEdit::Cap { monthly_minor } => (ScenarioRuleKind::CapMonthly, cap_value(monthly_minor, exponent)),
        ScenarioEdit::Pause { months } => {
            (ScenarioRuleKind::ZeroMonths, f64::from(months.clamp(PAUSE_MIN_MONTHS, PAUSE_MAX_MONTHS)))
        }
    };
    ScenarioRule { tag: tag.to_string(), kind, value }
}

#[cfg(test)]
mod tests {
    use chrono::NaiveDate;

    use crate::input::{Expense, TagRef};
    use crate::normalize::LocalZone;
    use crate::scenarios::{
        apply, goal, report, rule_for, solve, GoalTimeline, ScenarioBaseline, ScenarioEdit, ScenarioPresetBlock,
        ScenarioPresetCode, ScenarioRule, ScenarioRuleKind, ScenarioTag, Scenarios,
    };

    const MANILA_MINUTES: i32 = 480;
    const COFFEE: i64 = 1;
    const RENT: i64 = 2;
    const SHOPPING: i64 = 3;
    const GADGETS: i64 = 4;
    const SAVINGS: i64 = 5;
    const GROCERY: i64 = 6;

    fn zone() -> &'static LocalZone {
        static ZONE: std::sync::LazyLock<LocalZone> =
            std::sync::LazyLock::new(|| LocalZone::from_offset_minutes(MANILA_MINUTES).unwrap());
        &ZONE
    }

    fn tag(id: i64) -> TagRef {
        let (name, is_transfer) = match id {
            COFFEE => (" coffee ", false),
            RENT => ("Rent", false),
            SHOPPING => ("Shopping", false),
            GADGETS => ("Gadgets", false),
            GROCERY => ("Grocery", false),
            _ => ("Savings", true),
        };
        TagRef { id, name: name.into(), color: "#123456".into(), category: "Test".into(), is_transfer }
    }

    fn all_tags() -> Vec<TagRef> {
        [COFFEE, RENT, SHOPPING, GADGETS, SAVINGS, GROCERY].into_iter().map(tag).collect()
    }

    fn buy(id: i64, date: &str, minor: u64, tags: &[i64]) -> Expense {
        Expense {
            id,
            amount_minor: minor,
            currency_exponent: 2,
            spent_at: format!("{date}T12:00:00+08:00"),
            tags: tags.iter().copied().map(tag).collect(),
            main_amount_minor: None,
            main_currency_exponent: None,
        }
    }

    fn day(text: &str) -> NaiveDate {
        NaiveDate::parse_from_str(text, "%Y-%m-%d").unwrap()
    }

    fn run(records: &[Expense], today: &str) -> Scenarios {
        report(records, &all_tags(), day(today), zone())
    }

    fn monthly(report: &Scenarios, name: &str) -> i64 {
        report.baseline.tags.iter().find(|tag| tag.name == name).map_or(0, |tag| tag.monthly_minor)
    }

    fn base_tag(name: &str, monthly_minor: i64, essential: bool) -> ScenarioTag {
        ScenarioTag {
            tag_id: monthly_minor,
            name: name.into(),
            color: "#000000".into(),
            monthly_minor,
            annual_minor: monthly_minor * 12,
            median_monthly_minor: 0,
            prior_annual_minor: 0,
            essential,
            flexible: !essential,
            cap_max_minor: 0,
            default_cap_minor: 0,
        }
    }

    fn baseline(tags: Vec<ScenarioTag>) -> ScenarioBaseline {
        ScenarioBaseline { exponent: 2, tags, untagged_monthly_minor: 0 }
    }

    fn rule(tag: &str, kind: ScenarioRuleKind, value: f64) -> ScenarioRule {
        ScenarioRule { tag: tag.into(), kind, value }
    }

    #[test]
    fn the_baseline_is_a_weighted_average_of_the_last_six_complete_months_without_the_current_one() {
        let mut records = Vec::new();
        let months = ["2025-12", "2026-01", "2026-02", "2026-03", "2026-04", "2026-05", "2026-06"];
        for (index, month) in months.iter().enumerate() {
            records.push(buy(index as i64 + 1, &format!("{month}-10"), 210_000, &[GROCERY]));
        }
        records.push(buy(50, "2026-07-02", 9_999_900, &[GROCERY]));
        let report = run(&records, "2026-07-15");
        assert_eq!(report.window, ["2026-01", "2026-02", "2026-03", "2026-04", "2026-05", "2026-06"]);
        assert_eq!(monthly(&report, "Grocery"), 210_000);

        records.push(buy(51, "2026-06-20", 210_000, &[GROCERY]));
        let newest_heavier = run(&records, "2026-07-15");
        assert_eq!(monthly(&newest_heavier, "Grocery"), 270_000);
    }

    #[test]
    fn the_window_starts_at_the_first_spending_month_and_counts_quiet_months_as_zero() {
        let records = vec![buy(1, "2026-04-03", 30_000, &[GROCERY]), buy(2, "2026-06-03", 60_000, &[GROCERY])];
        let report = run(&records, "2026-07-01");
        assert_eq!(report.window, ["2026-04", "2026-05", "2026-06"]);
        assert_eq!(monthly(&report, "Grocery"), 35_000);
    }

    #[test]
    fn only_the_current_month_has_spending_so_there_is_no_baseline_yet() {
        let records = vec![buy(1, "2026-07-03", 30_000, &[GROCERY])];
        let report = run(&records, "2026-07-20");
        assert!(report.window.is_empty());
        assert!(report.baseline.tags.is_empty());
        assert_eq!(report.history_count, 1);
        assert_eq!(report.baseline_annual_minor, 0);
        assert!(run(&[], "2026-07-20").baseline.tags.is_empty());
        assert_eq!(run(&[], "2026-07-20").history_count, 0);
    }

    #[test]
    fn a_month_starts_in_the_device_zone_and_transfers_are_left_out() {
        let mut late = buy(1, "2026-06-30", 120_000, &[GROCERY]);
        late.spent_at = "2026-06-30T17:00:00Z".into();
        let transfer = buy(2, "2026-06-10", 500_000, &[GROCERY, SAVINGS]);
        let report = run(&[buy(3, "2026-06-01", 120_000, &[COFFEE]), late, transfer], "2026-07-10");
        assert_eq!(report.window, ["2026-06"]);
        assert_eq!(monthly(&report, "Grocery"), 0);
        assert_eq!(monthly(&report, " coffee "), 120_000);
    }

    #[test]
    fn an_amount_of_zero_counts_nowhere_not_even_as_the_first_spending_month() {
        let records = vec![
            buy(1, "2026-01-03", 0, &[GROCERY]),
            buy(2, "2026-05-03", 30_000, &[GROCERY]),
            buy(3, "2026-06-03", 0, &[]),
        ];
        let report = run(&records, "2026-07-01");
        assert_eq!(report.window, ["2026-05", "2026-06"]);
        assert_eq!(report.history_count, 1);
        assert_eq!(monthly(&report, "Grocery"), 10_000);
        let only_zero = run(&[buy(1, "2026-05-03", 0, &[GROCERY])], "2026-07-01");
        assert_eq!(only_zero.history_count, 0);
        assert!(only_zero.window.is_empty());
    }

    #[test]
    fn the_tag_is_the_expenses_first_tag_and_untagged_spending_counts_only_in_the_total() {
        let records = vec![buy(1, "2026-06-04", 100_000, &[GADGETS, GROCERY]), buy(2, "2026-06-05", 12_000, &[])];
        let report = run(&records, "2026-07-01");
        assert_eq!(monthly(&report, "Gadgets"), 100_000);
        assert_eq!(monthly(&report, "Grocery"), 0);
        assert_eq!(report.baseline.untagged_monthly_minor, 12_000);
        assert!(report.baseline.tags.iter().all(|tag| tag.name != "Uncategorized"));
        assert_eq!(report.baseline_annual_minor, 112_000 * 12);
        assert!(report.presets.iter().all(|preset| preset.rules.iter().all(|rule| rule.tag != "Uncategorized")));
    }

    fn mixed() -> Vec<Expense> {
        let mut records = Vec::new();
        let mut id = 0;
        for month in ["2026-01", "2026-02", "2026-03", "2026-04", "2026-05", "2026-06"] {
            for (tag, minor) in [(RENT, 1_500_000), (GROCERY, 800_000), (COFFEE, 300_000), (GADGETS, 200_000)] {
                id += 1;
                records.push(buy(id, &format!("{month}-08"), minor, &[tag]));
            }
            id += 1;
            records.push(buy(id, &format!("{month}-09"), 100_000, &[SHOPPING]));
        }
        records
    }

    #[test]
    fn trim_top_halves_the_three_biggest_flexible_tags_and_never_touches_rent_or_grocery() {
        let report = run(&mixed(), "2026-07-02");
        let trim = report.presets.iter().find(|preset| preset.code == ScenarioPresetCode::TrimTop).unwrap();
        let names: Vec<&str> = trim.rules.iter().map(|rule| rule.tag.as_str()).collect();
        assert_eq!(names, [" coffee ", "Gadgets", "Shopping"]);
        assert!(trim.rules.iter().all(|rule| rule.kind == ScenarioRuleKind::Multiplier && rule.value == 0.5));
        assert_eq!(trim.savings_annual_minor, (300_000 + 200_000 + 100_000) * 6);
        assert_eq!(trim.tag_count, 3);
        assert_eq!(trim.block, None);
    }

    #[test]
    fn pause_takes_the_shopping_tag_first_then_the_biggest_flexible_tag() {
        let report = run(&mixed(), "2026-07-02");
        let pause = report.presets.iter().find(|preset| preset.code == ScenarioPresetCode::PauseTag).unwrap();
        assert_eq!(pause.paused_tag.as_deref(), Some("Shopping"));
        assert_eq!(pause.rules, [rule("Shopping", ScenarioRuleKind::ZeroMonths, 3.0)]);
        assert_eq!(pause.savings_annual_minor, 300_000);

        let without: Vec<Expense> = mixed().into_iter().filter(|row| row.tags[0].id != SHOPPING).collect();
        let report = run(&without, "2026-07-02");
        let pause = report.presets.iter().find(|preset| preset.code == ScenarioPresetCode::PauseTag).unwrap();
        assert_eq!(pause.paused_tag.as_deref(), Some(" coffee "));
    }

    #[test]
    fn without_flexible_tags_trim_and_pause_are_blocked_and_rent_is_never_zeroed() {
        let rent_only: Vec<Expense> =
            mixed().into_iter().filter(|row| [RENT, GROCERY].contains(&row.tags[0].id)).collect();
        let report = run(&rent_only, "2026-07-02");
        for code in [ScenarioPresetCode::TrimTop, ScenarioPresetCode::PauseTag] {
            let preset = report.presets.iter().find(|preset| preset.code == code).unwrap();
            assert!(preset.rules.is_empty());
            assert_eq!(preset.block, Some(ScenarioPresetBlock::NoFlexibleTags));
        }
        for preset in &report.presets {
            let impact = apply(&report.baseline, &preset.rules, 0, 0);
            let rent = impact.tags.iter().find(|tag| tag.name == "Rent").unwrap();
            assert!(rent.scenario_annual_minor > 0, "{:?} zeroes Rent", preset.code);
        }
    }

    #[test]
    fn bank_large_leaves_out_bills_and_rent_and_caps_at_the_monthly_minus_large_buys() {
        let mut records = mixed();
        records.push(buy(900, "2026-03-15", 1_200_000, &[GADGETS]));
        let report = run(&records, "2026-07-02");
        let bank = report.presets.iter().find(|preset| preset.code == ScenarioPresetCode::BankLarge).unwrap();
        assert!(bank.rules.iter().all(|rule| rule.tag != "Rent"));
        assert!(bank.rules.iter().any(|rule| rule.tag == "Gadgets"));
        let blocked = run(&[buy(1, "2026-06-01", 100, &[COFFEE])], "2026-07-02");
        let bank = blocked.presets.iter().find(|preset| preset.code == ScenarioPresetCode::BankLarge).unwrap();
        assert_eq!(bank.block, Some(ScenarioPresetBlock::NoLargeBuys));
    }

    #[test]
    fn a_large_buy_is_one_at_the_floor_or_above() {
        let at_floor = run(&[buy(1, "2026-06-01", 200_000, &[COFFEE])], "2026-07-02");
        let bank = at_floor.presets.iter().find(|preset| preset.code == ScenarioPresetCode::BankLarge).unwrap();
        assert_eq!(bank.block, None);
        let below = run(&[buy(1, "2026-06-01", 199_999, &[COFFEE])], "2026-07-02");
        let bank = below.presets.iter().find(|preset| preset.code == ScenarioPresetCode::BankLarge).unwrap();
        assert_eq!(bank.block, Some(ScenarioPresetBlock::NoLargeBuys));
    }

    #[test]
    fn match_last_year_scales_every_tag_only_when_last_year_was_lower() {
        let mut records = mixed();
        records.push(buy(800, "2025-05-01", 1_000_000, &[GROCERY]));
        let report = run(&records, "2026-07-02");
        let last = report.presets.iter().find(|preset| preset.code == ScenarioPresetCode::MatchLastYear).unwrap();
        let share = 1_000_000.0 / (2_900_000.0 * 12.0);
        assert_eq!(last.rules.len(), report.baseline.tags.len());
        assert!(last.rules.iter().all(|rule| rule.value == share));
        assert_eq!(last.block, None);

        let none = run(&mixed(), "2026-07-02");
        let last = none.presets.iter().find(|preset| preset.code == ScenarioPresetCode::MatchLastYear).unwrap();
        assert_eq!(last.block, Some(ScenarioPresetBlock::NoLastYear));

        records.push(buy(801, "2025-06-01", 40_000_000, &[GROCERY]));
        let higher = run(&records, "2026-07-02");
        let last = higher.presets.iter().find(|preset| preset.code == ScenarioPresetCode::MatchLastYear).unwrap();
        assert_eq!(last.block, Some(ScenarioPresetBlock::AtOrBelowLastYear));
    }

    #[test]
    fn cap_spikes_caps_each_tag_at_its_median_active_month_and_saves_nothing_when_steady() {
        let report = run(&mixed(), "2026-07-02");
        let spikes = report.presets.iter().find(|preset| preset.code == ScenarioPresetCode::CapSpikes).unwrap();
        assert!(spikes.rules.iter().any(|rule| *rule == rule_of("Rent", 15_000.0)));
        assert_eq!(spikes.block, Some(ScenarioPresetBlock::SavesNothing));
    }

    fn rule_of(tag: &str, value: f64) -> ScenarioRule {
        rule(tag, ScenarioRuleKind::CapMonthly, value)
    }

    #[test]
    fn rules_apply_in_order_per_tag_and_a_rule_without_spending_changes_nothing() {
        let base = baseline(vec![base_tag("Food", 937_500, false), base_tag("Rent", 1_200_000, true)]);
        let impact = apply(
            &base,
            &[
                rule("Food", ScenarioRuleKind::Multiplier, 0.5),
                rule("Gone", ScenarioRuleKind::Multiplier, 0.0),
                rule("Rent", ScenarioRuleKind::CapMonthly, 10_000.0),
            ],
            600,
            0,
        );
        let food = impact.tags.iter().find(|tag| tag.name == "Food").unwrap();
        assert_eq!(food.scenario_annual_minor, 5_625_000);
        assert_eq!(food.scenario_monthly_minor, 468_750);
        assert_eq!(food.savings_annual_minor, 5_625_000);
        let gone = impact.tags.iter().find(|tag| tag.name == "Gone").unwrap();
        assert!(!gone.has_spending);
        assert_eq!(gone.savings_annual_minor, 0);
        assert_eq!(gone.change.as_ref().unwrap().cut_pct, 100);
        assert_eq!(impact.tags.last().unwrap().name, "Gone");
        assert_eq!(impact.savings_annual_minor, 5_625_000 + 2_400_000);
        assert_eq!(impact.savings_monthly_minor, 668_750);
    }

    #[test]
    fn a_pause_keeps_the_other_months_and_several_rules_on_one_tag_combine() {
        let base = baseline(vec![base_tag("Fun", 100_000, false)]);
        let paused = apply(&base, &[rule("Fun", ScenarioRuleKind::ZeroMonths, 2.0)], 0, 0);
        assert_eq!(paused.tags[0].scenario_annual_minor, 1_000_000);
        let combined = apply(
            &base,
            &[rule("Fun", ScenarioRuleKind::Multiplier, 0.5), rule("Fun", ScenarioRuleKind::CapMonthly, 400.0)],
            0,
            0,
        );
        assert_eq!(combined.tags[0].scenario_annual_minor, 480_000);
        let change = combined.tags[0].change.as_ref().unwrap();
        assert_eq!(change.rule_count, 2);
        assert_eq!(change.kind, ScenarioRuleKind::CapMonthly);
        assert_eq!(change.cap_monthly_minor, 40_000);
    }

    #[test]
    fn a_pause_after_another_rule_on_the_same_tag_counts_from_the_baseline_month_as_the_old_app_did() {
        let base = baseline(vec![base_tag("Fun", 100_000, false)]);
        let rules = [rule("Fun", ScenarioRuleKind::Multiplier, 0.5), rule("Fun", ScenarioRuleKind::ZeroMonths, 2.0)];
        let impact = apply(&base, &rules, 0, 0);
        assert_eq!(impact.tags[0].scenario_annual_minor, 1_000_000);
    }

    #[test]
    fn growth_compounds_the_yearly_savings_from_year_zero() {
        let base = baseline(vec![base_tag("Fun", 100_000, false)]);
        let impact = apply(&base, &[rule("Fun", ScenarioRuleKind::Multiplier, 0.0)], 600, 2);
        let values: Vec<i64> = impact.growth.iter().map(|point| point.value_minor).collect();
        assert_eq!(values, [0, 1_200_000, 2_472_000]);
        let flat = apply(&base, &[rule("Fun", ScenarioRuleKind::Multiplier, 0.0)], 0, 2);
        assert_eq!(flat.growth.last().unwrap().value_minor, 2_400_000);
    }

    #[test]
    fn the_solver_leaves_bills_alone_by_choice_and_cuts_at_most_half_of_each_tag() {
        let base = baseline(vec![
            base_tag("Rent", 1_000_000, true),
            base_tag("Food", 500_000, false),
            base_tag("Fun", 100_000, false),
        ]);
        let proposal = solve(&base, 3_300_000, true);
        assert_eq!(
            proposal.rules,
            [rule("Food", ScenarioRuleKind::Multiplier, 0.5), rule("Fun", ScenarioRuleKind::Multiplier, 0.75)]
        );
        assert_eq!(proposal.achieved_minor, 3_300_000);
        let short = solve(&base, 5_000_000, true);
        assert_eq!(short.achieved_minor, 3_600_000);
        let all = solve(&base, 1_200_000, false);
        assert_eq!(all.rules, [rule("Rent", ScenarioRuleKind::Multiplier, 0.9)]);
        assert!(solve(&base, 0, true).rules.is_empty());
    }

    #[test]
    fn the_goal_timeline_rounds_months_up() {
        assert_eq!(goal(20_000_000, 500_000, 0), Some(GoalTimeline { baseline_months: 40, scenario_months: 40 }));
        assert_eq!(
            goal(20_000_000, 500_000, 6_000_000),
            Some(GoalTimeline { baseline_months: 40, scenario_months: 20 })
        );
        assert_eq!(
            goal(20_000_001, 500_000, 6_000_000),
            Some(GoalTimeline { baseline_months: 41, scenario_months: 21 })
        );
        assert_eq!(goal(0, 500_000, 0), None);
        assert_eq!(goal(100, 0, 0), None);
    }

    #[test]
    fn a_sheet_change_saves_the_old_apps_units() {
        assert_eq!(rule_for("Fun", ScenarioEdit::Cut { percent: 25 }, 2).value, 0.75);
        assert_eq!(rule_for("Fun", ScenarioEdit::Cut { percent: 100 }, 2).value, 0.0);
        assert_eq!(rule_for("Fun", ScenarioEdit::Cut { percent: 140 }, 2).value, 0.0);
        assert_eq!(rule_for("Fun", ScenarioEdit::Cap { monthly_minor: 300_050 }, 2).value, 3_000.5);
        assert_eq!(rule_for("Fun", ScenarioEdit::Cap { monthly_minor: -5 }, 2).value, 0.0);
        assert_eq!(rule_for("Fun", ScenarioEdit::Pause { months: 0 }, 2).value, 1.0);
        assert_eq!(rule_for("Fun", ScenarioEdit::Pause { months: 13 }, 2).value, 12.0);
        assert_eq!(rule_for("Fun", ScenarioEdit::Pause { months: 13 }, 2).kind, ScenarioRuleKind::ZeroMonths);
    }

    #[test]
    fn the_cap_slider_reaches_120_percent_in_hundred_peso_steps() {
        let report = run(&mixed(), "2026-07-02");
        let coffee = report.baseline.tags.iter().find(|tag| tag.name == " coffee ").unwrap();
        assert_eq!(coffee.cap_max_minor, 360_000);
        assert_eq!(coffee.default_cap_minor, 230_000);
        assert_eq!(report.rules.cap_step_minor, 10_000);
    }
}
