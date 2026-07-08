//! CSV import/export of rendered expenses (RFC 4180 quoting).

use chrono::{DateTime, NaiveDate};
use crate::models::{ExpenseRecord, CURRENCY_EXPONENT};
use serde::{Deserialize, Serialize};

#[derive(Debug, Clone, Copy, PartialEq, Eq, Hash, Serialize, Deserialize)]
#[serde(rename_all = "snake_case")]
pub enum CsvColumnKey {
    Id,
    AmountDisplay,
    AmountMinor,
    CurrencyCode,
    CurrencyExponent,
    Notes,
    SpentAt,
    Tags,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct CsvColumnConfig {
    pub key: CsvColumnKey,
    pub header: String,
    #[serde(default)]
    pub tags_as_ids: bool,
    #[serde(default)]
    pub amount_minor_divided: bool,
    #[serde(default)]
    pub spent_at_date_only: bool,
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct CsvImportExpense {
    pub amount_minor: u64,
    pub notes: String,
    pub spent_at: String,
    pub tags: Vec<String>,
}

impl CsvColumnKey {
    fn default_header(self) -> &'static str {
        match self {
            Self::Id => "id",
            Self::AmountDisplay => "amount_display",
            Self::AmountMinor => "amount_minor",
            Self::CurrencyCode => "currency_code",
            Self::CurrencyExponent => "currency_exponent",
            Self::Notes => "notes",
            Self::SpentAt => "spent_at",
            Self::Tags => "tags",
        }
    }

    fn value(self, e: &ExpenseRecord, config: &CsvColumnConfig) -> String {
        match self {
            Self::Id => e.id.to_string(),
            Self::AmountDisplay => e.amount_display.clone(),
            Self::AmountMinor if config.amount_minor_divided => {
                divide_minor_by_exponent(e.amount_minor, e.currency_exponent)
            }
            Self::AmountMinor => e.amount_minor.to_string(),
            Self::CurrencyCode => e.currency_code.clone(),
            Self::CurrencyExponent => e.currency_exponent.to_string(),
            Self::Notes => e.notes.clone(),
            Self::SpentAt if config.spent_at_date_only => spent_at_yyyy_mm_dd(&e.spent_at),
            Self::SpentAt => e.spent_at.clone(),
            Self::Tags if config.tags_as_ids => e
                .tags
                .iter()
                .map(|t| t.id.to_string())
                .collect::<Vec<_>>()
                .join(","),
            Self::Tags => e
                .tags
                .iter()
                .map(|t| t.name.as_str())
                .collect::<Vec<_>>()
                .join(", "),
        }
    }
}

pub fn default_columns() -> Vec<CsvColumnConfig> {
    [
        CsvColumnKey::Id,
        CsvColumnKey::AmountDisplay,
        CsvColumnKey::AmountMinor,
        CsvColumnKey::CurrencyCode,
        CsvColumnKey::CurrencyExponent,
        CsvColumnKey::Notes,
        CsvColumnKey::SpentAt,
        CsvColumnKey::Tags,
    ]
    .into_iter()
    .map(|key| CsvColumnConfig {
        key,
        header: key.default_header().into(),
        tags_as_ids: false,
        amount_minor_divided: false,
        spent_at_date_only: false,
    })
    .collect()
}

fn divide_minor_by_exponent(amount_minor: u64, exponent: u32) -> String {
    let scale = exponent as usize;
    if scale == 0 {
        return amount_minor.to_string();
    }

    let mut digits = amount_minor.to_string();
    if digits.len() <= scale {
        digits = format!("{}{}", "0".repeat(scale + 1 - digits.len()), digits);
    }
    let split = digits.len() - scale;
    format!("{}.{}", &digits[..split], &digits[split..])
}

fn spent_at_yyyy_mm_dd(spent_at: &str) -> String {
    if let Ok(dt) = DateTime::parse_from_rfc3339(spent_at) {
        return dt.format("%Y/%m/%d").to_string();
    }
    if let Ok(date) = NaiveDate::parse_from_str(spent_at, "%Y-%m-%d") {
        return date.format("%Y/%m/%d").to_string();
    }
    if NaiveDate::parse_from_str(spent_at, "%Y/%m/%d").is_ok() {
        return spent_at.to_string();
    }
    spent_at.to_string()
}

fn normalize_spent_at_date(spent_at: &str) -> Result<String, String> {
    let value = spent_at.trim();
    if value.is_empty() {
        return Err("spent_at is required".into());
    }
    if DateTime::parse_from_rfc3339(value).is_ok() {
        return Ok(value.to_string());
    }
    for format in ["%Y-%m-%d", "%Y/%m/%d"] {
        if let Ok(date) = NaiveDate::parse_from_str(value, format) {
            return Ok(date.format("%Y-%m-%d").to_string());
        }
    }
    Err("spent_at must be RFC3339, YYYY-MM-DD, or YYYY/MM/DD".into())
}

fn parse_amount_minor(raw: &str, exponent: u32) -> Result<u64, String> {
    if exponent > 18 {
        return Err("currency_exponent is too large".into());
    }
    let value = raw.trim().trim_start_matches('\u{FEFF}').trim_start_matches('₱').replace(',', "");
    if value.is_empty() {
        return Err("amount_minor is required".into());
    }
    if let Some((whole, fraction)) = value.split_once('.') {
        if fraction.len() > exponent as usize {
            return Err("amount_minor has too many decimal places".into());
        }
        let whole = whole.parse::<u64>().map_err(|_| "amount_minor is invalid".to_string())?;
        let mut fraction = fraction.to_string();
        while fraction.len() < exponent as usize {
            fraction.push('0');
        }
        let fraction = if fraction.is_empty() {
            0
        } else {
            fraction.parse::<u64>().map_err(|_| "amount_minor is invalid".to_string())?
        };
        let scale = 10_u64
            .checked_pow(exponent)
            .ok_or_else(|| "currency_exponent is too large".to_string())?;
        return whole
            .checked_mul(scale)
            .and_then(|n| n.checked_add(fraction))
            .ok_or_else(|| "amount_minor is too large".to_string());
    }
    value.parse::<u64>().map_err(|_| "amount_minor is invalid".into())
}

/// Quote a field if it contains a comma, quote, CR, or LF; internal quotes are
/// doubled (`"` → `""`), per RFC 4180.
pub fn escape_field(s: &str) -> String {
    if s.contains(['"', ',', '\n', '\r']) {
        format!("\"{}\"", s.replace('"', "\"\""))
    } else {
        s.to_string()
    }
}

/// Render expenses as a CSV document (header row + one row per expense).
pub fn expenses_to_csv(rows: &[ExpenseRecord]) -> String {
    expenses_to_csv_with_columns(rows, &default_columns()).expect("default CSV columns are valid")
}

/// Render expenses as a CSV document with caller-selected columns and headers.
pub fn expenses_to_csv_with_columns(
    rows: &[ExpenseRecord],
    columns: &[CsvColumnConfig],
) -> Result<String, String> {
    if columns.is_empty() {
        return Err("select at least one CSV column".into());
    }

    let mut out = String::new();
    out.push_str(
        &columns
            .iter()
            .map(|c| {
                let header = c.header.trim();
                escape_field(if header.is_empty() {
                    c.key.default_header()
                } else {
                    header
                })
            })
            .collect::<Vec<_>>()
            .join(","),
    );
    out.push_str("\r\n");
    for e in rows {
        let line = columns
            .iter()
            .map(|c| escape_field(&c.key.value(e, c)))
            .collect::<Vec<_>>()
            .join(",");
        out.push_str(&line);
        out.push_str("\r\n");
    }
    Ok(out)
}

pub fn expenses_from_csv(input: &str) -> Result<Vec<CsvImportExpense>, String> {
    let rows = parse_csv(input)?;
    let headers = rows.first().ok_or_else(|| "CSV is empty".to_string())?;
    let amount_idx = header_index(headers, "amount_minor")?;
    let spent_at_idx = header_index(headers, "spent_at")?;
    let tags_idx = header_index(headers, "tags")?;
    let notes_idx = optional_header_index(headers, "notes");
    let exponent_idx = optional_header_index(headers, "currency_exponent");

    let mut expenses = Vec::new();
    for (row_index, row) in rows.iter().enumerate().skip(1) {
        if row.iter().all(|field| field.trim().is_empty()) {
            continue;
        }
        let line = row_index + 1;
        let exponent = match field(row, exponent_idx).filter(|v| !v.trim().is_empty()) {
            Some(raw) => raw
                .trim()
                .parse::<u32>()
                .map_err(|_| format!("line {line}: currency_exponent is invalid"))?,
            None => CURRENCY_EXPONENT,
        };
        let amount_minor = parse_amount_minor(field_required(row, amount_idx, "amount_minor", line)?, exponent)
            .map_err(|e| format!("line {line}: {e}"))?;
        let spent_at = normalize_spent_at_date(field_required(row, spent_at_idx, "spent_at", line)?)
            .map_err(|e| format!("line {line}: {e}"))?;
        let tags = field(row, Some(tags_idx))
            .unwrap_or_default()
            .split(',')
            .map(str::trim)
            .filter(|tag| !tag.is_empty())
            .map(str::to_string)
            .collect();
        let notes = field(row, notes_idx).unwrap_or_default().trim().to_string();

        expenses.push(CsvImportExpense {
            amount_minor,
            notes,
            spent_at,
            tags,
        });
    }
    Ok(expenses)
}

fn header_index(headers: &[String], name: &str) -> Result<usize, String> {
    optional_header_index(headers, name).ok_or_else(|| format!("CSV requires '{name}' column"))
}

fn optional_header_index(headers: &[String], name: &str) -> Option<usize> {
    headers
        .iter()
        .position(|header| header.trim().trim_start_matches('\u{FEFF}').eq_ignore_ascii_case(name))
}

fn field(row: &[String], index: Option<usize>) -> Option<&str> {
    index.and_then(|i| row.get(i).map(String::as_str))
}

fn field_required<'a>(row: &'a [String], index: usize, name: &str, line: usize) -> Result<&'a str, String> {
    row.get(index)
        .map(String::as_str)
        .filter(|value| !value.trim().is_empty())
        .ok_or_else(|| format!("line {line}: {name} is required"))
}

fn parse_csv(input: &str) -> Result<Vec<Vec<String>>, String> {
    let mut rows = Vec::new();
    let mut row = Vec::new();
    let mut field = String::new();
    let mut chars = input.chars().peekable();
    let mut in_quotes = false;
    let mut saw_any = false;

    while let Some(ch) = chars.next() {
        saw_any = true;
        match ch {
            '"' if in_quotes && chars.peek() == Some(&'"') => {
                field.push('"');
                chars.next();
            }
            '"' => in_quotes = !in_quotes,
            ',' if !in_quotes => {
                row.push(std::mem::take(&mut field));
            }
            '\r' if !in_quotes => {
                if chars.peek() == Some(&'\n') {
                    chars.next();
                }
                row.push(std::mem::take(&mut field));
                rows.push(std::mem::take(&mut row));
            }
            '\n' if !in_quotes => {
                row.push(std::mem::take(&mut field));
                rows.push(std::mem::take(&mut row));
            }
            _ => field.push(ch),
        }
    }

    if in_quotes {
        return Err("CSV has an unterminated quoted field".into());
    }
    if saw_any && (!field.is_empty() || !row.is_empty()) {
        row.push(field);
        rows.push(row);
    }
    Ok(rows)
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::models::Tag;

    fn col(key: CsvColumnKey, header: &str) -> CsvColumnConfig {
        CsvColumnConfig {
            key,
            header: header.into(),
            tags_as_ids: false,
            amount_minor_divided: false,
            spent_at_date_only: false,
        }
    }

    #[test]
    fn escapes_special_characters() {
        assert_eq!(escape_field("plain"), "plain");
        assert_eq!(escape_field("a,b"), "\"a,b\"");
        assert_eq!(escape_field("she said \"hi\""), "\"she said \"\"hi\"\"\"");
        assert_eq!(escape_field("line1\nline2"), "\"line1\nline2\"");
    }

    #[test]
    fn grouped_amount_is_quoted() {
        // "₱1,234.56" contains a comma → must be quoted.
        assert_eq!(escape_field("₱1,234.56"), "\"₱1,234.56\"");
    }

    #[test]
    fn renders_row_with_headers_and_tags() {
        let rec = ExpenseRecord {
            id: 1,
            amount_minor: 123456,
            currency_code: "PHP".into(),
            currency_exponent: 2,
            notes: "he said \"great\"".into(), // quote → escaped
            spent_at: "2026-07-07T20:00:00+08:00".into(),
            created_at: "2026-07-07T20:00:00+08:00".into(),
            updated_at: "2026-07-07T20:00:00+08:00".into(),
            tags: vec![
                Tag { id: 3, name: "Eating Out".into(), color: "#FF9500".into(), category: "Food".into(), is_transfer: false },
                Tag { id: 27, name: "Date".into(), color: "#AF52DE".into(), category: "Shopping".into(), is_transfer: false },
            ],
            amount_display: "₱1,234.56".into(),
        };
        let csv = expenses_to_csv(&[rec]);
        let lines: Vec<&str> = csv.lines().collect();
        assert_eq!(lines[0], "id,amount_display,amount_minor,currency_code,currency_exponent,notes,spent_at,tags");
        assert!(lines[1].contains("\"he said \"\"great\"\"\""));
        assert!(lines[1].contains("\"₱1,234.56\""));
        assert!(lines[1].contains("\"Eating Out, Date\"")); // tags joined + quoted
    }

    #[test]
    fn renders_selected_columns_with_custom_headers() {
        let rec = ExpenseRecord {
            id: 1,
            amount_minor: 123456,
            currency_code: "PHP".into(),
            currency_exponent: 2,
            notes: "he said \"great\"".into(),
            spent_at: "2026-07-07T20:00:00+08:00".into(),
            created_at: "2026-07-07T20:00:00+08:00".into(),
            updated_at: "2026-07-07T20:00:00+08:00".into(),
            tags: vec![],
            amount_display: "₱1,234.56".into(),
        };

        let csv = expenses_to_csv_with_columns(
            &[rec],
            &[
                col(CsvColumnKey::SpentAt, "Date"),
                col(CsvColumnKey::AmountDisplay, "Amount, PHP"),
                col(CsvColumnKey::Notes, "Memo"),
            ],
        )
        .unwrap();
        let lines: Vec<&str> = csv.lines().collect();

        assert_eq!(lines[0], "Date,\"Amount, PHP\",Memo");
        assert_eq!(
            lines[1],
            "2026-07-07T20:00:00+08:00,\"₱1,234.56\",\"he said \"\"great\"\"\""
        );
    }

    #[test]
    fn renders_tag_ids_when_requested() {
        let rec = ExpenseRecord {
            id: 1,
            amount_minor: 123456,
            currency_code: "PHP".into(),
            currency_exponent: 2,
            notes: String::new(),
            spent_at: "2026-07-07T20:00:00+08:00".into(),
            created_at: "2026-07-07T20:00:00+08:00".into(),
            updated_at: "2026-07-07T20:00:00+08:00".into(),
            tags: vec![
                Tag { id: 3, name: "Eating Out".into(), color: "#FF9500".into(), category: "Food".into(), is_transfer: false },
                Tag { id: 27, name: "Date".into(), color: "#AF52DE".into(), category: "Shopping".into(), is_transfer: false },
            ],
            amount_display: "₱1,234.56".into(),
        };
        let mut tags = col(CsvColumnKey::Tags, "tags");
        tags.tags_as_ids = true;

        let csv = expenses_to_csv_with_columns(&[rec], &[tags]).unwrap();
        let lines: Vec<&str> = csv.lines().collect();

        assert_eq!(lines[0], "tags");
        assert_eq!(lines[1], "\"3,27\"");
    }

    #[test]
    fn renders_amount_minor_divided_by_currency_exponent_when_requested() {
        let rec = ExpenseRecord {
            id: 1,
            amount_minor: 5,
            currency_code: "PHP".into(),
            currency_exponent: 2,
            notes: String::new(),
            spent_at: "2026-07-07T20:00:00+08:00".into(),
            created_at: "2026-07-07T20:00:00+08:00".into(),
            updated_at: "2026-07-07T20:00:00+08:00".into(),
            tags: vec![],
            amount_display: "₱0.05".into(),
        };
        let mut amount = col(CsvColumnKey::AmountMinor, "amount");
        amount.amount_minor_divided = true;

        let csv = expenses_to_csv_with_columns(&[rec], &[amount]).unwrap();
        let lines: Vec<&str> = csv.lines().collect();

        assert_eq!(lines[0], "amount");
        assert_eq!(lines[1], "0.05");
    }

    #[test]
    fn renders_spent_at_as_yyyy_mm_dd_when_requested() {
        let rec = ExpenseRecord {
            id: 1,
            amount_minor: 5,
            currency_code: "PHP".into(),
            currency_exponent: 2,
            notes: String::new(),
            spent_at: "2026-07-07T20:00:00+08:00".into(),
            created_at: "2026-07-07T20:00:00+08:00".into(),
            updated_at: "2026-07-07T20:00:00+08:00".into(),
            tags: vec![],
            amount_display: "₱0.05".into(),
        };
        let mut spent_at = col(CsvColumnKey::SpentAt, "spent_at");
        spent_at.spent_at_date_only = true;

        let csv = expenses_to_csv_with_columns(&[rec], &[spent_at]).unwrap();
        let lines: Vec<&str> = csv.lines().collect();

        assert_eq!(lines[0], "spent_at");
        assert_eq!(lines[1], "2026/07/07");
    }

    #[test]
    fn imports_required_columns_in_any_order_and_ignores_missing_optional_columns() {
        let csv = "tags,spent_at,amount_minor\r\n\"0,3\",2026/07/07,12.34\r\n";

        let rows = expenses_from_csv(csv).unwrap();

        assert_eq!(rows.len(), 1);
        assert_eq!(rows[0].amount_minor, 1234);
        assert_eq!(rows[0].spent_at, "2026-07-07");
        assert_eq!(rows[0].tags, vec!["0".to_string(), "3".to_string()]);
        assert_eq!(rows[0].notes, "");
    }

    #[test]
    fn import_rejects_missing_required_columns() {
        let err = expenses_from_csv("spent_at,amount_minor\r\n2026/07/07,1234\r\n").unwrap_err();

        assert_eq!(err, "CSV requires 'tags' column");
    }

    #[test]
    fn rejects_no_selected_columns() {
        let err = expenses_to_csv_with_columns(&[], &[]).unwrap_err();
        assert_eq!(err, "select at least one CSV column");
    }
}
