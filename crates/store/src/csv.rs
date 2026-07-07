//! CSV export of rendered expenses (RFC 4180 quoting).

use crate::models::ExpenseRecord;

const HEADERS: &[&str] = &[
    "id",
    "amount_display",
    "amount_minor",
    "currency_code",
    "currency_exponent",
    "description",
    "merchant",
    "notes",
    "spent_at",
    "tags",
];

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
    let mut out = String::new();
    out.push_str(&HEADERS.join(","));
    out.push_str("\r\n");
    for e in rows {
        let tags = e
            .tags
            .iter()
            .map(|t| t.name.as_str())
            .collect::<Vec<_>>()
            .join(", ");
        let fields = [
            e.id.to_string(),
            e.amount_display.clone(),
            e.amount_minor.to_string(),
            e.currency_code.clone(),
            e.currency_exponent.to_string(),
            e.description.clone(),
            e.merchant.clone().unwrap_or_default(),
            e.notes.clone(),
            e.spent_at.clone(),
            tags,
        ];
        let line = fields
            .iter()
            .map(|f| escape_field(f))
            .collect::<Vec<_>>()
            .join(",");
        out.push_str(&line);
        out.push_str("\r\n");
    }
    out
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
            merchant: Some("Max's".into()),
            notes: "he said \"great\"".into(), // quote → escaped
            recurring: false,
            spent_at: "2026-07-07T20:00:00+08:00".into(),
            created_at: "2026-07-07T20:00:00+08:00".into(),
            updated_at: "2026-07-07T20:00:00+08:00".into(),
            tags: vec![
                Tag { id: 3, name: "Eating Out".into(), color: "#FF9500".into() },
                Tag { id: 27, name: "Date".into(), color: "#AF52DE".into() },
            ],
            amount_display: "₱1,234.56".into(),
        };
        let csv = expenses_to_csv(&[rec]);
        let lines: Vec<&str> = csv.lines().collect();
        assert_eq!(lines[0], "id,amount_display,amount_minor,currency_code,currency_exponent,description,merchant,notes,spent_at,tags");
        assert!(lines[1].contains("\"Dinner, with friends\""));
        assert!(lines[1].contains("\"he said \"\"great\"\"\""));
        assert!(lines[1].contains("\"₱1,234.56\""));
        assert!(lines[1].contains("\"Eating Out, Date\"")); // tags joined + quoted
    }
}
