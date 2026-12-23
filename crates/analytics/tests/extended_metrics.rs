#![allow(clippy::unwrap_used, clippy::expect_used)]

use analytics::calendar::{date_from_day_index, day_index_of, format_date, parse_date};
use analytics::extended::anomalies::{AnomalyBadge, RollingLabel};
use analytics::extended::momentum::MomentumLabel;
use analytics::extended::scenarios::{
    apply_scenario, goal_timeline, solve_for_savings, ScenarioCategory, ScenarioRule, ScenarioRuleType,
};
use analytics::extended::{extended_metrics, ExtendedOptions, ExtendedReport, ProjectionMethod};
use analytics::input::{Expense, TagRef};
use analytics::normalize::LocalZone;

const MANILA_MINUTES: i32 = 480;
const CENTS: f64 = 100.0;
const NOON: &str = "12:00:00";
const TOLERANCE: f64 = 1e-6;

struct Fixtures {
    next_id: i64,
}

impl Fixtures {
    fn new() -> Self {
        Self { next_id: 1 }
    }

    fn id(&mut self) -> i64 {
        let id = self.next_id;
        self.next_id += 1;
        id
    }

    fn tag(&mut self, name: &str, category: &str) -> TagRef {
        TagRef {
            id: self.id(),
            name: name.into(),
            color: "#123456".into(),
            category: category.into(),
            is_transfer: false,
        }
    }

    fn transfer(&mut self, name: &str) -> TagRef {
        TagRef { is_transfer: true, ..self.tag(name, "General") }
    }

    fn expense(&mut self, amount: f64, date: &str, tags: &[TagRef]) -> Expense {
        Expense {
            id: self.id(),
            amount_minor: (amount * CENTS).round() as u64,
            currency_exponent: 2,
            spent_at: format!("{date}T{NOON}"),
            tags: tags.to_vec(),
            main_amount_minor: None,
            main_currency_exponent: None,
        }
    }

    fn one(&mut self, amount: f64, date: &str, tag: &TagRef) -> Expense {
        self.expense(amount, date, std::slice::from_ref(tag))
    }

    fn series(&mut self, start: &str, amounts: &[f64], tag: &TagRef, step_days: i64) -> Vec<Expense> {
        let first = day_index_of(parse_date(start).unwrap());
        amounts
            .iter()
            .enumerate()
            .map(|(position, amount)| {
                let date = format_date(date_from_day_index(first + position as i64 * step_days));
                self.one(*amount, &date, tag)
            })
            .collect()
    }
}

fn zone() -> &'static LocalZone {
    static ZONE: std::sync::LazyLock<LocalZone> =
        std::sync::LazyLock::new(|| LocalZone::from_offset_minutes(MANILA_MINUTES).unwrap());
    &ZONE
}

fn metrics(records: &[Expense]) -> ExtendedReport {
    extended_metrics(records, &ExtendedOptions::default(), zone())
}

fn metrics_with(records: &[Expense], options: ExtendedOptions) -> ExtendedReport {
    extended_metrics(records, &options, zone())
}

fn close(left: f64, right: f64) -> bool {
    (left - right).abs() < TOLERANCE
}

#[test]
fn returns_empty_reports_for_no_records() {
    let report = metrics(&[]);
    assert!(report.transactions.is_empty());
    assert!(report.year_end.is_none());
    assert!(report.scenarios.categories.is_empty());
    assert!(report.projection.forecast.is_empty());
    assert!(report.insights.is_empty());
}

#[test]
fn excludes_transfer_only_expenses_from_every_metric() {
    let mut fx = Fixtures::new();
    let savings = fx.transfer("Savings");
    let records = [fx.one(100.0, "2026-01-01", &savings), fx.one(100.0, "2026-01-02", &savings)];
    assert!(metrics(&records).transactions.is_empty());
}

#[test]
fn z_score_flags_an_outlier_in_a_category_with_enough_history() {
    let mut fx = Fixtures::new();
    let coffee = fx.tag("Coffee", "Food");
    let records = fx.series("2026-01-01", &[100.0, 100.0, 100.0, 100.0, 100.0, 100.0, 5000.0], &coffee, 1);
    let anomalies = metrics(&records).z_score.anomalies;
    assert_eq!(anomalies.len(), 1);
    let anomaly = &anomalies[0];
    assert_eq!(anomaly.amount, 5000.0);
    assert_eq!(anomaly.category, "Coffee");
    assert!(anomaly.z_score > 2.0);
    assert_eq!(anomaly.badge, AnomalyBadge::Notable);
    assert_eq!(anomaly.median, 100.0);
    assert_eq!(anomaly.multiple_of_median, Some(50.0));
}

#[test]
fn z_score_never_flags_a_category_with_fewer_than_three_transactions() {
    let mut fx = Fixtures::new();
    let rare = fx.tag("Rare", "Misc");
    let records = [fx.one(10.0, "2026-01-01", &rare), fx.one(9000.0, "2026-01-02", &rare)];
    assert!(metrics(&records).z_score.anomalies.is_empty());
}

#[test]
fn rolling_labels_a_return_after_a_30_day_gap_a_fresh_return() {
    let mut fx = Fixtures::new();
    let gym = fx.tag("Gym", "Health");
    let records = [fx.one(100.0, "2026-01-01", &gym), fx.one(100.0, "2026-02-15", &gym)];
    let rolling = metrics(&records).rolling;
    let flagged = rolling.anomalies.iter().find(|anomaly| anomaly.category == "Gym").unwrap();
    assert_eq!(flagged.label, RollingLabel::FreshReturn);
    assert_eq!(flagged.gap_days, Some(45));
    let lane = rolling.reactivations.iter().find(|lane| lane.category == "Gym").unwrap();
    assert_eq!(lane.marks.len(), 1);
}

#[test]
fn rolling_labels_a_3x_jump_over_the_recent_median_a_spike() {
    let mut fx = Fixtures::new();
    let lunch = fx.tag("Lunch", "Food");
    let records = fx.series("2026-01-01", &[100.0, 100.0, 100.0, 100.0, 100.0, 500.0], &lunch, 1);
    let rolling = metrics(&records).rolling;
    let spike = rolling.anomalies.iter().find(|anomaly| anomaly.amount == 500.0).unwrap();
    assert_eq!(spike.label, RollingLabel::Spike);
    assert_eq!(spike.gap_days, Some(1));
}

#[test]
fn impulse_counts_transactions_at_or_below_the_threshold_in_active_categories() {
    let mut fx = Fixtures::new();
    let snacks = fx.tag("Snacks", "Food");
    let records = [
        fx.one(50.0, "2026-01-05", &snacks),
        fx.one(80.0, "2026-01-06", &snacks),
        fx.one(300.0, "2026-01-07", &snacks),
    ];
    let impulse =
        metrics_with(&records, ExtendedOptions { impulse_threshold: Some(200.0), ..ExtendedOptions::default() })
            .impulse;
    assert_eq!(impulse.threshold, 200.0);
    assert_eq!(impulse.count, 2);
    assert_eq!(impulse.total, 130.0);
    assert_eq!(impulse.average, 65.0);
    assert!(close(impulse.rate, 2.0 / 3.0 * 100.0));
}

#[test]
fn impulse_marks_essential_categories_as_not_discretionary_by_default() {
    let mut fx = Fixtures::new();
    let rent = fx.tag("Rent", "Bills");
    let records = fx.series("2026-01-01", &[1000.0, 1000.0, 1000.0], &rent, 1);
    let impulse = metrics(&records).impulse;
    let rent = impulse.available_categories.iter().find(|category| category.category == "Rent").unwrap();
    assert!(!rent.default_included);
}

#[test]
fn momentum_is_neutral_with_no_large_purchases() {
    let mut fx = Fixtures::new();
    let shop = fx.tag("Shopping", "Wants");
    let records = fx.series("2026-01-01", &[100.0; 5], &shop, 1);
    let momentum = metrics(&records).momentum;
    assert!(momentum.events.is_empty());
    assert_eq!(momentum.average_ratio, 1.0);
    assert_eq!(momentum.label, MomentumLabel::Neutral);
}

#[test]
fn momentum_captures_a_large_purchase_and_its_surrounding_weeks() {
    let mut fx = Fixtures::new();
    let shop = fx.tag("Shopping", "Wants");
    let mut records = fx.series("2026-01-01", &[100.0; 7], &shop, 1);
    records.push(fx.one(5000.0, "2026-01-08", &shop));
    records.extend(fx.series("2026-01-09", &[100.0; 7], &shop, 1));
    let momentum = metrics(&records).momentum;
    assert_eq!(momentum.large_threshold, 2000.0);
    assert_eq!(momentum.events.len(), 1);
    let event = &momentum.events[0];
    assert_eq!(event.amount, 5000.0);
    assert_eq!(event.pre_total, 700.0);
    assert_eq!(event.post_total, 700.0);
    assert!(close(event.ratio, 700.0 / ((6400.0 / 15.0) * 7.0)));
}

#[test]
fn projection_forecasts_three_months_from_the_weighted_recent_average() {
    let mut fx = Fixtures::new();
    let shop = fx.tag("Shopping", "Wants");
    let records = [
        fx.one(100.0, "2026-01-15", &shop),
        fx.one(200.0, "2026-02-15", &shop),
        fx.one(300.0, "2026-03-15", &shop),
        fx.one(400.0, "2026-04-15", &shop),
    ];
    let projection = metrics(&records).projection;
    assert_eq!(projection.method, ProjectionMethod::Weighted);
    assert_eq!(projection.forecast.len(), 3);
    let next = projection.next_month.unwrap();
    assert_eq!(next.month, "2026-05");
    assert!(close(next.central, 300.0));
    assert!(close(projection.three_month_average, 300.0));
    assert!(close(projection.direction_pct, 0.0));
}

fn two_year_dataset(fx: &mut Fixtures) -> Vec<Expense> {
    let shop = fx.tag("Shopping", "Wants");
    let mut records = fx.series("2025-01-15", &[1000.0; 12], &shop, 30);
    records.extend(fx.series("2026-01-15", &[1000.0; 6], &shop, 30));
    records
}

#[test]
fn year_end_projects_the_annual_total_and_compares_to_the_prior_year() {
    let mut fx = Fixtures::new();
    let year_end = metrics(&two_year_dataset(&mut fx)).year_end.unwrap();
    assert_eq!(year_end.year, 2026);
    assert_eq!(year_end.ytd, 6000.0);
    assert_eq!(year_end.prior_year_annual, 12000.0);
    assert!(close(year_end.projected_annual, 6000.0 / year_end.as_of_day as f64 * 365.0));
}

fn year_2026() -> ExtendedOptions {
    ExtendedOptions { from: "2026-01-01".into(), to: "2026-12-31".into(), ..ExtendedOptions::default() }
}

#[test]
fn range_scoping_clips_the_range_scoped_metrics_to_the_window() {
    let mut fx = Fixtures::new();
    let report = metrics_with(&two_year_dataset(&mut fx), year_2026());
    assert_eq!(report.transactions.len(), 6);
    assert!(report.projection.actual.iter().all(|month| month.month.starts_with("2026")));
}

#[test]
fn range_scoping_keeps_prior_year_context_for_year_end() {
    let mut fx = Fixtures::new();
    let year_end = metrics_with(&two_year_dataset(&mut fx), year_2026()).year_end.unwrap();
    assert_eq!(year_end.year, 2026);
    assert_eq!(year_end.prior_year_annual, 12000.0);
}

#[test]
fn range_scoping_returns_everything_without_a_window() {
    let mut fx = Fixtures::new();
    assert_eq!(metrics(&two_year_dataset(&mut fx)).transactions.len(), 18);
}

fn shopping() -> Vec<ScenarioCategory> {
    vec![ScenarioCategory {
        category: "Shopping".into(),
        color: "#f00".into(),
        baseline_monthly: 1000.0,
        baseline_annual: 12000.0,
        median_monthly: 800.0,
        prior_annual: 10000.0,
    }]
}

fn rule(rule_type: ScenarioRuleType, value: f64) -> Vec<ScenarioRule> {
    vec![ScenarioRule { category: "Shopping".into(), rule_type, value }]
}

#[test]
fn apply_scenario_halves_annual_spend_with_a_multiplier() {
    let impact = apply_scenario(&shopping(), &rule(ScenarioRuleType::Multiplier, 0.5));
    assert_eq!(impact.scenario_annual, 6000.0);
    assert_eq!(impact.savings, 6000.0);
}

#[test]
fn apply_scenario_caps_annual_spend_at_a_monthly_ceiling() {
    let impact = apply_scenario(&shopping(), &rule(ScenarioRuleType::CapMonthly, 500.0));
    assert_eq!(impact.scenario_annual, 6000.0);
    assert_eq!(impact.savings, 6000.0);
}

#[test]
fn apply_scenario_zeroes_out_a_number_of_months() {
    let impact = apply_scenario(&shopping(), &rule(ScenarioRuleType::ZeroMonths, 3.0));
    assert_eq!(impact.scenario_annual, 9000.0);
    assert_eq!(impact.savings, 3000.0);
}

#[test]
fn apply_scenario_compounds_savings_at_six_percent() {
    let impact = apply_scenario(&shopping(), &rule(ScenarioRuleType::Multiplier, 0.5));
    let year = |wanted: u32| impact.compound.iter().find(|point| point.year == wanted).unwrap().value;
    assert_eq!(year(1), 6000.0);
    assert!(close(year(5), 6000.0 * ((1.06_f64.powi(5) - 1.0) / 0.06)));
}

#[test]
fn apply_scenario_never_reports_negative_savings() {
    let impact = apply_scenario(&shopping(), &rule(ScenarioRuleType::Multiplier, 2.0));
    assert_eq!(impact.savings, 0.0);
    assert_eq!(impact.scenario_annual, 24000.0);
}

#[test]
fn solver_cuts_at_most_half_of_each_category_in_order() {
    let mut categories = shopping();
    categories.push(ScenarioCategory { category: "Fun".into(), baseline_annual: 4000.0, ..shopping()[0].clone() });
    let proposal = solve_for_savings(&categories, 7000.0);
    assert_eq!(proposal.rules.len(), 2);
    assert_eq!(proposal.rules[0].value, 0.5);
    assert_eq!(proposal.rules[1].category, "Fun");
    assert!(close(proposal.rules[1].value, 0.75));
    assert_eq!(proposal.achieved, 7000.0);
    assert!(solve_for_savings(&categories, 0.0).rules.is_empty());
}

#[test]
fn solver_reports_what_it_could_reach_when_the_target_is_too_high() {
    let proposal = solve_for_savings(&shopping(), 10_000.0);
    assert_eq!(proposal.achieved, 6000.0);
}

#[test]
fn goal_timeline_shortens_with_scenario_savings() {
    let timeline = goal_timeline(12_000.0, 1_000.0, 12_000.0).unwrap();
    assert_eq!(timeline.baseline_months, 12.0);
    assert_eq!(timeline.scenario_months, 6.0);
    assert!(goal_timeline(0.0, 1_000.0, 0.0).is_none());
    assert!(goal_timeline(1_000.0, 0.0, 0.0).is_none());
}
