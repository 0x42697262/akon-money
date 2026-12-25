use serde::Serialize;

use crate::calendar::{day_index_of, format_date, month_of};
use crate::constants::{DEFAULT_COLOR, UNCATEGORIZED};
use crate::input::Expense;
use crate::money::{minor_amount, minor_scale, report_exponent};

/// The device zone the engines read each `spent_at` in; see [`zone::DeviceZone`].
pub type LocalZone = zone::DeviceZone;

#[derive(Debug, Clone, PartialEq, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct Txn {
    pub id: i64,
    pub date: String,
    pub day_index: i64,
    pub amount: i64,
    #[serde(skip)]
    pub exponent: u32,
    pub category: String,
    pub super_category: String,
    pub color: String,
    pub is_spending: bool,
}

impl Txn {
    pub fn month(&self) -> &str {
        month_of(&self.date)
    }

    /// The amount in major units, for the extended engine that ports the old TypeScript math.
    pub fn major(&self) -> f64 {
        self.amount as f64 / minor_scale(self.exponent)
    }
}

#[derive(Debug, Clone, PartialEq)]
pub struct Alloc {
    pub date: String,
    pub day_index: i64,
    pub amount: i64,
    pub category: String,
    pub super_category: String,
    pub color: String,
}

impl Alloc {
    pub fn month(&self) -> &str {
        month_of(&self.date)
    }
}

/// The records every main-currency sum may count, and how many were left out as "pending rebase"
/// (§7.5): a positive expense whose main currency is not the setting's yet, so two main currencies
/// are never added together.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct Settled {
    pub counted: Vec<Expense>,
    pub pending_rebase: usize,
}

/// An expense with the main currency its `main_amount_minor` is in (`None` for a record from
/// before multi-currency, which always counts).
#[derive(Debug, Clone, PartialEq, Eq, serde::Deserialize)]
pub struct InMainCurrency {
    #[serde(flatten)]
    pub expense: Expense,
    #[serde(default)]
    pub main_currency_code: Option<String>,
}

/// The pending-rebase rule (§7.5), the one place it lives: a positive amount whose main currency is
/// known and is not the setting's. Zero amounts and pre-multi-currency records always count.
pub fn is_pending_rebase(amount_minor: u64, main_currency_code: Option<&str>, setting: &str) -> bool {
    amount_minor > 0 && main_currency_code.is_some_and(|code| code != setting)
}

/// Splits `records` by the main currency setting `main_currency_code`.
pub fn settle(records: &[InMainCurrency], main_currency_code: &str) -> Settled {
    let mut settled = Settled { counted: Vec::with_capacity(records.len()), pending_rebase: 0 };
    for record in records {
        if is_pending_rebase(record.expense.amount_minor, record.main_currency_code.as_deref(), main_currency_code) {
            settled.pending_rebase = settled.pending_rebase.saturating_add(1);
        } else {
            settled.counted.push(record.expense.clone());
        }
    }
    settled
}

pub fn is_spending_expense(expense: &Expense) -> bool {
    expense.tags.iter().all(|tag| !tag.is_transfer)
}

fn label_or_uncategorized(label: &str) -> String {
    let trimmed = label.trim();
    if trimmed.is_empty() {
        UNCATEGORIZED.to_string()
    } else {
        trimmed.to_string()
    }
}

fn color_or_default(color: &str) -> String {
    if color.is_empty() {
        DEFAULT_COLOR.to_string()
    } else {
        color.to_string()
    }
}

pub fn normalize(records: &[Expense], zone: &LocalZone) -> Vec<Txn> {
    let exponent = report_exponent(records);
    let mut txns: Vec<Txn> = records
        .iter()
        .filter_map(|expense| {
            let date = zone.local_date(&expense.spent_at)?;
            let primary = expense.tags.first();
            Some(Txn {
                id: expense.id,
                date: format_date(date),
                day_index: day_index_of(date),
                amount: minor_amount(expense, exponent),
                exponent,
                category: primary.map_or(UNCATEGORIZED.to_string(), |tag| label_or_uncategorized(&tag.name)),
                super_category: primary.map_or(UNCATEGORIZED.to_string(), |tag| label_or_uncategorized(&tag.category)),
                color: primary.map_or(DEFAULT_COLOR.to_string(), |tag| color_or_default(&tag.color)),
                is_spending: is_spending_expense(expense),
            })
        })
        .collect();
    txns.sort_by(|left, right| left.day_index.cmp(&right.day_index).then(left.id.cmp(&right.id)));
    txns
}

pub fn allocate(records: &[Expense], zone: &LocalZone) -> Vec<Alloc> {
    let exponent = report_exponent(records);
    let mut allocs = Vec::new();
    for expense in records {
        let Some(date) = zone.local_date(&expense.spent_at) else {
            continue;
        };
        let date_key = format_date(date);
        let day_index = day_index_of(date);
        let amount = minor_amount(expense, exponent);
        if expense.tags.is_empty() {
            allocs.push(Alloc {
                date: date_key,
                day_index,
                amount,
                category: UNCATEGORIZED.to_string(),
                super_category: UNCATEGORIZED.to_string(),
                color: DEFAULT_COLOR.to_string(),
            });
            continue;
        }
        for tag in &expense.tags {
            allocs.push(Alloc {
                date: date_key.clone(),
                day_index,
                amount,
                category: label_or_uncategorized(&tag.name),
                super_category: label_or_uncategorized(&tag.category),
                color: color_or_default(&tag.color),
            });
        }
    }
    allocs.sort_by_key(|alloc| alloc.day_index);
    allocs
}

pub fn spending_only(records: &[Expense]) -> Vec<Expense> {
    records.iter().filter(|expense| is_spending_expense(expense)).cloned().collect()
}

pub fn filter_by_date_range(records: &[Expense], from: &str, to: &str, zone: &LocalZone) -> Vec<Expense> {
    records
        .iter()
        .filter(|expense| {
            let Some(date) = zone.local_date_key(&expense.spent_at) else {
                return false;
            };
            (from.is_empty() || date.as_str() >= from) && (to.is_empty() || date.as_str() <= to)
        })
        .cloned()
        .collect()
}

#[cfg(test)]
mod tests {
    use crate::normalize::LocalZone;

    const MANILA_MINUTES: i32 = 480;

    fn manila() -> &'static LocalZone {
        static ZONE: std::sync::LazyLock<LocalZone> =
            std::sync::LazyLock::new(|| LocalZone::from_offset_minutes(MANILA_MINUTES).unwrap());
        &ZONE
    }

    #[test]
    fn utc_evening_lands_on_the_next_local_day() {
        assert_eq!(manila().local_date_key("2026-07-06T17:30:00.000Z").unwrap(), "2026-07-07");
    }

    #[test]
    fn offset_and_local_timestamps_keep_their_wall_date() {
        assert_eq!(manila().local_date_key("2026-07-07T00:10:00+08:00").unwrap(), "2026-07-07");
        assert_eq!(manila().local_date_key("2026-01-15T12:00:00").unwrap(), "2026-01-15");
    }

    #[test]
    fn bare_dates_keep_their_calendar_date_in_every_zone() {
        assert_eq!(manila().local_date_key("2026-07-07").unwrap(), "2026-07-07");
        let pacific = LocalZone::from_offset_minutes(-MANILA_MINUTES).unwrap();
        assert_eq!(pacific.local_date_key("2026-07-07").unwrap(), "2026-07-07");
    }

    #[test]
    fn amounts_use_the_main_currency_value_when_present() {
        use crate::input::Expense;
        use crate::normalize::normalize;
        let foreign = Expense {
            id: 1,
            amount_minor: 2_000,
            currency_exponent: 2,
            spent_at: "2026-11-14".into(),
            tags: vec![],
            main_amount_minor: Some(127_626),
            main_currency_exponent: Some(2),
        };
        let txn = &normalize(std::slice::from_ref(&foreign), manila())[0];
        assert_eq!((txn.amount, txn.major()), (127_626, 1_276.26));
        let legacy = Expense { main_amount_minor: None, main_currency_exponent: None, ..foreign };
        let txn = &normalize(&[legacy], manila())[0];
        assert_eq!((txn.amount, txn.major()), (2_000, 20.0));
    }

    #[test]
    fn local_hours_follow_the_same_rules_as_local_dates() {
        assert_eq!(manila().local_hour("2026-07-06T17:30:00.000Z"), Some(1));
        assert_eq!(manila().local_hour("2026-07-07T21:10:00+08:00"), Some(21));
        assert_eq!(manila().local_hour("2026-01-15T12:00:00"), Some(12));
        assert_eq!(manila().local_hour("2026-07-07"), Some(8));
        assert_eq!(manila().local_hour("yesterday"), None);
    }

    #[test]
    fn unparseable_timestamps_have_no_date() {
        assert!(manila().local_date_key("yesterday").is_none());
    }
}
