use std::collections::{HashMap, HashSet};

use serde::Serialize;

use crate::calendar::{month_of, month_universe};
use crate::constants::PERCENT;
use crate::input::Expense;
use crate::normalize::{allocate, major_amount, LocalZone};
use crate::stats::{cv, mean, sum};

#[derive(Debug, Clone, PartialEq, Serialize)]
pub struct CategorySeries {
    pub months: Vec<String>,
    pub values: Vec<f64>,
    pub total: f64,
    #[serde(rename = "txnCount")]
    pub txn_count: usize,
    pub presence_pct: f64,
    pub cv_all_months: f64,
    pub monthly_avg_active: f64,
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct CompareTag {
    pub id: i64,
    pub name: String,
    pub color: String,
}

#[derive(Debug, Clone, PartialEq, Serialize)]
pub struct TagComparisonRow {
    pub id: i64,
    pub name: String,
    pub color: String,
    pub total: f64,
    pub count: usize,
    pub avg: f64,
    pub share: f64,
    pub values: Vec<f64>,
}

#[derive(Debug, Clone, PartialEq, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct TagComparison {
    pub months: Vec<String>,
    pub rows: Vec<TagComparisonRow>,
    pub grand_total: f64,
}

fn slots(months: &[String]) -> HashMap<&str, usize> {
    months.iter().enumerate().map(|(index, month)| (month.as_str(), index)).collect()
}

pub fn category_series(records: &[Expense], name: &str, zone: &LocalZone) -> CategorySeries {
    let allocs: Vec<_> = allocate(records, zone).into_iter().filter(|alloc| alloc.category == name).collect();
    let months = month_universe(allocs.iter().map(|alloc| alloc.date.as_str()));
    let month_slot = slots(&months);
    let mut values = vec![0.0; months.len()];
    for alloc in &allocs {
        if let Some(slot) = month_slot.get(alloc.month()) {
            values[*slot] += alloc.amount;
        }
    }
    let active: Vec<f64> = values.iter().copied().filter(|value| *value > 0.0).collect();
    CategorySeries {
        total: sum(&values),
        txn_count: records.iter().filter(|expense| expense.tags.iter().any(|tag| tag.name.trim() == name)).count(),
        presence_pct: if months.is_empty() { 0.0 } else { active.len() as f64 / months.len() as f64 * PERCENT },
        cv_all_months: cv(&values),
        monthly_avg_active: mean(&active),
        months,
        values,
    }
}

struct Prepared {
    amount: f64,
    month: String,
    tag_ids: HashSet<i64>,
}

pub fn compare_tags(records: &[Expense], tags: &[CompareTag], zone: &LocalZone) -> TagComparison {
    let dates: Vec<String> = records.iter().filter_map(|expense| zone.local_date_key(&expense.spent_at)).collect();
    let months = month_universe(dates.iter().map(String::as_str));
    let month_slot = slots(&months);
    let prepared: Vec<Prepared> = records
        .iter()
        .filter_map(|expense| {
            let date = zone.local_date_key(&expense.spent_at)?;
            Some(Prepared {
                amount: major_amount(expense),
                month: month_of(&date).to_string(),
                tag_ids: expense.tags.iter().map(|tag| tag.id).collect(),
            })
        })
        .collect();
    let grand_total = sum(&prepared.iter().map(|row| row.amount).collect::<Vec<_>>());
    let rows = tags
        .iter()
        .map(|tag| {
            let mut values = vec![0.0; months.len()];
            let mut total = 0.0;
            let mut count = 0;
            for row in prepared.iter().filter(|row| row.tag_ids.contains(&tag.id)) {
                total += row.amount;
                count += 1;
                if let Some(slot) = month_slot.get(row.month.as_str()) {
                    values[*slot] += row.amount;
                }
            }
            TagComparisonRow {
                id: tag.id,
                name: tag.name.clone(),
                color: tag.color.clone(),
                total,
                count,
                avg: if count == 0 { 0.0 } else { total / count as f64 },
                share: if grand_total == 0.0 { 0.0 } else { total / grand_total * PERCENT },
                values,
            }
        })
        .collect();
    TagComparison { months, rows, grand_total }
}
