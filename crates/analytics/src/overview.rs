use std::collections::HashSet;

use chrono::{Datelike, Months, NaiveDate};
use serde::Serialize;

use crate::calendar::{format_date, month_end_day, month_of};
use crate::constants::{
    BASELINE_MONTHS, HIGHLIGHT_MIN_CHANGE_PCT, HIGHLIGHT_MIN_PERIOD_TOTAL, MAX_HIGHLIGHTS, PERCENT, UNCATEGORIZED,
};
use crate::input::Expense;
use crate::money::{minor_amount, minor_scale, report_exponent, round_minor, total_minor};
use crate::normalize::{is_spending_expense, LocalZone};
use crate::ordered::OrderedMap;

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub struct Period {
    pub from: NaiveDate,
    pub to: NaiveDate,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum GroupBy {
    Category,
    Tag,
}

#[derive(Debug, Clone, PartialEq, Serialize)]
pub struct CategoryComparison {
    pub name: String,
    pub color: String,
    pub total: i64,
    pub share_pct: f64,
    pub baseline: Option<i64>,
    pub change_pct: Option<f64>,
}

#[derive(Debug, Clone, PartialEq, Serialize)]
#[serde(tag = "kind", rename_all = "snake_case")]
pub enum Highlight {
    CategoryAbove { name: String, change_pct: f64, total: i64 },
    CategoryBelow { name: String, change_pct: f64, total: i64 },
    NewCategory { name: String, total: i64 },
    BiggestDay { date: String, total: i64, count: usize },
}

#[derive(Debug, Clone, PartialEq, Serialize)]
pub struct Overview {
    pub from: String,
    pub to: String,
    pub days: i64,
    pub total: i64,
    pub per_day: i64,
    pub count: usize,
    pub categories: Vec<CategoryComparison>,
    pub highlights: Vec<Highlight>,
}

#[derive(Debug, Clone, PartialEq, Serialize)]
pub struct MonthPace {
    pub month: String,
    pub day_of_month: u32,
    pub days_in_month: u32,
    pub spent: i64,
    pub previous_same_day: Option<i64>,
    pub previous_total: Option<i64>,
    pub change_vs_previous: Option<i64>,
    pub change_vs_previous_pct: Option<f64>,
    pub projected_total: i64,
}

struct Spend {
    date: NaiveDate,
    amount: i64,
    categories: Vec<(String, String)>,
}

fn spending(records: &[Expense], group_by: GroupBy, zone: &LocalZone) -> Vec<Spend> {
    let exponent = report_exponent(records);
    records
        .iter()
        .filter(|expense| is_spending_expense(expense))
        .filter_map(|expense| {
            let date = zone.local_date(&expense.spent_at)?;
            let mut seen = HashSet::new();
            let mut categories = Vec::new();
            for tag in &expense.tags {
                let label = match group_by {
                    GroupBy::Category => &tag.category,
                    GroupBy::Tag => &tag.name,
                };
                let name = match label.trim() {
                    "" => UNCATEGORIZED.to_string(),
                    trimmed => trimmed.to_string(),
                };
                if seen.insert(name.clone()) {
                    categories.push((name, tag.color.clone()));
                }
            }
            if categories.is_empty() {
                categories.push((UNCATEGORIZED.to_string(), String::new()));
            }
            Some(Spend { date, amount: minor_amount(expense, exponent), categories })
        })
        .collect()
}

pub(crate) fn first_of_month(date: NaiveDate) -> NaiveDate {
    date.with_day(1).unwrap_or(date)
}

pub(crate) fn inclusive_days(from: NaiveDate, to: NaiveDate) -> i64 {
    ((to - from).num_days() + 1).max(0)
}

pub(crate) fn change_pct(current: f64, reference: f64) -> Option<f64> {
    (reference > 0.0).then(|| (current / reference - 1.0) * PERCENT)
}

struct Baseline {
    from: NaiveDate,
    to: NaiveDate,
    days: i64,
}

fn baseline_window(spends: &[Spend], period_start: NaiveDate) -> Option<Baseline> {
    let month_start = first_of_month(period_start);
    let window_start = month_start.checked_sub_months(Months::new(BASELINE_MONTHS as u32))?;
    let earliest = spends.iter().map(|spend| spend.date).min()?;
    let from = window_start.max(first_of_month(earliest));
    let to = month_start.pred_opt()?;
    (from <= to).then(|| Baseline { from, to, days: inclusive_days(from, to) })
}

struct CategoryTotals {
    color: String,
    period: i64,
    baseline: i64,
}

struct Compared {
    category: CategoryComparison,
    prorated: Option<f64>,
}

pub fn overview(records: &[Expense], period: Period, today: NaiveDate, zone: &LocalZone) -> Overview {
    overview_grouped(records, period, today, GroupBy::Category, zone)
}

pub fn overview_grouped(
    records: &[Expense],
    period: Period,
    today: NaiveDate,
    group_by: GroupBy,
    zone: &LocalZone,
) -> Overview {
    let spends = spending(records, group_by, zone);
    let highlight_floor = HIGHLIGHT_MIN_PERIOD_TOTAL * minor_scale(report_exponent(records));
    let effective_to = period.to.min(today);
    let days = inclusive_days(period.from, effective_to);
    let in_period = |date: NaiveDate| period.from <= date && date <= effective_to;
    let baseline = baseline_window(&spends, period.from);

    let mut by_category: OrderedMap<String, CategoryTotals> = OrderedMap::new();
    let mut by_day: OrderedMap<NaiveDate, (i64, usize)> = OrderedMap::new();
    let mut total: i64 = 0;
    let mut count = 0;
    for spend in &spends {
        let counted_in_period = in_period(spend.date);
        let counted_in_baseline =
            baseline.as_ref().is_some_and(|window| window.from <= spend.date && spend.date <= window.to);
        if counted_in_period {
            total = total.saturating_add(spend.amount);
            count += 1;
            let day = by_day.entry_or_insert_with(spend.date, || (0, 0));
            day.0 = day.0.saturating_add(spend.amount);
            day.1 += 1;
        }
        if !counted_in_period && !counted_in_baseline {
            continue;
        }
        for (name, color) in &spend.categories {
            let entry = by_category.entry_or_insert_with(name.clone(), || CategoryTotals {
                color: color.clone(),
                period: 0,
                baseline: 0,
            });
            if counted_in_period {
                entry.period = entry.period.saturating_add(spend.amount);
            } else {
                entry.baseline = entry.baseline.saturating_add(spend.amount);
            }
        }
    }

    let mut compared: Vec<Compared> = by_category
        .into_entries()
        .into_iter()
        .map(|(name, totals)| {
            let prorated = baseline.as_ref().map(|window| totals.baseline as f64 / window.days as f64 * days as f64);
            let category = CategoryComparison {
                name,
                color: totals.color,
                total: totals.period,
                share_pct: if total == 0 { 0.0 } else { totals.period as f64 / total as f64 * PERCENT },
                baseline: prorated.map(round_minor),
                change_pct: prorated.and_then(|reference| change_pct(totals.period as f64, reference)),
            };
            Compared { category, prorated }
        })
        .collect();
    compared.sort_by(|left, right| {
        right
            .category
            .total
            .cmp(&left.category.total)
            .then_with(|| right.prorated.unwrap_or(0.0).total_cmp(&left.prorated.unwrap_or(0.0)))
    });

    let biggest_day =
        by_day.into_entries().into_iter().max_by(|left, right| left.1 .0.cmp(&right.1 .0).then(right.0.cmp(&left.0)));
    Overview {
        from: format_date(period.from),
        to: format_date(effective_to),
        days,
        total,
        per_day: if days > 0 { round_minor(total as f64 / days as f64) } else { 0 },
        count,
        highlights: highlights(&compared, biggest_day, highlight_floor),
        categories: compared.into_iter().map(|row| row.category).collect(),
    }
}

fn highlights(compared: &[Compared], biggest_day: Option<(NaiveDate, (i64, usize))>, floor: f64) -> Vec<Highlight> {
    let categories = compared.iter().map(|row| &row.category);
    let above = categories
        .clone()
        .filter(|category| category.total as f64 >= floor)
        .filter_map(|category| category.change_pct.map(|change| (category, change)))
        .filter(|(_, change)| *change >= HIGHLIGHT_MIN_CHANGE_PCT)
        .max_by(|left, right| left.1.total_cmp(&right.1))
        .map(|(category, change)| Highlight::CategoryAbove {
            name: category.name.clone(),
            change_pct: change,
            total: category.total,
        });
    let new_category = compared
        .iter()
        .find(|row| row.prorated == Some(0.0) && row.category.total as f64 >= floor)
        .map(|row| Highlight::NewCategory { name: row.category.name.clone(), total: row.category.total });
    let biggest =
        biggest_day.map(|(date, (total, count))| Highlight::BiggestDay { date: format_date(date), total, count });
    let below = compared
        .iter()
        .filter(|row| row.prorated.unwrap_or(0.0) >= floor)
        .filter_map(|row| row.category.change_pct.map(|change| (&row.category, change)))
        .filter(|(_, change)| *change <= -HIGHLIGHT_MIN_CHANGE_PCT)
        .min_by(|left, right| left.1.total_cmp(&right.1))
        .map(|(category, change)| Highlight::CategoryBelow {
            name: category.name.clone(),
            change_pct: change,
            total: category.total,
        });
    [above, new_category, biggest, below].into_iter().flatten().take(MAX_HIGHLIGHTS).collect()
}

pub fn month_pace(records: &[Expense], today: NaiveDate, zone: &LocalZone) -> MonthPace {
    let spends = spending(records, GroupBy::Category, zone);
    let month_start = first_of_month(today);
    let days_in_month = month_end_day(today.year(), today.month());
    let spent = total_minor(
        spends.iter().filter(|spend| month_start <= spend.date && spend.date <= today).map(|spend| spend.amount),
    );

    let previous = month_start.checked_sub_months(Months::new(1)).map(|previous_start| {
        let previous_end = month_start.pred_opt().unwrap_or(previous_start);
        let previous_days = month_end_day(previous_start.year(), previous_start.month());
        let same_day = previous_start.with_day(today.day().min(previous_days)).unwrap_or(previous_end);
        let in_previous: Vec<&Spend> =
            spends.iter().filter(|spend| previous_start <= spend.date && spend.date <= previous_end).collect();
        let to_same_day =
            total_minor(in_previous.iter().filter(|spend| spend.date <= same_day).map(|spend| spend.amount));
        let total = total_minor(in_previous.iter().map(|spend| spend.amount));
        (!in_previous.is_empty()).then_some((to_same_day, total))
    });
    let previous = previous.flatten();

    MonthPace {
        month: month_of(&format_date(month_start)).to_string(),
        day_of_month: today.day(),
        days_in_month,
        spent,
        previous_same_day: previous.map(|(same_day, _)| same_day),
        previous_total: previous.map(|(_, total)| total),
        change_vs_previous: previous.map(|(same_day, _)| spent.saturating_sub(same_day)),
        change_vs_previous_pct: previous.and_then(|(same_day, _)| change_pct(spent as f64, same_day as f64)),
        projected_total: round_minor(spent as f64 / f64::from(today.day()) * f64::from(days_in_month)),
    }
}

#[cfg(test)]
mod tests {
    use chrono::NaiveDate;

    use crate::input::{Expense, TagRef};
    use crate::normalize::LocalZone;
    use crate::overview::{month_pace, overview, overview_grouped, GroupBy, Highlight, Period};

    const MANILA_MINUTES: i32 = 480;
    const FOOD: i64 = 0;
    const BILLS: i64 = 10;
    const SAVINGS: i64 = 72;
    const TRAVEL: i64 = 200;

    fn zone() -> &'static LocalZone {
        static ZONE: std::sync::LazyLock<LocalZone> =
            std::sync::LazyLock::new(|| LocalZone::from_offset_minutes(MANILA_MINUTES).unwrap());
        &ZONE
    }

    fn day(text: &str) -> NaiveDate {
        NaiveDate::parse_from_str(text, "%Y-%m-%d").unwrap()
    }

    fn tag(id: i64) -> TagRef {
        let (name, category, is_transfer) = match id {
            FOOD => ("Daily Food", "Food", false),
            BILLS => ("Rent", "Bills", false),
            SAVINGS => ("Savings", "Banking", true),
            _ => ("Flight", "Travel", false),
        };
        TagRef { id, name: name.into(), color: "#000000".into(), category: category.into(), is_transfer }
    }

    fn expense(id: i64, date: &str, pesos: u64, tags: &[i64]) -> Expense {
        Expense {
            id,
            amount_minor: pesos * 100,
            currency_exponent: 2,
            spent_at: format!("{date}T12:00:00+08:00"),
            tags: tags.iter().copied().map(tag).collect(),
            main_amount_minor: None,
            main_currency_exponent: None,
        }
    }

    fn history() -> Vec<Expense> {
        let mut records = Vec::new();
        let mut id = 1;
        for month in ["2026-04", "2026-05", "2026-06", "2026-07", "2026-08", "2026-09"] {
            records.push(expense(id, &format!("{month}-05"), 3_000, &[FOOD]));
            records.push(expense(id + 1, &format!("{month}-01"), 10_000, &[BILLS]));
            records.push(expense(id + 2, &format!("{month}-25"), 5_000, &[SAVINGS]));
            id += 3;
        }
        records
    }

    fn october() -> Period {
        Period { from: day("2026-10-01"), to: day("2026-10-31") }
    }

    #[test]
    fn categories_compare_against_the_prorated_six_month_average_and_skip_transfers() {
        let mut records = history();
        records.push(expense(100, "2026-10-03", 3_000, &[FOOD]));
        records.push(expense(101, "2026-10-04", 1_500, &[FOOD]));
        records.push(expense(102, "2026-10-01", 10_000, &[BILLS]));
        records.push(expense(103, "2026-10-25", 5_000, &[SAVINGS]));

        let result = overview(&records, october(), day("2026-10-31"), zone());

        assert_eq!(result.total, 1_450_000);
        assert_eq!(result.count, 3);
        assert!(result.categories.iter().all(|category| category.name != "Banking"));
        let food = result.categories.iter().find(|category| category.name == "Food").unwrap();
        let expected_baseline = 1_800_000.0 / 183.0 * 31.0;
        assert_eq!(food.baseline, Some(304_918));
        assert!((food.change_pct.unwrap() - (450_000.0 / expected_baseline - 1.0) * 100.0).abs() < 1e-9);
        assert_eq!(result.categories[0].name, "Bills");
    }

    #[test]
    fn grouping_by_tag_uses_tag_names_and_counts_a_multi_tag_expense_under_each() {
        let mut records = history();
        records.push(expense(100, "2026-10-03", 1_000, &[FOOD, TRAVEL]));
        let result = overview_grouped(&records, october(), day("2026-10-31"), GroupBy::Tag, zone());

        let names: Vec<&str> = result.categories.iter().map(|group| group.name.as_str()).collect();
        assert!(names.contains(&"Daily Food") && names.contains(&"Flight"));
        assert!(!names.contains(&"Food"));
        assert_eq!(result.total, 100_000);
    }

    #[test]
    fn a_partial_period_is_prorated_to_the_days_elapsed() {
        let mut records = history();
        records.push(expense(100, "2026-10-03", 1_000, &[FOOD]));
        let result = overview(&records, october(), day("2026-10-10"), zone());

        assert_eq!(result.days, 10);
        assert_eq!(result.per_day, 10_000);
        let food = result.categories.iter().find(|category| category.name == "Food").unwrap();
        assert_eq!(food.baseline, Some(98_361));
    }

    const YEN_EXPONENT: u32 = 0;
    const DINAR_EXPONENT: u32 = 3;
    const HIGHLIGHT_FLOOR_MAJOR: u64 = 500;

    fn in_currency(id: i64, date: &str, minor: u64, exponent: u32, tag_id: i64) -> Expense {
        Expense {
            id,
            amount_minor: minor,
            currency_exponent: exponent,
            spent_at: format!("{date}T12:00:00+08:00"),
            tags: vec![tag(tag_id)],
            main_amount_minor: None,
            main_currency_exponent: None,
        }
    }

    fn new_category_at(travel_minor: u64, exponent: u32) -> bool {
        let scale = 10_u64.pow(exponent);
        let mut records: Vec<Expense> = ["2026-04", "2026-05", "2026-06", "2026-07", "2026-08", "2026-09"]
            .iter()
            .enumerate()
            .map(|(index, month)| in_currency(index as i64 + 1, &format!("{month}-05"), 100 * scale, exponent, BILLS))
            .collect();
        records.push(in_currency(100, "2026-10-03", travel_minor, exponent, TRAVEL));
        let result = overview(&records, october(), day("2026-10-31"), zone());
        result
            .highlights
            .iter()
            .any(|highlight| matches!(highlight, Highlight::NewCategory { name, .. } if name == "Travel"))
    }

    #[test]
    fn the_new_category_floor_follows_the_main_currency_exponent() {
        for exponent in [YEN_EXPONENT, DINAR_EXPONENT] {
            let floor = HIGHLIGHT_FLOOR_MAJOR * 10_u64.pow(exponent);
            assert!(!new_category_at(floor - 1, exponent), "exponent {exponent}: one minor unit under the floor");
            assert!(new_category_at(floor, exponent), "exponent {exponent}: at the floor");
        }
    }

    #[test]
    fn highlights_name_big_moves_new_categories_and_the_biggest_day() {
        let mut records = history();
        records.push(expense(100, "2026-10-03", 6_000, &[FOOD]));
        records.push(expense(101, "2026-10-01", 4_000, &[BILLS]));
        records.push(expense(102, "2026-10-12", 9_000, &[TRAVEL]));

        let result = overview(&records, october(), day("2026-10-31"), zone());

        assert!(result
            .highlights
            .iter()
            .any(|highlight| matches!(highlight, Highlight::CategoryAbove { name, .. } if name == "Food")));
        assert!(result
            .highlights
            .iter()
            .any(|highlight| matches!(highlight, Highlight::NewCategory { name, .. } if name == "Travel")));
        assert!(result
            .highlights
            .iter()
            .any(|highlight| matches!(highlight, Highlight::BiggestDay { date, .. } if date == "2026-10-12")));
        assert!(result.highlights.len() <= 3);
    }

    #[test]
    fn no_history_means_no_baseline_and_no_category_highlights() {
        let records = vec![expense(1, "2026-10-03", 900, &[FOOD])];
        let result = overview(&records, october(), day("2026-10-31"), zone());

        assert_eq!(result.categories[0].baseline, None);
        assert_eq!(result.categories[0].change_pct, None);
        assert!(result.highlights.iter().all(|highlight| matches!(highlight, Highlight::BiggestDay { .. })));
    }

    #[test]
    fn month_pace_compares_with_the_same_day_last_month_and_projects_the_month() {
        let records = vec![
            expense(1, "2026-09-02", 1_000, &[FOOD]),
            expense(2, "2026-09-20", 2_000, &[FOOD]),
            expense(3, "2026-09-25", 5_000, &[SAVINGS]),
            expense(4, "2026-10-01", 600, &[FOOD]),
            expense(5, "2026-10-09", 900, &[FOOD]),
            expense(6, "2026-10-11", 5_000, &[FOOD]),
        ];
        let pace = month_pace(&records, day("2026-10-10"), zone());

        assert_eq!(pace.month, "2026-10");
        assert_eq!((pace.day_of_month, pace.days_in_month), (10, 31));
        assert_eq!(pace.spent, 150_000);
        assert_eq!(pace.previous_same_day, Some(100_000));
        assert_eq!(pace.previous_total, Some(300_000));
        assert_eq!(pace.change_vs_previous, Some(50_000));
        assert_eq!(pace.change_vs_previous_pct, Some(50.0));
        assert_eq!(pace.projected_total, 465_000);
    }

    #[test]
    fn month_pace_without_last_month_has_no_comparison() {
        let records = vec![expense(1, "2026-10-01", 600, &[FOOD])];
        let pace = month_pace(&records, day("2026-10-10"), zone());
        assert_eq!(pace.previous_total, None);
        assert_eq!(pace.change_vs_previous, None);
        assert_eq!(pace.change_vs_previous_pct, None);
    }
}
