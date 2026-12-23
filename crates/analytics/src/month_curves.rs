use std::collections::HashMap;

use chrono::{Datelike, NaiveDate};

use crate::calendar::{month_from_index, month_index, MONTHS_PER_YEAR};
use crate::constants::{
    NORMAL_HISTORY_MONTHS, NORMAL_MIN_MONTHS, P25, P50, P75, PROJECTION_MAX_PACE, PROJECTION_MIN_PACE,
};
use crate::input::Expense;
use crate::money::{minor_amount, report_exponent, round_minor};
use crate::normalize::{is_spending_expense, LocalZone};
use crate::stats::percentile;

#[derive(Debug, Clone, PartialEq)]
pub struct NormalMonth {
    pub months: u32,
    pub median: Vec<i64>,
    pub low: Vec<i64>,
    pub high: Vec<i64>,
}

#[derive(Debug, Clone, PartialEq)]
pub struct MonthCurve {
    pub month: String,
    pub days_in_month: u32,
    pub elapsed_days: u32,
    pub is_current: bool,
    pub daily: Vec<i64>,
    pub cumulative: Vec<i64>,
    pub total_minor: i64,
    pub normal: Option<NormalMonth>,
    pub last_month: Vec<i64>,
    pub projection: Vec<i64>,
    pub projected_total_minor: Option<i64>,
    pub change_vs_normal: Option<f64>,
    pub per_day_minor: i64,
    pub median_day_minor: i64,
    pub biggest_day_minor: i64,
    pub biggest_day: Option<u32>,
}

struct Spending {
    by_day: HashMap<NaiveDate, i64>,
    first_month: Option<i32>,
}

impl Spending {
    fn of(records: &[Expense], zone: &LocalZone) -> Self {
        let mut by_day = HashMap::new();
        let exponent = report_exponent(records);
        for expense in records.iter().filter(|expense| is_spending_expense(expense)) {
            let Some(date) = zone.local_date(&expense.spent_at) else {
                continue;
            };
            *by_day.entry(date).or_insert(0) += minor_amount(expense, exponent);
        }
        let first_month = by_day.keys().map(|date| month_index_of(*date)).min();
        Self { by_day, first_month }
    }

    fn daily(&self, month: i32, days: u32) -> Vec<i64> {
        (1..=days)
            .map(|dom| {
                first_day(month).with_day(dom).and_then(|date| self.by_day.get(&date)).copied().unwrap_or_default()
            })
            .collect()
    }

    fn cumulative(&self, month: i32) -> Vec<i64> {
        running_total(&self.daily(month, days_in(month)))
    }

    fn has_history(&self, month: i32) -> bool {
        self.first_month.is_some_and(|first| month >= first)
    }
}

fn first_day(month: i32) -> NaiveDate {
    NaiveDate::from_ymd_opt(month.div_euclid(MONTHS_PER_YEAR), (month.rem_euclid(MONTHS_PER_YEAR) + 1) as u32, 1)
        .unwrap_or_default()
}

fn month_index_of(date: NaiveDate) -> i32 {
    date.year() * MONTHS_PER_YEAR + date.month0() as i32
}

fn days_in(month: i32) -> u32 {
    let start = first_day(month);
    let next = first_day(month + 1);
    (next - start).num_days() as u32
}

fn running_total(daily: &[i64]) -> Vec<i64> {
    daily
        .iter()
        .scan(0_i64, |total, amount| {
            *total += amount;
            Some(*total)
        })
        .collect()
}

fn carried(curve: &[i64], days: u32) -> Vec<i64> {
    let last = curve.last().copied().unwrap_or_default();
    (0..days as usize).map(|index| curve.get(index).copied().unwrap_or(last)).collect()
}

fn normal_month(spending: &Spending, month: i32, days: u32) -> Option<NormalMonth> {
    let curves: Vec<Vec<i64>> = (month - NORMAL_HISTORY_MONTHS..month)
        .filter(|prior| spending.has_history(*prior))
        .map(|prior| carried(&spending.cumulative(prior), days))
        .collect();
    if curves.len() < NORMAL_MIN_MONTHS {
        return None;
    }
    let at = |index: usize, rank: f64| {
        let values: Vec<f64> =
            curves.iter().map(|curve| curve.get(index).copied().unwrap_or_default() as f64).collect();
        round_minor(percentile(&values, rank))
    };
    let indexes = 0..days as usize;
    Some(NormalMonth {
        months: curves.len() as u32,
        median: indexes.clone().map(|index| at(index, P50)).collect(),
        low: indexes.clone().map(|index| at(index, P25)).collect(),
        high: indexes.map(|index| at(index, P75)).collect(),
    })
}

fn projection(total: i64, elapsed: u32, days: u32, normal: Option<&NormalMonth>) -> Vec<i64> {
    match normal {
        Some(normal) => {
            let median_at = |dom: u32| {
                (dom as usize).checked_sub(1).and_then(|index| normal.median.get(index)).copied().unwrap_or_default()
            };
            let base = median_at(elapsed);
            let pace = if base > 0 {
                (total as f64 / base as f64).clamp(PROJECTION_MIN_PACE, PROJECTION_MAX_PACE)
            } else {
                1.0
            };
            (elapsed..=days).map(|dom| total + round_minor(pace * (median_at(dom) - base) as f64)).collect()
        }
        None => {
            let rate = total as f64 / f64::from(elapsed);
            (elapsed..=days).map(|dom| total + round_minor(rate * f64::from(dom - elapsed))).collect()
        }
    }
}

fn curve_of(spending: &Spending, month: i32, as_of: NaiveDate) -> MonthCurve {
    let days = days_in(month);
    let is_current = month == month_index_of(as_of);
    let elapsed = if is_current { as_of.day() } else { days };
    let daily = spending.daily(month, elapsed);
    let cumulative = running_total(&daily);
    let total_minor = cumulative.last().copied().unwrap_or_default();
    let normal = normal_month(spending, month, days);
    let last_month =
        if spending.has_history(month - 1) { carried(&spending.cumulative(month - 1), days) } else { Vec::new() };
    let projection = if is_current { projection(total_minor, elapsed, days, normal.as_ref()) } else { Vec::new() };
    let projected_total_minor = projection.last().copied();
    let compared = projected_total_minor.unwrap_or(total_minor);
    let change_vs_normal = normal
        .as_ref()
        .and_then(|normal| normal.median.last().copied())
        .filter(|base| *base > 0)
        .map(|base| (compared - base) as f64 / base as f64);
    let values: Vec<f64> = daily.iter().map(|amount| *amount as f64).collect();
    let biggest = daily
        .iter()
        .enumerate()
        .filter(|(_, amount)| **amount > 0)
        .max_by(|left, right| left.1.cmp(right.1).then(right.0.cmp(&left.0)));
    MonthCurve {
        month: month_from_index(month),
        days_in_month: days,
        elapsed_days: elapsed,
        is_current,
        per_day_minor: round_minor(total_minor as f64 / f64::from(elapsed)),
        median_day_minor: round_minor(percentile(&values, P50)),
        biggest_day_minor: biggest.map(|(_, amount)| *amount).unwrap_or_default(),
        biggest_day: biggest.map(|(index, _)| index as u32 + 1),
        daily,
        cumulative,
        total_minor,
        normal,
        last_month,
        projection,
        projected_total_minor,
        change_vs_normal,
    }
}

pub fn month_curves(
    records: &[Expense],
    first_month: &str,
    last_month: &str,
    as_of: NaiveDate,
    zone: &LocalZone,
) -> Vec<MonthCurve> {
    let spending = Spending::of(records, zone);
    let last = month_index(last_month).min(month_index_of(as_of));
    (month_index(first_month)..=last).map(|month| curve_of(&spending, month, as_of)).collect()
}

#[cfg(test)]
mod tests {
    use chrono::NaiveDate;

    use crate::input::{Expense, TagRef};
    use crate::month_curves::{month_curves, MonthCurve};
    use crate::normalize::LocalZone;

    const MANILA_MINUTES: i32 = 480;

    fn manila() -> &'static LocalZone {
        static ZONE: std::sync::LazyLock<LocalZone> =
            std::sync::LazyLock::new(|| LocalZone::from_offset_minutes(MANILA_MINUTES).unwrap());
        &ZONE
    }

    fn day(text: &str) -> NaiveDate {
        NaiveDate::parse_from_str(text, "%Y-%m-%d").unwrap()
    }

    fn spend(id: i64, date: &str, minor: u64, transfer: bool) -> Expense {
        Expense {
            id,
            amount_minor: minor * 2,
            currency_exponent: 2,
            spent_at: format!("{date}T12:00:00+08:00"),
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

    fn one(records: &[Expense], month: &str, as_of: &str) -> MonthCurve {
        month_curves(records, month, month, day(as_of), manila()).into_iter().next().expect("a curve")
    }

    fn steady_months(months: &[(&str, u64)]) -> Vec<Expense> {
        months
            .iter()
            .enumerate()
            .flat_map(|(index, (month, per_day))| {
                (1..=28)
                    .map(move |dom| spend((index * 100 + dom) as i64, &format!("{month}-{dom:02}"), *per_day, false))
            })
            .collect()
    }

    #[test]
    fn cumulative_runs_by_day_of_month_with_zero_days() {
        let records = vec![
            spend(1, "2026-04-01", 100, false),
            spend(2, "2026-04-03", 250, false),
            spend(3, "2026-04-03", 50, false),
            spend(4, "2026-04-30", 1_000, false),
        ];
        let curve = one(&records, "2026-04", "2026-07-10");
        assert_eq!(curve.month, "2026-04");
        assert_eq!((curve.days_in_month, curve.elapsed_days, curve.is_current), (30, 30, false));
        assert_eq!(&curve.daily[..4], &[100, 0, 300, 0]);
        assert_eq!(&curve.cumulative[..4], &[100, 100, 400, 400]);
        assert_eq!(curve.cumulative.len(), 30);
        assert_eq!(curve.total_minor, 1_400);
        assert!(curve.projection.is_empty());
        assert_eq!(curve.projected_total_minor, None);
    }

    #[test]
    fn transfers_are_excluded_and_main_amounts_are_used() {
        let records = vec![spend(1, "2026-04-02", 300, false), spend(2, "2026-04-02", 9_000, true)];
        let curve = one(&records, "2026-04", "2026-07-10");
        assert_eq!(curve.daily[1], 300);
        assert_eq!(curve.total_minor, 300);
    }

    #[test]
    fn day_edges_follow_the_local_zone() {
        let mut records = vec![spend(1, "2026-04-02", 300, false)];
        records.push(Expense { spent_at: "2026-04-30T17:00:00.000Z".into(), ..spend(2, "2026-04-02", 700, false) });
        let april = one(&records, "2026-04", "2026-07-10");
        let may = one(&records, "2026-05", "2026-07-10");
        assert_eq!(april.total_minor, 300);
        assert_eq!(may.daily[0], 700);
    }

    #[test]
    fn stats_count_zero_days_in_the_median() {
        let records = vec![
            spend(1, "2026-02-01", 100, false),
            spend(2, "2026-02-02", 300, false),
            spend(3, "2026-02-03", 2_000, false),
        ];
        let curve = one(&records, "2026-02", "2026-07-10");
        assert_eq!(curve.days_in_month, 28);
        assert_eq!(curve.per_day_minor, 86);
        assert_eq!(curve.median_day_minor, 0);
        assert_eq!((curve.biggest_day_minor, curve.biggest_day), (2_000, Some(3)));
    }

    #[test]
    fn an_empty_month_has_no_biggest_day() {
        let records = vec![spend(1, "2026-02-01", 100, false)];
        let curve = one(&records, "2026-03", "2026-07-10");
        assert_eq!(curve.total_minor, 0);
        assert_eq!((curve.biggest_day_minor, curve.biggest_day), (0, None));
        assert_eq!(curve.per_day_minor, 0);
    }

    #[test]
    fn the_current_month_stops_at_as_of() {
        let records = vec![spend(1, "2026-07-03", 500, false), spend(2, "2026-07-20", 9_000, false)];
        let curve = one(&records, "2026-07", "2026-07-10");
        assert!(curve.is_current);
        assert_eq!((curve.days_in_month, curve.elapsed_days), (31, 10));
        assert_eq!(curve.cumulative.len(), 10);
        assert_eq!(curve.total_minor, 500);
        assert_eq!(curve.per_day_minor, 50);
    }

    #[test]
    fn months_after_as_of_are_not_returned() {
        let records = vec![spend(1, "2026-06-03", 500, false)];
        let curves = month_curves(&records, "2026-06", "2026-09", day("2026-07-10"), manila());
        let months: Vec<&str> = curves.iter().map(|curve| curve.month.as_str()).collect();
        assert_eq!(months, ["2026-06", "2026-07"]);
    }

    #[test]
    fn fewer_than_three_prior_months_have_no_normal() {
        let records = steady_months(&[("2026-04", 100), ("2026-05", 100), ("2026-06", 100)]);
        let june = one(&records, "2026-06", "2026-07-10");
        assert_eq!(june.normal, None);
        assert_eq!(june.change_vs_normal, None);
        let july = one(&records, "2026-07", "2026-07-10");
        assert_eq!(july.normal.as_ref().map(|normal| normal.months), Some(3));
    }

    #[test]
    fn prior_months_before_the_first_spending_do_not_count() {
        let mut records = steady_months(&[("2026-05", 100), ("2026-06", 100)]);
        records.push(spend(999, "2026-07-01", 100, false));
        assert_eq!(one(&records, "2026-08", "2026-08-10").normal.map(|normal| normal.months), Some(3));
        assert_eq!(one(&records, "2026-07", "2026-08-10").normal, None);
    }

    #[test]
    fn normal_is_the_median_and_quartiles_of_prior_cumulative_curves() {
        let records =
            steady_months(&[("2026-01", 100), ("2026-02", 200), ("2026-03", 300), ("2026-04", 400), ("2026-05", 500)]);
        let june = one(&records, "2026-06", "2026-07-10");
        let normal = june.normal.expect("normal");
        assert_eq!(normal.months, 5);
        assert_eq!(normal.median.len(), 30);
        assert_eq!((normal.low[0], normal.median[0], normal.high[0]), (200, 300, 400));
        assert_eq!((normal.low[9], normal.median[9], normal.high[9]), (2_000, 3_000, 4_000));
    }

    #[test]
    fn shorter_prior_months_carry_their_final_total() {
        let records = vec![
            spend(1, "2026-02-28", 1_000, false),
            spend(2, "2026-03-31", 1_000, false),
            spend(3, "2026-04-30", 1_000, false),
            spend(4, "2026-01-31", 1_000, false),
        ];
        let may = one(&records, "2026-05", "2026-07-10");
        let normal = may.normal.expect("normal");
        assert_eq!(normal.months, 4);
        assert_eq!(normal.median.len(), 31);
        assert_eq!(normal.median[27], 0);
        assert_eq!((normal.low[29], normal.median[29], normal.high[29]), (0, 500, 1_000));
        assert_eq!(normal.median[30], 1_000);
        assert_eq!(normal.low[30], 1_000);
    }

    #[test]
    fn only_the_last_twelve_months_form_the_normal() {
        let mut months: Vec<(String, u64)> = (1..=6).map(|month| (format!("2025-{month:02}"), 9_000)).collect();
        months.extend((7..=12).map(|month| (format!("2025-{month:02}"), 100)));
        months.extend((1..=6).map(|month| (format!("2026-{month:02}"), 100)));
        let borrowed: Vec<(&str, u64)> = months.iter().map(|(month, per_day)| (month.as_str(), *per_day)).collect();
        let records = steady_months(&borrowed);
        let normal = one(&records, "2026-07", "2026-07-10").normal.expect("normal");
        assert_eq!(normal.months, 12);
        assert_eq!(normal.high[0], 100);
    }

    #[test]
    fn last_month_is_carried_to_this_months_length() {
        let records = vec![spend(1, "2026-02-01", 100, false), spend(2, "2026-02-28", 400, false)];
        let march = one(&records, "2026-03", "2026-07-10");
        assert_eq!(march.last_month.len(), 31);
        assert_eq!(march.last_month[0], 100);
        assert_eq!(march.last_month[27], 500);
        assert_eq!(march.last_month[30], 500);
        let february = one(&records, "2026-02", "2026-07-10");
        assert!(february.last_month.is_empty());
    }

    #[test]
    fn change_vs_normal_compares_the_month_total_with_the_normal_final_median() {
        let mut records = steady_months(&[("2026-01", 100), ("2026-02", 100), ("2026-03", 100)]);
        records.extend(steady_months(&[("2026-04", 118)]));
        let april = one(&records, "2026-04", "2026-07-10");
        let change = april.change_vs_normal.expect("change");
        assert!((change - 0.18).abs() < 1e-9);
    }

    #[test]
    fn projection_scales_the_normal_remaining_days_by_this_months_pace() {
        let mut records = steady_months(&[("2026-03", 100), ("2026-04", 100), ("2026-05", 100)]);
        records.extend((1..=10).map(|dom| spend(500 + dom, &format!("2026-06-{dom:02}"), 150, false)));
        let june = one(&records, "2026-06", "2026-06-10");
        assert_eq!(june.total_minor, 1_500);
        assert_eq!(june.projection.len(), 21);
        assert_eq!(june.projection[0], 1_500);
        assert_eq!(june.projection[1], 1_650);
        assert_eq!(june.projected_total_minor, Some(1_500 + 150 * 18));
        let change = june.change_vs_normal.expect("change");
        assert!((change - (4_200.0 - 2_800.0) / 2_800.0).abs() < 1e-9);
    }

    #[test]
    fn projection_pace_is_clamped() {
        let mut records = steady_months(&[("2026-03", 100), ("2026-04", 100), ("2026-05", 100)]);
        records.push(spend(900, "2026-06-01", 100_000, false));
        let june = one(&records, "2026-06", "2026-06-01");
        assert_eq!(june.projected_total_minor, Some(100_000 + 2 * 100 * 27));
        let mut quiet = steady_months(&[("2026-03", 100), ("2026-04", 100), ("2026-05", 100)]);
        quiet.push(spend(901, "2026-06-01", 10, false));
        let june = one(&quiet, "2026-06", "2026-06-01");
        assert_eq!(june.projected_total_minor, Some(10 + 50 * 27));
    }

    #[test]
    fn projection_without_a_normal_uses_the_run_rate() {
        let records = vec![spend(1, "2026-06-02", 1_000, false)];
        let june = one(&records, "2026-06", "2026-06-10");
        assert_eq!(june.normal, None);
        assert_eq!(june.projected_total_minor, Some(3_000));
        assert_eq!(june.projection.len(), 21);
        assert_eq!(june.projection[10], 2_000);
        assert_eq!(june.change_vs_normal, None);
    }

    #[test]
    fn no_spending_at_all_returns_empty_curves_without_a_normal() {
        let curves = month_curves(&[], "2026-06", "2026-07", day("2026-07-10"), manila());
        assert_eq!(curves.len(), 2);
        assert!(curves.iter().all(|curve| curve.total_minor == 0 && curve.normal.is_none()));
    }
}
