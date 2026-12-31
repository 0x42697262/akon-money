use analytics::scenarios::{
    GoalTimeline, GrowthPoint, ScenarioBaseline, ScenarioChange, ScenarioEdit, ScenarioImpact, ScenarioPreset,
    ScenarioPresetBlock, ScenarioPresetCode, ScenarioProposal, ScenarioRule, ScenarioRuleKind, ScenarioRules,
    ScenarioTag, ScenarioTagImpact, Scenarios,
};
use store::models::{SavedRuleKind, SavedScenario, SavedScenarioRule};

fn count(value: usize) -> i64 {
    i64::try_from(value).unwrap_or(i64::MAX)
}

#[derive(uniffi::Enum, Clone, Copy, Debug, PartialEq, Eq)]
pub enum WhatIfRuleKind {
    Multiplier,
    CapMonthly,
    ZeroMonths,
}

impl From<ScenarioRuleKind> for WhatIfRuleKind {
    fn from(kind: ScenarioRuleKind) -> Self {
        match kind {
            ScenarioRuleKind::Multiplier => Self::Multiplier,
            ScenarioRuleKind::CapMonthly => Self::CapMonthly,
            ScenarioRuleKind::ZeroMonths => Self::ZeroMonths,
        }
    }
}

impl From<WhatIfRuleKind> for ScenarioRuleKind {
    fn from(kind: WhatIfRuleKind) -> Self {
        match kind {
            WhatIfRuleKind::Multiplier => Self::Multiplier,
            WhatIfRuleKind::CapMonthly => Self::CapMonthly,
            WhatIfRuleKind::ZeroMonths => Self::ZeroMonths,
        }
    }
}

impl From<SavedRuleKind> for WhatIfRuleKind {
    fn from(kind: SavedRuleKind) -> Self {
        match kind {
            SavedRuleKind::Multiplier => Self::Multiplier,
            SavedRuleKind::CapMonthly => Self::CapMonthly,
            SavedRuleKind::ZeroMonths => Self::ZeroMonths,
        }
    }
}

impl From<WhatIfRuleKind> for SavedRuleKind {
    fn from(kind: WhatIfRuleKind) -> Self {
        match kind {
            WhatIfRuleKind::Multiplier => Self::Multiplier,
            WhatIfRuleKind::CapMonthly => Self::CapMonthly,
            WhatIfRuleKind::ZeroMonths => Self::ZeroMonths,
        }
    }
}

/// One what-if rule as the old app saved it: the tag by name and the value in its own unit (the
/// kept fraction, major units a month, or a month count).
#[derive(uniffi::Record, Clone, Debug, PartialEq)]
pub struct WhatIfRuleRecord {
    pub tag: String,
    pub kind: WhatIfRuleKind,
    pub value: f64,
}

impl From<ScenarioRule> for WhatIfRuleRecord {
    fn from(rule: ScenarioRule) -> Self {
        Self { tag: rule.tag, kind: rule.kind.into(), value: rule.value }
    }
}

impl From<WhatIfRuleRecord> for ScenarioRule {
    fn from(rule: WhatIfRuleRecord) -> Self {
        Self { tag: rule.tag, kind: rule.kind.into(), value: rule.value }
    }
}

impl From<SavedScenarioRule> for WhatIfRuleRecord {
    fn from(rule: SavedScenarioRule) -> Self {
        Self { tag: rule.category, kind: rule.kind.into(), value: rule.value }
    }
}

impl From<WhatIfRuleRecord> for SavedScenarioRule {
    fn from(rule: WhatIfRuleRecord) -> Self {
        Self { category: rule.tag, kind: rule.kind.into(), value: rule.value }
    }
}

#[derive(uniffi::Record, Clone, Debug, PartialEq)]
pub struct SavedWhatIfRecord {
    pub name: String,
    pub rules: Vec<WhatIfRuleRecord>,
}

impl From<SavedScenario> for SavedWhatIfRecord {
    fn from(saved: SavedScenario) -> Self {
        Self { name: saved.name, rules: saved.rules.into_iter().map(Into::into).collect() }
    }
}

impl From<SavedWhatIfRecord> for SavedScenario {
    fn from(saved: SavedWhatIfRecord) -> Self {
        Self { name: saved.name, rules: saved.rules.into_iter().map(Into::into).collect() }
    }
}

/// A tag-sheet change in the units of its controls.
#[derive(uniffi::Enum, Clone, Copy, Debug, PartialEq, Eq)]
pub enum WhatIfEditInput {
    Cut { percent: u32 },
    Cap { monthly_minor: i64 },
    Pause { months: u32 },
}

impl From<WhatIfEditInput> for ScenarioEdit {
    fn from(edit: WhatIfEditInput) -> Self {
        match edit {
            WhatIfEditInput::Cut { percent } => Self::Cut { percent },
            WhatIfEditInput::Cap { monthly_minor } => Self::Cap { monthly_minor },
            WhatIfEditInput::Pause { months } => Self::Pause { months },
        }
    }
}

#[derive(uniffi::Record, Clone, Debug, PartialEq, Eq)]
pub struct WhatIfTagRecord {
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

impl From<ScenarioTag> for WhatIfTagRecord {
    fn from(tag: ScenarioTag) -> Self {
        Self {
            tag_id: tag.tag_id,
            name: tag.name,
            color: tag.color,
            monthly_minor: tag.monthly_minor,
            annual_minor: tag.annual_minor,
            median_monthly_minor: tag.median_monthly_minor,
            prior_annual_minor: tag.prior_annual_minor,
            essential: tag.essential,
            flexible: tag.flexible,
            cap_max_minor: tag.cap_max_minor,
            default_cap_minor: tag.default_cap_minor,
        }
    }
}

impl From<WhatIfTagRecord> for ScenarioTag {
    fn from(tag: WhatIfTagRecord) -> Self {
        Self {
            tag_id: tag.tag_id,
            name: tag.name,
            color: tag.color,
            monthly_minor: tag.monthly_minor,
            annual_minor: tag.annual_minor,
            median_monthly_minor: tag.median_monthly_minor,
            prior_annual_minor: tag.prior_annual_minor,
            essential: tag.essential,
            flexible: tag.flexible,
            cap_max_minor: tag.cap_max_minor,
            default_cap_minor: tag.default_cap_minor,
        }
    }
}

/// The monthly baseline the what-ifs change; Kotlin passes it back unchanged to apply rules.
#[derive(uniffi::Record, Clone, Debug, PartialEq, Eq)]
pub struct WhatIfBaselineRecord {
    pub exponent: u32,
    pub tags: Vec<WhatIfTagRecord>,
    pub untagged_monthly_minor: i64,
}

impl From<ScenarioBaseline> for WhatIfBaselineRecord {
    fn from(baseline: ScenarioBaseline) -> Self {
        Self {
            exponent: baseline.exponent,
            tags: baseline.tags.into_iter().map(Into::into).collect(),
            untagged_monthly_minor: baseline.untagged_monthly_minor,
        }
    }
}

impl From<WhatIfBaselineRecord> for ScenarioBaseline {
    fn from(baseline: WhatIfBaselineRecord) -> Self {
        Self {
            exponent: baseline.exponent,
            tags: baseline.tags.into_iter().map(Into::into).collect(),
            untagged_monthly_minor: baseline.untagged_monthly_minor,
        }
    }
}

#[derive(uniffi::Enum, Clone, Copy, Debug, PartialEq, Eq)]
pub enum WhatIfPresetCode {
    TrimTop,
    CapSpikes,
    MatchLastYear,
    PauseTag,
    BankLarge,
}

impl From<ScenarioPresetCode> for WhatIfPresetCode {
    fn from(code: ScenarioPresetCode) -> Self {
        match code {
            ScenarioPresetCode::TrimTop => Self::TrimTop,
            ScenarioPresetCode::CapSpikes => Self::CapSpikes,
            ScenarioPresetCode::MatchLastYear => Self::MatchLastYear,
            ScenarioPresetCode::PauseTag => Self::PauseTag,
            ScenarioPresetCode::BankLarge => Self::BankLarge,
        }
    }
}

#[derive(uniffi::Enum, Clone, Copy, Debug, PartialEq, Eq)]
pub enum WhatIfPresetBlock {
    NoFlexibleTags,
    NoLastYear,
    AtOrBelowLastYear,
    NoLargeBuys,
    SavesNothing,
}

impl From<ScenarioPresetBlock> for WhatIfPresetBlock {
    fn from(block: ScenarioPresetBlock) -> Self {
        match block {
            ScenarioPresetBlock::NoFlexibleTags => Self::NoFlexibleTags,
            ScenarioPresetBlock::NoLastYear => Self::NoLastYear,
            ScenarioPresetBlock::AtOrBelowLastYear => Self::AtOrBelowLastYear,
            ScenarioPresetBlock::NoLargeBuys => Self::NoLargeBuys,
            ScenarioPresetBlock::SavesNothing => Self::SavesNothing,
        }
    }
}

#[derive(uniffi::Record, Clone, Debug, PartialEq)]
pub struct WhatIfPresetOut {
    pub code: WhatIfPresetCode,
    pub rules: Vec<WhatIfRuleRecord>,
    pub savings_annual_minor: i64,
    pub tag_count: i64,
    pub paused_tag: Option<String>,
    pub block: Option<WhatIfPresetBlock>,
}

impl From<ScenarioPreset> for WhatIfPresetOut {
    fn from(preset: ScenarioPreset) -> Self {
        Self {
            code: preset.code.into(),
            rules: preset.rules.into_iter().map(Into::into).collect(),
            savings_annual_minor: preset.savings_annual_minor,
            tag_count: count(preset.tag_count),
            paused_tag: preset.paused_tag,
            block: preset.block.map(Into::into),
        }
    }
}

#[derive(uniffi::Record, Clone, Debug, PartialEq)]
pub struct WhatIfRulesOut {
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

impl From<ScenarioRules> for WhatIfRulesOut {
    fn from(rules: ScenarioRules) -> Self {
        Self {
            window_months: rules.window_months,
            trim_count: rules.trim_count,
            trim_cut_pct: rules.trim_cut_pct,
            pause_preset_months: rules.pause_preset_months,
            pause_min_months: rules.pause_min_months,
            pause_max_months: rules.pause_max_months,
            large_floor_minor: rules.large_floor_minor,
            solver_max_cut_pct: rules.solver_max_cut_pct,
            growth_default_bp: rules.growth_default_bp,
            growth_max_bp: rules.growth_max_bp,
            growth_step_bp: rules.growth_step_bp,
            chart_years: rules.chart_years,
            chart_years_default: rules.chart_years_default,
            cut_step_pct: rules.cut_step_pct,
            quick_cuts_pct: rules.quick_cuts_pct,
            cap_step_minor: rules.cap_step_minor,
            cap_slider_pct: rules.cap_slider_pct,
            default_cut_pct: rules.default_cut_pct,
            default_pause_months: rules.default_pause_months,
        }
    }
}

/// The Scenarios report: its rules, the baseline, the presets and how much history it saw.
#[derive(uniffi::Record, Clone, Debug, PartialEq)]
pub struct WhatIfReportOut {
    pub rules: WhatIfRulesOut,
    pub baseline: WhatIfBaselineRecord,
    pub baseline_annual_minor: i64,
    pub presets: Vec<WhatIfPresetOut>,
    pub history_count: i64,
    pub window: Vec<String>,
}

impl From<Scenarios> for WhatIfReportOut {
    fn from(report: Scenarios) -> Self {
        Self {
            rules: report.rules.into(),
            baseline: report.baseline.into(),
            baseline_annual_minor: report.baseline_annual_minor,
            presets: report.presets.into_iter().map(Into::into).collect(),
            history_count: count(report.history_count),
            window: report.window,
        }
    }
}

#[derive(uniffi::Record, Clone, Debug, PartialEq, Eq)]
pub struct WhatIfChangeOut {
    pub kind: WhatIfRuleKind,
    pub rule_count: i64,
    pub cut_pct: i64,
    pub cap_monthly_minor: i64,
    pub pause_months: u32,
}

impl From<ScenarioChange> for WhatIfChangeOut {
    fn from(change: ScenarioChange) -> Self {
        Self {
            kind: change.kind.into(),
            rule_count: count(change.rule_count),
            cut_pct: change.cut_pct,
            cap_monthly_minor: change.cap_monthly_minor,
            pause_months: change.pause_months,
        }
    }
}

#[derive(uniffi::Record, Clone, Debug, PartialEq, Eq)]
pub struct WhatIfTagImpactOut {
    pub name: String,
    pub tag_id: Option<i64>,
    pub monthly_minor: i64,
    pub scenario_monthly_minor: i64,
    pub annual_minor: i64,
    pub scenario_annual_minor: i64,
    pub savings_annual_minor: i64,
    pub change: Option<WhatIfChangeOut>,
    pub has_spending: bool,
}

impl From<ScenarioTagImpact> for WhatIfTagImpactOut {
    fn from(tag: ScenarioTagImpact) -> Self {
        Self {
            name: tag.name,
            tag_id: tag.tag_id,
            monthly_minor: tag.monthly_minor,
            scenario_monthly_minor: tag.scenario_monthly_minor,
            annual_minor: tag.annual_minor,
            scenario_annual_minor: tag.scenario_annual_minor,
            savings_annual_minor: tag.savings_annual_minor,
            change: tag.change.map(Into::into),
            has_spending: tag.has_spending,
        }
    }
}

#[derive(uniffi::Record, Clone, Copy, Debug, PartialEq, Eq)]
pub struct WhatIfGrowthPointOut {
    pub year: u32,
    pub value_minor: i64,
}

impl From<GrowthPoint> for WhatIfGrowthPointOut {
    fn from(point: GrowthPoint) -> Self {
        Self { year: point.year, value_minor: point.value_minor }
    }
}

#[derive(uniffi::Record, Clone, Debug, PartialEq)]
pub struct WhatIfImpactOut {
    pub baseline_annual_minor: i64,
    pub scenario_annual_minor: i64,
    pub savings_annual_minor: i64,
    pub savings_monthly_minor: i64,
    pub savings_share_pct: f64,
    pub tags: Vec<WhatIfTagImpactOut>,
    pub growth: Vec<WhatIfGrowthPointOut>,
}

impl From<ScenarioImpact> for WhatIfImpactOut {
    fn from(impact: ScenarioImpact) -> Self {
        Self {
            baseline_annual_minor: impact.baseline_annual_minor,
            scenario_annual_minor: impact.scenario_annual_minor,
            savings_annual_minor: impact.savings_annual_minor,
            savings_monthly_minor: impact.savings_monthly_minor,
            savings_share_pct: impact.savings_share_pct,
            tags: impact.tags.into_iter().map(Into::into).collect(),
            growth: impact.growth.into_iter().map(Into::into).collect(),
        }
    }
}

#[derive(uniffi::Record, Clone, Debug, PartialEq)]
pub struct WhatIfProposalOut {
    pub rules: Vec<WhatIfRuleRecord>,
    pub target_minor: i64,
    pub achieved_minor: i64,
}

impl From<ScenarioProposal> for WhatIfProposalOut {
    fn from(proposal: ScenarioProposal) -> Self {
        Self {
            rules: proposal.rules.into_iter().map(Into::into).collect(),
            target_minor: proposal.target_minor,
            achieved_minor: proposal.achieved_minor,
        }
    }
}

#[derive(uniffi::Record, Clone, Copy, Debug, PartialEq, Eq)]
pub struct WhatIfGoalOut {
    pub baseline_months: i64,
    pub scenario_months: i64,
}

impl From<GoalTimeline> for WhatIfGoalOut {
    fn from(goal: GoalTimeline) -> Self {
        Self { baseline_months: goal.baseline_months, scenario_months: goal.scenario_months }
    }
}

/// `rules` applied to `baseline`, with the growth of the yearly savings over `years` at
/// `growth_bp` basis points a year.
#[uniffi::export]
fn what_if_apply(
    baseline: WhatIfBaselineRecord,
    rules: Vec<WhatIfRuleRecord>,
    growth_bp: u32,
    years: u32,
) -> WhatIfImpactOut {
    let rules: Vec<ScenarioRule> = rules.into_iter().map(Into::into).collect();
    analytics::scenarios::apply(&baseline.into(), &rules, growth_bp, years).into()
}

/// Changes that add up to `target_minor` a year, biggest tags first, at most half of each.
#[uniffi::export]
fn what_if_solve(baseline: WhatIfBaselineRecord, target_minor: i64, leave_bills: bool) -> WhatIfProposalOut {
    analytics::scenarios::solve(&baseline.into(), target_minor, leave_bills).into()
}

/// Months to a goal now and with the what-if's yearly savings; none without both amounts.
#[uniffi::export]
fn what_if_goal(goal_minor: i64, set_aside_minor: i64, savings_annual_minor: i64) -> Option<WhatIfGoalOut> {
    analytics::scenarios::goal(goal_minor, set_aside_minor, savings_annual_minor).map(Into::into)
}

/// Scenarios' rules at `exponent`, for screens that show the saved settings without a report.
#[uniffi::export]
fn what_if_rules(exponent: u32) -> WhatIfRulesOut {
    analytics::scenarios::rules(exponent).into()
}

/// The rule a tag-sheet change saves, in the old app's units at `exponent`.
#[uniffi::export]
fn what_if_rule(tag: String, edit: WhatIfEditInput, exponent: u32) -> WhatIfRuleRecord {
    analytics::scenarios::rule_for(&tag, edit.into(), exponent).into()
}

#[cfg(test)]
mod tests {
    use std::path::PathBuf;
    use std::sync::atomic::{AtomicUsize, Ordering};

    use chrono::NaiveDate;

    use crate::error::FfiError;
    use crate::records::{NewExpenseInput, NewTagInput};
    use crate::scenarios::{
        what_if_apply, what_if_goal, what_if_rule, what_if_rules, what_if_solve, SavedWhatIfRecord, WhatIfEditInput,
        WhatIfGoalOut, WhatIfPresetBlock, WhatIfPresetCode, WhatIfRuleKind, WhatIfRuleRecord,
    };
    use crate::store_object::Store;
    use analytics::normalize::LocalZone;
    use store::error::ErrorCode;

    const MANILA: &str = "Asia/Manila";
    const SAVED_KEY: &str = "akon-money:metrics:saved-scenarios:v1";
    const FIXTURE_VALUE: &str =
        r#"[{"name":"Less eating out","rules":[{"category":"Eating Out","type":"multiplier","value":0.5}]}]"#;

    static NEXT: AtomicUsize = AtomicUsize::new(0);

    fn tmp(name: &str) -> PathBuf {
        let unique = NEXT.fetch_add(1, Ordering::Relaxed);
        std::env::temp_dir().join(format!("akon_ffi_whatif_{}_{unique}_{name}", std::process::id()))
    }

    fn cleanup(path: &std::path::Path) {
        for suffix in ["", "-wal", "-shm", "-journal"] {
            std::fs::remove_file(format!("{}{suffix}", path.display())).unwrap_or_default();
        }
    }

    fn fixture_copy(name: &str) -> (Store, PathBuf) {
        let source = PathBuf::from(env!("CARGO_MANIFEST_DIR")).join("../../tests/fixtures/synthetic-v7.db");
        let path = tmp(name);
        std::fs::copy(source, &path).unwrap();
        (Store::open(path.to_string_lossy().into_owned()).unwrap(), path)
    }

    fn stored(store: &Store) -> Option<String> {
        store.list_app_state().unwrap().into_iter().find(|entry| entry.key == SAVED_KEY).map(|entry| entry.value)
    }

    fn rule(tag: &str, kind: WhatIfRuleKind, value: f64) -> WhatIfRuleRecord {
        WhatIfRuleRecord { tag: tag.into(), kind, value }
    }

    fn tag_id(store: &Store, name: &str) -> i64 {
        store.list_tags().unwrap().into_iter().find(|tag| tag.name == name).unwrap().id
    }

    #[test]
    fn the_fixture_what_if_reads_and_writes_back_byte_for_byte() {
        let (store, path) = fixture_copy("fixture.db");
        let saved = store.saved_what_ifs().unwrap();
        assert_eq!(
            saved,
            [SavedWhatIfRecord {
                name: "Less eating out".into(),
                rules: vec![rule("Eating Out", WhatIfRuleKind::Multiplier, 0.5)]
            }]
        );
        store.replace_saved_what_ifs(saved).unwrap();
        assert_eq!(stored(&store).as_deref(), Some(FIXTURE_VALUE));
        drop(store);
        cleanup(&path);
    }

    #[test]
    fn a_tag_rename_rewrites_the_saved_what_ifs_and_an_unreadable_value_is_never_overwritten() {
        let (store, path) = fixture_copy("rename.db");
        let id = tag_id(&store, "Eating Out");
        let current = store.list_tags().unwrap().into_iter().find(|tag| tag.id == id).unwrap();
        let input = NewTagInput {
            id: None,
            name: "Dining".into(),
            color: current.color,
            category: current.category,
            is_transfer: current.is_transfer,
        };
        store.update_tag(id, input).unwrap();
        assert_eq!(stored(&store), Some(FIXTURE_VALUE.replace("Eating Out", "Dining")));

        store.put_app_state(SAVED_KEY.into(), "[{\"name\":\"x\"}]".into()).unwrap();
        let read = store.saved_what_ifs();
        assert!(matches!(read, Err(FfiError::Validation { code: ErrorCode::SavedScenariosUnreadable, .. })));
        let write = store.replace_saved_what_ifs(vec![]);
        assert!(matches!(write, Err(FfiError::Validation { code: ErrorCode::SavedScenariosUnreadable, .. })));
        assert_eq!(stored(&store).as_deref(), Some("[{\"name\":\"x\"}]"));
        drop(store);
        cleanup(&path);
    }

    #[test]
    fn the_report_crosses_in_minor_units_with_codes_and_leaves_out_the_current_month() {
        let path = tmp("report.db");
        let store = Store::open_with_legacy_seed(path.to_string_lossy().into_owned()).unwrap();
        let coffee = tag_id(&store, "Eating Out");
        let rent = tag_id(&store, "Rent");
        for (amount, date, tag) in [
            (300_000, "2026-05-03", coffee),
            (600_000, "2026-06-03", coffee),
            (1_500_000, "2026-06-01", rent),
            (9_900_000, "2026-07-02", coffee),
        ] {
            let input = NewExpenseInput {
                amount_minor: amount,
                notes: String::new(),
                spent_at: format!("{date}T12:00:00+08:00"),
                tag_ids: vec![tag],
                currency_code: None,
                rate: None,
            };
            store.create_expense(input, MANILA.into()).unwrap();
        }
        let zone = LocalZone::parse(MANILA).unwrap();
        let today = NaiveDate::from_ymd_opt(2026, 7, 20).unwrap();
        let report = store.what_ifs_on(&zone, today).unwrap();
        assert_eq!(report.window, ["2026-05", "2026-06"]);
        let names: Vec<&str> = report.baseline.tags.iter().map(|tag| tag.name.as_str()).collect();
        assert_eq!(names, ["Rent", "Eating Out"]);
        let coffee_row = report.baseline.tags.iter().find(|tag| tag.name == "Eating Out").unwrap();
        assert_eq!(coffee_row.monthly_minor, 500_000);
        assert!(coffee_row.flexible);
        assert!(report.baseline.tags.iter().find(|tag| tag.name == "Rent").unwrap().essential);
        assert_eq!(report.history_count, 4);
        let trim = report.presets.iter().find(|preset| preset.code == WhatIfPresetCode::TrimTop).unwrap();
        assert_eq!(trim.rules, [rule("Eating Out", WhatIfRuleKind::Multiplier, 0.5)]);
        assert_eq!(trim.savings_annual_minor, 3_000_000);
        let last = report.presets.iter().find(|preset| preset.code == WhatIfPresetCode::MatchLastYear).unwrap();
        assert_eq!(last.block, Some(WhatIfPresetBlock::NoLastYear));

        let impact = what_if_apply(
            report.baseline.clone(),
            vec![rule("Eating Out", WhatIfRuleKind::CapMonthly, 2_000.0)],
            600,
            10,
        );
        assert_eq!(impact.savings_annual_minor, 3_600_000);
        assert_eq!(impact.growth.len(), 11);
        let proposal = what_if_solve(report.baseline.clone(), 1_000_000, true);
        assert_eq!(proposal.rules.len(), 1);
        assert_eq!(proposal.rules[0].tag, "Eating Out");
        drop(store);
        cleanup(&path);
    }

    #[test]
    fn the_rules_cross_without_any_data_at_the_given_exponent() {
        let rules = what_if_rules(2);
        assert_eq!((rules.growth_default_bp, rules.growth_max_bp, rules.chart_years_default), (600, 1_200, 10));
        assert_eq!(rules.cap_step_minor, 10_000);
        assert_eq!(what_if_rules(0).cap_step_minor, 100);
    }

    #[test]
    fn the_goal_and_the_sheet_rule_cross_as_plain_values() {
        assert_eq!(what_if_goal(1_000, 100, 1_200), Some(WhatIfGoalOut { baseline_months: 10, scenario_months: 5 }));
        assert_eq!(what_if_goal(1_000, 0, 1_200), None);
        assert_eq!(
            what_if_rule("Fun".into(), WhatIfEditInput::Cap { monthly_minor: 300_000 }, 2),
            rule("Fun", WhatIfRuleKind::CapMonthly, 3_000.0)
        );
        assert_eq!(
            what_if_rule("Fun".into(), WhatIfEditInput::Cut { percent: 35 }, 2),
            rule("Fun", WhatIfRuleKind::Multiplier, 0.65)
        );
    }
}
