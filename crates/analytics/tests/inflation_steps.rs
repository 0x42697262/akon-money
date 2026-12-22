#![allow(clippy::unwrap_used, clippy::expect_used)]

mod common;

use analytics::inflation::InflationTier;
use analytics::inflation_steps::{lifestyle_inflation_steps, IncomeStep, StepsInflationResult};
use chrono::NaiveDate;
use common::{expenses, numbers_match, zone};

const AS_OF: &str = "2026-11-14";
const INCOME_BEFORE_MINOR: i64 = 4_500_000;
const INCOME_AFTER_MINOR: i64 = 5_200_000;
const BEFORE_MONTHS: i64 = 12;
const AFTER_MONTHS: i64 = 8;
const BEFORE_TOTAL_MINOR: i64 = 60_269_487;
const AFTER_TOTAL_MINOR: i64 = 40_006_547;
const BEFORE_AVG_MINOR: i64 = 5_022_457;
const AFTER_AVG_MINOR: i64 = 5_000_818;

#[test]
fn synthetic_data_compares_the_year_before_the_raise_with_the_months_after() {
    let steps = vec![
        IncomeStep { from: "2026-03".into(), amount_minor: INCOME_AFTER_MINOR },
        IncomeStep { from: "2025-01".into(), amount_minor: INCOME_BEFORE_MINOR },
    ];
    let as_of = NaiveDate::parse_from_str(AS_OF, "%Y-%m-%d").unwrap();
    let StepsInflationResult::Ready(report) = lifestyle_inflation_steps(&expenses(), &steps, as_of, zone()) else {
        panic!("expected a report");
    };
    assert_eq!((report.before_months, report.after_months), (BEFORE_MONTHS as u32, AFTER_MONTHS as u32));
    assert_eq!(report.months.first().unwrap().month, "2025-03");
    assert_eq!(report.months.last().unwrap().month, "2026-10");
    assert_eq!(report.months[report.change_index as usize].month, "2026-03");
    let before: i64 = report.months[..report.change_index as usize].iter().map(|month| month.spent_minor).sum();
    let after: i64 = report.months[report.change_index as usize..].iter().map(|month| month.spent_minor).sum();
    assert_eq!((before, after), (BEFORE_TOTAL_MINOR, AFTER_TOTAL_MINOR));
    assert_eq!((report.before_avg_minor, report.after_avg_minor), (BEFORE_AVG_MINOR, AFTER_AVG_MINOR));
    let spending_multiplier =
        (AFTER_TOTAL_MINOR * BEFORE_MONTHS) as f64 / (BEFORE_TOTAL_MINOR * AFTER_MONTHS) as f64;
    let income_multiplier = INCOME_AFTER_MINOR as f64 / INCOME_BEFORE_MINOR as f64;
    assert!(numbers_match(report.spending_multiplier, spending_multiplier));
    assert!(numbers_match(report.income_multiplier, income_multiplier));
    assert!(numbers_match(report.inflation_ratio, spending_multiplier / income_multiplier));
    assert_eq!(report.tier, InflationTier::HighCreep);
    assert_eq!(report.extra_spending_per_month_minor, AFTER_AVG_MINOR - BEFORE_AVG_MINOR);
    assert_eq!(report.raise_per_month_minor, INCOME_AFTER_MINOR - INCOME_BEFORE_MINOR);
    let share = (AFTER_AVG_MINOR - BEFORE_AVG_MINOR) as f64 / (INCOME_AFTER_MINOR - INCOME_BEFORE_MINOR) as f64;
    assert!(numbers_match(report.share_of_raise.unwrap(), share));
}
