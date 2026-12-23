use std::collections::HashMap;

use chrono::NaiveDate;

use crate::calendar::{format_date, month_from_index, month_index, month_of, MONTHS_PER_YEAR};
use crate::constants::{INFLATION_BEFORE_CAP_MONTHS, INFLATION_MIN_SIDE_MONTHS};
use crate::inflation::{tier_for, InflationTier};
use crate::input::Expense;
use crate::money::{minor_amount, report_exponent, round_minor};
use crate::normalize::{is_spending_expense, LocalZone};

const MONTH_FORMAT_LENGTH: usize = 7;
const MONTH_SEPARATOR_AT: usize = 4;

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct IncomeStep {
    pub from: String,
    pub amount_minor: i64,
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct MonthSpending {
    pub month: String,
    pub spent_minor: i64,
}

#[derive(Debug, Clone, PartialEq)]
pub struct StepsInflation {
    pub change_month: String,
    pub before_months: u32,
    pub after_months: u32,
    pub before_avg_minor: i64,
    pub after_avg_minor: i64,
    pub income_before_minor: i64,
    pub income_after_minor: i64,
    pub spending_multiplier: f64,
    pub income_multiplier: f64,
    pub inflation_ratio: f64,
    pub tier: InflationTier,
    pub extra_spending_per_month_minor: i64,
    pub raise_per_month_minor: i64,
    pub share_of_raise: Option<f64>,
    pub months: Vec<MonthSpending>,
    pub change_index: u32,
}

#[derive(Debug, Clone, PartialEq)]
pub enum StepsInflationResult {
    NeedsIncome,
    NotEnoughData { change_month: String, before_months: u32, after_months: u32, months_missing: u32 },
    Ready(StepsInflation),
}

pub fn is_month_key(key: &str) -> bool {
    let bytes = key.as_bytes();
    if bytes.len() != MONTH_FORMAT_LENGTH || bytes.get(MONTH_SEPARATOR_AT) != Some(&b'-') {
        return false;
    }
    let digits = bytes.iter().enumerate().all(|(index, byte)| index == MONTH_SEPARATOR_AT || byte.is_ascii_digit());
    let month: i32 = key.get(MONTH_SEPARATOR_AT + 1..).unwrap_or_default().parse().unwrap_or_default();
    digits && (1..=MONTHS_PER_YEAR).contains(&month)
}

fn ordered_steps(steps: &[IncomeStep]) -> Vec<&IncomeStep> {
    let mut by_month: Vec<&IncomeStep> = Vec::new();
    for step in steps.iter().filter(|step| step.amount_minor > 0 && is_month_key(&step.from)) {
        by_month.retain(|kept| kept.from != step.from);
        by_month.push(step);
    }
    by_month.sort_by_key(|step| month_index(&step.from));
    by_month
}

fn monthly_spending(records: &[Expense], zone: &LocalZone) -> HashMap<i32, i64> {
    let mut totals = HashMap::new();
    let exponent = report_exponent(records);
    for expense in records.iter().filter(|expense| is_spending_expense(expense)) {
        let Some(date) = zone.local_date(&expense.spent_at) else {
            continue;
        };
        let minor = minor_amount(expense, exponent);
        *totals.entry(month_index(month_of(&format_date(date)))).or_insert(0) += minor;
    }
    totals
}

fn window_total(totals: &HashMap<i32, i64>, first: i32, last: i32) -> i64 {
    (first..=last).map(|month| totals.get(&month).copied().unwrap_or_default()).sum()
}

fn rounded_average(total: i64, months: i32) -> i64 {
    round_minor(total as f64 / f64::from(months))
}

fn missing(months: i32) -> i32 {
    (INFLATION_MIN_SIDE_MONTHS - months).max(0)
}

pub fn lifestyle_inflation_steps(
    records: &[Expense],
    steps: &[IncomeStep],
    as_of: NaiveDate,
    zone: &LocalZone,
) -> StepsInflationResult {
    let ordered = ordered_steps(steps);
    let [.., previous, change] = ordered.as_slice() else {
        return StepsInflationResult::NeedsIncome;
    };
    let totals = monthly_spending(records, zone);
    let change_at = month_index(&change.from);
    let first_spending = totals.keys().min().copied().unwrap_or(change_at);
    let before_from = month_index(&previous.from).max(change_at - INFLATION_BEFORE_CAP_MONTHS).max(first_spending);
    let after_to = month_index(month_of(&format_date(as_of))) - 1;
    let before_months = (change_at - before_from).max(0);
    let after_months = (after_to - change_at + 1).max(0);
    let before_total = window_total(&totals, before_from, change_at - 1);
    let before_missing = if before_total > 0 { missing(before_months) } else { INFLATION_MIN_SIDE_MONTHS };
    let months_missing = before_missing + missing(after_months);
    if months_missing > 0 {
        return StepsInflationResult::NotEnoughData {
            change_month: change.from.clone(),
            before_months: before_months as u32,
            after_months: after_months as u32,
            months_missing: months_missing as u32,
        };
    }
    let after_total = window_total(&totals, change_at, after_to);
    let before_avg_minor = rounded_average(before_total, before_months);
    let after_avg_minor = rounded_average(after_total, after_months);
    let spending_multiplier =
        (after_total as f64 * f64::from(before_months)) / (before_total as f64 * f64::from(after_months));
    let income_multiplier = change.amount_minor as f64 / previous.amount_minor as f64;
    let inflation_ratio = spending_multiplier / income_multiplier;
    let extra_spending_per_month_minor = after_avg_minor - before_avg_minor;
    let raise_per_month_minor = change.amount_minor - previous.amount_minor;
    let share_of_raise =
        (raise_per_month_minor > 0).then(|| extra_spending_per_month_minor as f64 / raise_per_month_minor as f64);
    let months = (before_from..=after_to)
        .map(|month| MonthSpending {
            month: month_from_index(month),
            spent_minor: totals.get(&month).copied().unwrap_or_default(),
        })
        .collect();
    StepsInflationResult::Ready(StepsInflation {
        change_month: change.from.clone(),
        before_months: before_months as u32,
        after_months: after_months as u32,
        before_avg_minor,
        after_avg_minor,
        income_before_minor: previous.amount_minor,
        income_after_minor: change.amount_minor,
        spending_multiplier,
        income_multiplier,
        inflation_ratio,
        tier: tier_for(inflation_ratio),
        extra_spending_per_month_minor,
        raise_per_month_minor,
        share_of_raise,
        months,
        change_index: (change_at - before_from) as u32,
    })
}

#[cfg(test)]
mod tests {
    use chrono::NaiveDate;

    use crate::inflation::InflationTier;
    use crate::inflation_steps::{lifestyle_inflation_steps, IncomeStep, StepsInflation, StepsInflationResult};
    use crate::input::{Expense, TagRef};
    use crate::normalize::LocalZone;

    const MANILA_MINUTES: i32 = 480;
    const INCOME_BEFORE: i64 = 4_000_000;
    const INCOME_AFTER: i64 = 5_200_000;

    fn manila() -> &'static LocalZone {
        static ZONE: std::sync::LazyLock<LocalZone> =
            std::sync::LazyLock::new(|| LocalZone::from_offset_minutes(MANILA_MINUTES).unwrap());
        &ZONE
    }

    fn day(text: &str) -> NaiveDate {
        NaiveDate::parse_from_str(text, "%Y-%m-%d").unwrap()
    }

    fn step(from: &str, amount_minor: i64) -> IncomeStep {
        IncomeStep { from: from.into(), amount_minor }
    }

    fn spend(id: i64, spent_at: &str, minor: u64, transfer: bool) -> Expense {
        Expense {
            id,
            amount_minor: minor,
            currency_exponent: 2,
            spent_at: spent_at.into(),
            tags: vec![TagRef {
                id: 0,
                name: "Food".into(),
                color: String::new(),
                category: "Food".into(),
                is_transfer: transfer,
            }],
            main_amount_minor: Some(minor),
            main_currency_exponent: Some(2),
        }
    }

    fn monthly(months: &[(&str, u64)]) -> Vec<Expense> {
        months
            .iter()
            .enumerate()
            .map(|(index, (month, minor))| spend(index as i64, &format!("{month}-15T12:00:00+08:00"), *minor, false))
            .collect()
    }

    fn raise() -> Vec<IncomeStep> {
        vec![step("2025-01", INCOME_BEFORE), step("2026-03", INCOME_AFTER)]
    }

    fn ready(result: StepsInflationResult) -> StepsInflation {
        match result {
            StepsInflationResult::Ready(report) => report,
            other => panic!("expected a report, got {other:?}"),
        }
    }

    fn months_of(report: &StepsInflation) -> Vec<(&str, i64)> {
        report.months.iter().map(|month| (month.month.as_str(), month.spent_minor)).collect()
    }

    #[test]
    fn fewer_than_two_steps_needs_income() {
        let records = monthly(&[("2026-01", 100), ("2026-02", 100)]);
        assert_eq!(
            lifestyle_inflation_steps(&records, &[], day("2026-07-10"), manila()),
            StepsInflationResult::NeedsIncome
        );
        assert_eq!(
            lifestyle_inflation_steps(&records, &[step("2026-01", INCOME_BEFORE)], day("2026-07-10"), manila()),
            StepsInflationResult::NeedsIncome
        );
    }

    #[test]
    fn malformed_or_empty_steps_are_ignored() {
        let records = monthly(&[("2026-01", 100), ("2026-02", 100)]);
        let steps = vec![
            step("2026-13", INCOME_AFTER),
            step("2026-1", INCOME_AFTER),
            step("2026-02", 0),
            step("2025-01", INCOME_BEFORE),
        ];
        assert_eq!(
            lifestyle_inflation_steps(&records, &steps, day("2026-07-10"), manila()),
            StepsInflationResult::NeedsIncome
        );
    }

    #[test]
    fn windows_meet_at_the_change_month_and_skip_the_current_month() {
        let records = monthly(&[
            ("2025-12", 100_000),
            ("2026-01", 200_000),
            ("2026-02", 300_000),
            ("2026-03", 400_000),
            ("2026-04", 500_000),
            ("2026-05", 900_000),
        ]);
        let report = ready(lifestyle_inflation_steps(&records, &raise(), day("2026-05-20"), manila()));
        assert_eq!(report.change_month, "2026-03");
        assert_eq!((report.before_months, report.after_months), (3, 2));
        assert_eq!(report.change_index, 3);
        assert_eq!(
            months_of(&report),
            vec![
                ("2025-12", 100_000),
                ("2026-01", 200_000),
                ("2026-02", 300_000),
                ("2026-03", 400_000),
                ("2026-04", 500_000)
            ]
        );
        assert_eq!((report.before_avg_minor, report.after_avg_minor), (200_000, 450_000));
    }

    #[test]
    fn month_edges_follow_the_local_zone() {
        let mut records =
            monthly(&[("2026-01", 100_000), ("2026-02", 100_000), ("2026-03", 100_000), ("2026-04", 100_000)]);
        records.push(spend(10, "2026-02-28T17:00:00.000Z", 60_000, false));
        let report = ready(lifestyle_inflation_steps(&records, &raise(), day("2026-05-02"), manila()));
        assert_eq!(months_of(&report)[2], ("2026-03", 160_000));
        assert_eq!(report.before_avg_minor, 100_000);
    }

    #[test]
    fn before_window_is_capped_at_twelve_months() {
        let months: Vec<(String, u64)> = (1..=12)
            .map(|month| (format!("2024-{month:02}"), 900_000))
            .chain((1..=12).map(|month| (format!("2025-{month:02}"), 100_000)))
            .chain((1..=4).map(|month| (format!("2026-{month:02}"), 100_000)))
            .collect();
        let borrowed: Vec<(&str, u64)> = months.iter().map(|(month, minor)| (month.as_str(), *minor)).collect();
        let steps = vec![step("2023-06", INCOME_BEFORE), step("2026-01", INCOME_AFTER)];
        let report = ready(lifestyle_inflation_steps(&monthly(&borrowed), &steps, day("2026-04-03"), manila()));
        assert_eq!(report.before_months, 12);
        assert_eq!(report.months.first().unwrap().month, "2025-01");
        assert_eq!(report.before_avg_minor, 100_000);
    }

    #[test]
    fn before_window_starts_at_the_previous_step() {
        let records =
            monthly(&[("2025-10", 900_000), ("2025-11", 100_000), ("2025-12", 100_000), ("2026-01", 100_000)]);
        let steps = vec![step("2025-11", INCOME_BEFORE), step("2026-01", INCOME_AFTER)];
        let report = ready(lifestyle_inflation_steps(&records, &steps, day("2026-03-01"), manila()));
        assert_eq!(report.before_months, 2);
        assert_eq!(report.months.first().unwrap().month, "2025-11");
    }

    #[test]
    fn before_window_does_not_start_before_the_first_spending_month() {
        let records =
            monthly(&[("2025-11", 100_000), ("2025-12", 300_000), ("2026-01", 200_000), ("2026-02", 200_000)]);
        let report = ready(lifestyle_inflation_steps(
            &records,
            &[step("2020-01", INCOME_BEFORE), step("2026-01", INCOME_AFTER)],
            day("2026-03-05"),
            manila(),
        ));
        assert_eq!(report.before_months, 2);
        assert_eq!(report.before_avg_minor, 200_000);
    }

    #[test]
    fn latest_change_is_the_last_step_against_its_predecessor() {
        let records =
            monthly(&[("2025-10", 100_000), ("2025-11", 100_000), ("2025-12", 200_000), ("2026-01", 200_000)]);
        let steps = vec![step("2025-12", 6_000_000), step("2024-01", INCOME_BEFORE), step("2025-06", INCOME_AFTER)];
        let report = ready(lifestyle_inflation_steps(&records, &steps, day("2026-02-01"), manila()));
        assert_eq!(report.change_month, "2025-12");
        assert_eq!((report.income_before_minor, report.income_after_minor), (INCOME_AFTER, 6_000_000));
        assert_eq!(report.raise_per_month_minor, 800_000);
    }

    #[test]
    fn transfers_are_not_spending() {
        let mut records =
            monthly(&[("2026-01", 100_000), ("2026-02", 100_000), ("2026-03", 100_000), ("2026-04", 100_000)]);
        records.push(spend(10, "2026-03-20T12:00:00+08:00", 5_000_000, true));
        let report = ready(lifestyle_inflation_steps(&records, &raise(), day("2026-05-02"), manila()));
        assert_eq!(report.after_avg_minor, 100_000);
        assert_eq!(report.spending_multiplier, 1.0);
    }

    #[test]
    fn months_without_spending_count_as_zero() {
        let records = monthly(&[("2026-01", 100_000), ("2026-02", 100_000), ("2026-03", 300_000)]);
        let report = ready(lifestyle_inflation_steps(&records, &raise(), day("2026-06-10"), manila()));
        assert_eq!(report.after_months, 3);
        assert_eq!(report.after_avg_minor, 100_000);
        assert_eq!(months_of(&report)[3..], [("2026-04", 0), ("2026-05", 0)]);
    }

    #[test]
    fn short_windows_report_the_missing_months() {
        let records = monthly(&[("2026-02", 100_000), ("2026-03", 100_000)]);
        assert_eq!(
            lifestyle_inflation_steps(&records, &raise(), day("2026-04-10"), manila()),
            StepsInflationResult::NotEnoughData {
                change_month: "2026-03".into(),
                before_months: 1,
                after_months: 1,
                months_missing: 2,
            }
        );
        assert_eq!(
            lifestyle_inflation_steps(&records, &raise(), day("2026-02-10"), manila()),
            StepsInflationResult::NotEnoughData {
                change_month: "2026-03".into(),
                before_months: 1,
                after_months: 0,
                months_missing: 3,
            }
        );
    }

    #[test]
    fn spending_ratios_and_share_of_the_raise() {
        let records =
            monthly(&[("2026-01", 1_000_000), ("2026-02", 1_000_000), ("2026-03", 1_504_000), ("2026-04", 1_500_000)]);
        let report = ready(lifestyle_inflation_steps(&records, &raise(), day("2026-05-02"), manila()));
        assert_eq!((report.before_avg_minor, report.after_avg_minor), (1_000_000, 1_502_000));
        assert_eq!(report.extra_spending_per_month_minor, 502_000);
        assert_eq!(report.raise_per_month_minor, 1_200_000);
        assert!((report.spending_multiplier - 1.502).abs() < 1e-12);
        assert!((report.income_multiplier - 1.3).abs() < 1e-12);
        assert!((report.inflation_ratio - 1.502 / 1.3).abs() < 1e-12);
        assert_eq!(report.tier, InflationTier::Overshoot);
        assert!((report.share_of_raise.unwrap() - 502_000.0 / 1_200_000.0).abs() < 1e-12);
    }

    #[test]
    fn share_of_the_raise_is_not_clamped() {
        let records =
            monthly(&[("2026-01", 1_000_000), ("2026-02", 1_000_000), ("2026-03", 2_500_000), ("2026-04", 2_500_000)]);
        let report = ready(lifestyle_inflation_steps(&records, &raise(), day("2026-05-02"), manila()));
        assert!((report.share_of_raise.unwrap() - 1.25).abs() < 1e-12);
        let cheaper =
            monthly(&[("2026-01", 1_000_000), ("2026-02", 1_000_000), ("2026-03", 400_000), ("2026-04", 400_000)]);
        let report = ready(lifestyle_inflation_steps(&cheaper, &raise(), day("2026-05-02"), manila()));
        assert!((report.share_of_raise.unwrap() + 0.5).abs() < 1e-12);
        assert_eq!(report.tier, InflationTier::Excellent);
    }

    #[test]
    fn a_pay_cut_has_no_share_of_the_raise() {
        let records =
            monthly(&[("2026-01", 1_000_000), ("2026-02", 1_000_000), ("2026-03", 1_050_000), ("2026-04", 1_050_000)]);
        let steps = vec![step("2025-01", 5_000_000), step("2026-03", 4_500_000)];
        let report = ready(lifestyle_inflation_steps(&records, &steps, day("2026-05-02"), manila()));
        assert_eq!(report.raise_per_month_minor, -500_000);
        assert_eq!(report.share_of_raise, None);
        assert!((report.income_multiplier - 0.9).abs() < 1e-12);
        assert!((report.spending_multiplier - 1.05).abs() < 1e-12);
    }

    #[test]
    fn tier_uses_the_ratio_thresholds() {
        let tier_at = |after: u64| {
            let records =
                monthly(&[("2026-01", 1_000_000), ("2026-02", 1_000_000), ("2026-03", after), ("2026-04", after)]);
            let steps = vec![step("2025-01", 1_000_000), step("2026-03", 2_000_000)];
            ready(lifestyle_inflation_steps(&records, &steps, day("2026-05-02"), manila())).tier
        };
        assert_eq!(tier_at(600_000), InflationTier::Excellent);
        assert_eq!(tier_at(800_000), InflationTier::Good);
        assert_eq!(tier_at(1_400_000), InflationTier::Moderate);
        assert_eq!(tier_at(2_000_000), InflationTier::HighCreep);
        assert_eq!(tier_at(2_100_000), InflationTier::Overshoot);
    }
}
