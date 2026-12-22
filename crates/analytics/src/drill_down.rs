use std::collections::HashSet;

use chrono::{Datelike, Months, NaiveDate};
use serde::Serialize;

use crate::calendar::{add_months, format_date, month_end_day, month_range, MONTHS_PER_YEAR, MONTH_KEY_LENGTH};
use crate::constants::{BASELINE_MONTHS, PERCENT, SPENDING_TIERS, UNCATEGORIZED};
use crate::input::Expense;
use crate::normalize::{is_spending_expense, major_amount, LocalZone};
use crate::ordered::OrderedMap;
use crate::overview::{change_pct, first_of_month, inclusive_days, GroupBy, Period};

#[derive(Debug, Clone, PartialEq, Eq)]
pub enum DrillFilter {
    Group { by: GroupBy, name: String },
    Weekday(u32),
    Month(String),
    Tier(String),
}

#[derive(Debug, Clone, PartialEq, Serialize)]
pub struct DrillTag {
    pub id: i64,
    pub name: String,
    pub color: String,
    pub total: f64,
    pub count: usize,
}

#[derive(Debug, Clone, PartialEq, Serialize)]
pub struct MonthValue {
    pub month: String,
    pub total: f64,
}

#[derive(Debug, Clone, PartialEq, Serialize)]
pub struct DrillDown {
    pub from: String,
    pub to: String,
    pub total: f64,
    pub count: usize,
    pub avg_per_tx: f64,
    pub share_pct: f64,
    /// Spending of the whole window, the denominator of `share_pct`.
    pub window_total: f64,
    pub baseline: Option<f64>,
    pub change_pct: Option<f64>,
    pub months: Vec<MonthValue>,
    pub tags: Vec<DrillTag>,
    pub expense_ids: Vec<i64>,
}

struct Row<'a> {
    expense: &'a Expense,
    date: NaiveDate,
    amount: f64,
    matches: bool,
}

fn label(text: &str) -> &str {
    match text.trim() {
        "" => UNCATEGORIZED,
        trimmed => trimmed,
    }
}

fn tier_label(amount: f64) -> &'static str {
    SPENDING_TIERS
        .iter()
        .find(|tier| amount <= tier.max)
        .or(SPENDING_TIERS.last())
        .map_or("", |tier| tier.label)
}

fn matches(filter: &DrillFilter, expense: &Expense, date: NaiveDate, amount: f64) -> bool {
    match filter {
        DrillFilter::Group { by, name } => {
            if expense.tags.is_empty() {
                return name == UNCATEGORIZED;
            }
            expense.tags.iter().any(|tag| {
                let text = match by {
                    GroupBy::Category => &tag.category,
                    GroupBy::Tag => &tag.name,
                };
                label(text) == name
            })
        }
        DrillFilter::Weekday(day) => date.weekday().number_from_monday() == *day,
        DrillFilter::Month(_) => true,
        DrillFilter::Tier(name) => tier_label(amount) == name,
    }
}

fn month_window(month: &str, today: NaiveDate) -> Option<(NaiveDate, NaiveDate)> {
    let first = NaiveDate::parse_from_str(&format!("{month}-01"), "%Y-%m-%d").ok()?;
    let last = first.with_day(month_end_day(first.year(), first.month()))?;
    Some((first, last.min(today)))
}

fn baseline_window(rows: &[Row], window_from: NaiveDate) -> Option<(NaiveDate, NaiveDate)> {
    let month_start = first_of_month(window_from);
    let start = month_start.checked_sub_months(Months::new(BASELINE_MONTHS as u32))?;
    let earliest = rows.iter().map(|row| row.date).min()?;
    let from = start.max(first_of_month(earliest));
    let to = month_start.pred_opt()?;
    (from <= to).then_some((from, to))
}

pub fn drill_down(
    records: &[Expense],
    filter: &DrillFilter,
    period: Period,
    today: NaiveDate,
    zone: LocalZone,
) -> DrillDown {
    let (from, to) = match filter {
        DrillFilter::Month(month) => month_window(month, today).unwrap_or((period.from, period.to.min(today))),
        _ => (period.from, period.to.min(today)),
    };
    let rows: Vec<Row> = records
        .iter()
        .filter(|expense| is_spending_expense(expense))
        .filter_map(|expense| {
            let date = zone.local_date(&expense.spent_at)?;
            let amount = major_amount(expense);
            Some(Row { expense, date, amount, matches: matches(filter, expense, date, amount) })
        })
        .collect();
    let in_window = |date: NaiveDate| from <= date && date <= to;

    let all_total: f64 = rows.iter().filter(|row| in_window(row.date)).map(|row| row.amount).sum();
    let mut picked: Vec<&Row> = rows.iter().filter(|row| row.matches && in_window(row.date)).collect();
    picked.sort_by(|left, right| right.date.cmp(&left.date).then(right.expense.id.cmp(&left.expense.id)));
    let total: f64 = picked.iter().map(|row| row.amount).sum();
    let count = picked.len();

    let days = inclusive_days(from, to);
    let baseline = baseline_window(&rows, from).map(|(base_from, base_to)| {
        let sum: f64 = rows
            .iter()
            .filter(|row| row.matches && base_from <= row.date && row.date <= base_to)
            .map(|row| row.amount)
            .sum();
        sum / inclusive_days(base_from, base_to) as f64 * days as f64
    });

    let last_month = format_date(to)[..MONTH_KEY_LENGTH].to_string();
    let months = month_range(&add_months(&last_month, 1 - MONTHS_PER_YEAR), &last_month)
        .into_iter()
        .map(|month| {
            let total = rows
                .iter()
                .filter(|row| row.matches && format_date(row.date).starts_with(&month))
                .map(|row| row.amount)
                .sum();
            MonthValue { month, total }
        })
        .collect();

    let mut tags: OrderedMap<i64, DrillTag> = OrderedMap::new();
    for row in &picked {
        let mut seen = HashSet::new();
        for tag in row.expense.tags.iter().filter(|tag| seen.insert(tag.id)) {
            let entry = tags.entry_or_insert_with(tag.id, || DrillTag {
                id: tag.id,
                name: label(&tag.name).to_string(),
                color: tag.color.clone(),
                total: 0.0,
                count: 0,
            });
            entry.total += row.amount;
            entry.count += 1;
        }
    }
    let mut tags: Vec<DrillTag> = tags.into_entries().into_iter().map(|(_, tag)| tag).collect();
    tags.sort_by(|left, right| right.total.total_cmp(&left.total).then(left.id.cmp(&right.id)));

    DrillDown {
        from: format_date(from),
        to: format_date(to),
        total,
        count,
        avg_per_tx: if count == 0 { 0.0 } else { total / count as f64 },
        share_pct: if all_total == 0.0 { 0.0 } else { total / all_total * PERCENT },
        window_total: all_total,
        baseline,
        change_pct: baseline.and_then(|reference| change_pct(total, reference)),
        months,
        tags,
        expense_ids: picked.iter().map(|row| row.expense.id).collect(),
    }
}

#[cfg(test)]
mod tests {
    use chrono::NaiveDate;

    use crate::drill_down::{drill_down, DrillFilter};
    use crate::input::{Expense, TagRef};
    use crate::normalize::{spending_only, LocalZone};
    use crate::overview::{overview_grouped, GroupBy, Period};

    const MANILA_MINUTES: i32 = 480;
    const LUNCH: i64 = 0;
    const GROCERY: i64 = 1;
    const RENT: i64 = 10;
    const SAVINGS: i64 = 72;

    fn zone() -> LocalZone {
        LocalZone::from_offset_minutes(MANILA_MINUTES).unwrap()
    }

    fn day(text: &str) -> NaiveDate {
        NaiveDate::parse_from_str(text, "%Y-%m-%d").unwrap()
    }

    fn tag(id: i64) -> TagRef {
        let (name, category, color, is_transfer) = match id {
            LUNCH => ("Daily Food", "Food", "#ff0000", false),
            GROCERY => ("Grocery", "Food", "#00ff00", false),
            RENT => ("Rent", "Bills", "#0000ff", false),
            _ => ("Savings", "Banking", "#888888", true),
        };
        TagRef { id, name: name.into(), color: color.into(), category: category.into(), is_transfer }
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

    fn records() -> Vec<Expense> {
        let mut rows = Vec::new();
        let mut id = 1;
        for month in ["2026-04", "2026-05", "2026-06", "2026-07", "2026-08", "2026-09"] {
            rows.push(expense(id, &format!("{month}-06"), 300, &[LUNCH]));
            rows.push(expense(id + 1, &format!("{month}-02"), 10_000, &[RENT]));
            id += 2;
        }
        rows.extend([
            expense(100, "2026-10-05", 400, &[LUNCH]),
            expense(101, "2026-10-12", 50, &[LUNCH, GROCERY]),
            expense(102, "2026-10-12", 900, &[GROCERY]),
            expense(103, "2026-10-01", 10_000, &[RENT]),
            expense(104, "2026-10-03", 5_000, &[SAVINGS]),
            expense(105, "2026-10-07", 2_000, &[]),
        ]);
        rows
    }

    fn october() -> Period {
        Period { from: day("2026-10-01"), to: day("2026-10-31") }
    }

    fn food() -> DrillFilter {
        DrillFilter::Group { by: GroupBy::Category, name: "Food".into() }
    }

    #[test]
    fn a_category_matches_the_overview_row_and_lists_its_expenses_newest_first() {
        let today = day("2026-10-31");
        let drill = drill_down(&records(), &food(), october(), today, zone());
        let row = overview_grouped(&records(), october(), today, GroupBy::Category, zone())
            .categories
            .into_iter()
            .find(|category| category.name == "Food")
            .unwrap();

        assert_eq!((drill.total, drill.count), (1_350.0, 3));
        assert_eq!(drill.total, row.total);
        assert_eq!(drill.baseline, row.baseline);
        assert_eq!(drill.change_pct, row.change_pct);
        assert!((drill.share_pct - row.share_pct).abs() < 1e-9);
        assert_eq!(drill.avg_per_tx, 450.0);
        assert_eq!(drill.expense_ids, vec![102, 101, 100]);
        assert_eq!((drill.from.as_str(), drill.to.as_str()), ("2026-10-01", "2026-10-31"));
    }

    #[test]
    fn tag_chips_total_each_tag_once_per_expense() {
        let drill = drill_down(&records(), &food(), october(), day("2026-10-31"), zone());
        let chips: Vec<(&str, f64, usize)> =
            drill.tags.iter().map(|tag| (tag.name.as_str(), tag.total, tag.count)).collect();
        assert_eq!(chips, vec![("Grocery", 950.0, 2), ("Daily Food", 450.0, 2)]);
    }

    #[test]
    fn monthly_bars_cover_the_twelve_months_ending_with_the_window() {
        let drill = drill_down(&records(), &food(), october(), day("2026-10-31"), zone());
        assert_eq!(drill.months.len(), 12);
        assert_eq!(drill.months.first().unwrap().month, "2025-11");
        assert_eq!(drill.months.last().unwrap().month, "2026-10");
        assert_eq!(drill.months.last().unwrap().total, 1_350.0);
        assert_eq!(drill.months[9].total, 300.0);
    }

    #[test]
    fn transfers_never_count_and_untagged_rows_are_uncategorized() {
        let today = day("2026-10-31");
        let banking = DrillFilter::Group { by: GroupBy::Category, name: "Banking".into() };
        assert_eq!(drill_down(&records(), &banking, october(), today, zone()).count, 0);
        let untagged = DrillFilter::Group { by: GroupBy::Tag, name: "Uncategorized".into() };
        let drill = drill_down(&records(), &untagged, october(), today, zone());
        assert_eq!(drill.expense_ids, vec![105]);
    }

    #[test]
    fn a_weekday_keeps_only_that_local_day_of_the_week() {
        let drill = drill_down(&records(), &DrillFilter::Weekday(1), october(), day("2026-10-31"), zone());
        assert_eq!(drill.expense_ids, vec![102, 101, 100]);
        let thursday = drill_down(&records(), &DrillFilter::Weekday(4), october(), day("2026-10-31"), zone());
        assert_eq!(thursday.expense_ids, vec![103]);
    }

    #[test]
    fn a_month_uses_that_month_whatever_the_period() {
        let drill =
            drill_down(&records(), &DrillFilter::Month("2026-09".into()), october(), day("2026-10-31"), zone());
        assert_eq!((drill.from.as_str(), drill.to.as_str()), ("2026-09-01", "2026-09-30"));
        assert_eq!((drill.total, drill.count), (10_300.0, 2));
        assert_eq!(drill.share_pct, 100.0);
    }

    #[test]
    fn a_tier_keeps_the_amounts_inside_its_bounds() {
        let drill =
            drill_down(&records(), &DrillFilter::Tier("Medium".into()), october(), day("2026-10-31"), zone());
        assert_eq!(drill.expense_ids, vec![100]);
        let small = drill_down(&records(), &DrillFilter::Tier("Small".into()), october(), day("2026-10-31"), zone());
        assert_eq!(small.expense_ids, vec![101]);
    }

    #[test]
    fn the_window_stops_at_today() {
        let drill = drill_down(&records(), &food(), october(), day("2026-10-06"), zone());
        assert_eq!(drill.to, "2026-10-06");
        assert_eq!(drill.expense_ids, vec![100]);
    }

    #[test]
    fn spending_only_drops_transfer_expenses() {
        let kept: Vec<i64> = spending_only(&records()).iter().map(|expense| expense.id).collect();
        assert!(!kept.contains(&104));
        assert_eq!(kept.len(), records().len() - 1);
    }
}
