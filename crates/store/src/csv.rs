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
    Description,
    Notes,
    SpentAt,
    Tags,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct CsvColumnConfig {
    pub key: CsvColumnKey,
    pub header: String,
}

impl CsvColumnKey {
    fn default_header(self) -> &'static str {
        match self {
            Self::Id => "id",
            Self::AmountDisplay => "amount_display",
            Self::AmountMinor => "amount_minor",
            Self::CurrencyCode => "currency_code",
            Self::CurrencyExponent => "currency_exponent",
            Self::Description => "description",
            Self::Notes => "notes",
            Self::SpentAt => "spent_at",
            Self::Tags => "tags",
        }
    }

    fn value(self, e: &ExpenseRecord) -> String {
        match self {
            Self::Id => e.id.to_string(),
            Self::AmountDisplay => e.amount_display.clone(),
            Self::AmountMinor => e.amount_minor.to_string(),
            Self::CurrencyCode => e.currency_code.clone(),
            Self::CurrencyExponent => e.currency_exponent.to_string(),
            Self::Description => e.description.clone(),
            Self::Notes => e.notes.clone(),
            Self::SpentAt => e.spent_at.clone(),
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
        CsvColumnKey::Description,
        CsvColumnKey::Notes,
        CsvColumnKey::SpentAt,
        CsvColumnKey::Tags,
    ]
    .into_iter()
    .map(|key| CsvColumnConfig {
        key,
        header: key.default_header().into(),
    })
    .collect()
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
            .map(|c| escape_field(&c.key.value(e)))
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
            description: "Dinner, with friends".into(), // comma → quoted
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
        assert_eq!(lines[0], "id,amount_display,amount_minor,currency_code,currency_exponent,description,notes,spent_at,tags");
        assert!(lines[1].contains("\"Dinner, with friends\""));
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
            description: "Dinner".into(),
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
                CsvColumnConfig {
                    key: CsvColumnKey::SpentAt,
                    header: "Date".into(),
                },
                CsvColumnConfig {
                    key: CsvColumnKey::AmountDisplay,
                    header: "Amount, PHP".into(),
                },
                CsvColumnConfig {
                    key: CsvColumnKey::Notes,
                    header: "Memo".into(),
                },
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
    fn rejects_no_selected_columns() {
        let err = expenses_to_csv_with_columns(&[], &[]).unwrap_err();
        assert_eq!(err, "select at least one CSV column");
    }
}
