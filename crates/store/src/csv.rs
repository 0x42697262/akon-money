//! CSV export of rendered expenses (RFC 4180 quoting).

use crate::models::ExpenseRecord;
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
                Tag { id: 3, name: "Eating Out".into(), color: "#FF9500".into(), category: "Food".into() },
                Tag { id: 27, name: "Date".into(), color: "#AF52DE".into(), category: "Shopping".into() },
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
                Tag { id: 3, name: "Eating Out".into(), color: "#FF9500".into(), category: "Food".into() },
                Tag { id: 27, name: "Date".into(), color: "#AF52DE".into(), category: "Shopping".into() },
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
    fn rejects_no_selected_columns() {
        let err = expenses_to_csv_with_columns(&[], &[]).unwrap_err();
        assert_eq!(err, "select at least one CSV column");
    }
}
