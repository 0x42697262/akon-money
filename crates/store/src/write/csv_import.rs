//! CSV import: parse a user-supplied CSV into expenses and insert them all in
//! **one transaction** — a bad row rolls the whole import back instead of
//! leaving a partial import behind.

use chrono::{DateTime, NaiveDate, Utc};
use rusqlite::Connection;

use crate::error::StoreError;
use crate::models::{
    NewExpense, NewTag, Tag, CURRENCY_EXPONENT, DEFAULT_TAG_CATEGORY, DEFAULT_TAG_COLOR,
};
use crate::read;
use crate::write;

/// One parsed CSV row, before tag names/ids are resolved.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct CsvImportExpense {
    pub amount_minor: u64,
    pub notes: String,
    pub spent_at: String,
    pub tags: Vec<String>,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub struct CsvImportSummary {
    pub imported: usize,
    pub created_tags: usize,
}

/// Insert every parsed row, resolving tag names/ids against the existing tags.
/// All-or-nothing: any bad row aborts the import.
pub fn import_rows(
    conn: &mut Connection,
    rows: Vec<CsvImportExpense>,
    now: DateTime<Utc>,
) -> Result<usize, StoreError> {
    import_rows_summary(conn, rows, now).map(|summary| summary.imported)
}

/// Like [`import_rows`], but a tag name that does not exist yet is created
/// (category "Custom", default color) in the same transaction. Unknown
/// numeric ids are still an error.
pub fn import_rows_summary(
    conn: &mut Connection,
    rows: Vec<CsvImportExpense>,
    now: DateTime<Utc>,
) -> Result<CsvImportSummary, StoreError> {
    let tx = conn.transaction()?;
    let mut all_tags = read::tags::list(&tx)?;
    let mut summary = CsvImportSummary { imported: 0, created_tags: 0 };
    for row in rows {
        let tag_ids = resolve_tag_ids(&tx, &mut all_tags, &row.tags, &mut summary.created_tags, now)?;
        let expense = NewExpense {
            amount_minor: row.amount_minor,
            notes: row.notes,
            spent_at: row.spent_at,
            tag_ids,
            ..Default::default()
        };
        write::expenses::create_in(&tx, &expense, now)?;
        summary.imported += 1;
    }
    tx.commit()?;
    Ok(summary)
}

/// Resolve CSV tag values — numeric ids or (case-insensitive) names — to tag
/// ids, deduplicated in first-seen order. Missing names become new tags.
fn resolve_tag_ids(
    conn: &Connection,
    all_tags: &mut Vec<Tag>,
    values: &[String],
    created: &mut usize,
    now: DateTime<Utc>,
) -> Result<Vec<i64>, StoreError> {
    let mut tag_ids = Vec::new();
    for value in values {
        let value = value.trim();
        if value.is_empty() {
            continue;
        }
        let id = if let Ok(id) = value.parse::<i64>() {
            if all_tags.iter().any(|tag| tag.id == id) {
                id
            } else {
                return Err(StoreError::Validation(format!("unknown tag ID '{id}'")));
            }
        } else if let Some(tag) = all_tags.iter().find(|tag| tag.name.eq_ignore_ascii_case(value)) {
            tag.id
        } else {
            let tag = write::tags::create_in(
                conn,
                &NewTag {
                    id: None,
                    name: value.to_string(),
                    color: DEFAULT_TAG_COLOR.to_string(),
                    category: DEFAULT_TAG_CATEGORY.to_string(),
                    is_transfer: false,
                },
                now,
            )?;
            *created += 1;
            let id = tag.id;
            all_tags.push(tag);
            id
        };
        if !tag_ids.contains(&id) {
            tag_ids.push(id);
        }
    }
    Ok(tag_ids)
}

/// Parse CSV text into import rows. Requires `amount_minor`, `spent_at` and
/// `tags` columns (any order); `notes` and `currency_exponent` are optional.
pub fn expenses_from_csv(input: &str) -> Result<Vec<CsvImportExpense>, StoreError> {
    let rows = parse_csv(input)?;
    let headers = rows
        .first()
        .ok_or_else(|| StoreError::Validation("CSV is empty".into()))?;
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
            Some(raw) => raw.trim().parse::<u32>().map_err(|_| {
                StoreError::Validation(format!("line {line}: currency_exponent is invalid"))
            })?,
            None => CURRENCY_EXPONENT,
        };
        let amount_minor =
            parse_amount_minor(field_required(row, amount_idx, "amount_minor", line)?, exponent)
                .map_err(|e| StoreError::Validation(format!("line {line}: {e}")))?;
        let spent_at = normalize_spent_at_date(field_required(row, spent_at_idx, "spent_at", line)?)
            .map_err(|e| StoreError::Validation(format!("line {line}: {e}")))?;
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

// ── parsing internals ───────────────────────────────────────────────────────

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
    let value = raw
        .trim()
        .trim_start_matches('\u{FEFF}')
        .trim_start_matches('₱')
        .replace(',', "");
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

fn header_index(headers: &[String], name: &str) -> Result<usize, StoreError> {
    optional_header_index(headers, name)
        .ok_or_else(|| StoreError::Validation(format!("CSV requires '{name}' column")))
}

fn optional_header_index(headers: &[String], name: &str) -> Option<usize> {
    headers
        .iter()
        .position(|header| header.trim().trim_start_matches('\u{FEFF}').eq_ignore_ascii_case(name))
}

fn field(row: &[String], index: Option<usize>) -> Option<&str> {
    index.and_then(|i| row.get(i).map(String::as_str))
}

fn field_required<'a>(
    row: &'a [String],
    index: usize,
    name: &str,
    line: usize,
) -> Result<&'a str, StoreError> {
    row.get(index)
        .map(String::as_str)
        .filter(|value| !value.trim().is_empty())
        .ok_or_else(|| StoreError::Validation(format!("line {line}: {name} is required")))
}

/// Hand-rolled RFC 4180 parser (quotes, doubled quotes, CRLF/LF rows).
fn parse_csv(input: &str) -> Result<Vec<Vec<String>>, StoreError> {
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
        return Err(StoreError::Validation(
            "CSV has an unterminated quoted field".into(),
        ));
    }
    if saw_any && (!field.is_empty() || !row.is_empty()) {
        row.push(field);
        rows.push(row);
    }
    Ok(rows)
}

#[cfg(test)]
mod tests {
    use crate::test_clock::fixed_now;
    use super::*;

    fn mem() -> Connection {
        let conn = Connection::open_in_memory().unwrap();
        conn.execute_batch("PRAGMA foreign_keys=ON;").unwrap();
        crate::db::migrate(&conn, fixed_now()).unwrap();
        conn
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

        assert_eq!(err.to_string(), "CSV requires 'tags' column");
    }

    #[test]
    fn import_rows_resolves_tag_names_and_ids() {
        let mut conn = mem();
        let rows = expenses_from_csv(
            "tags,spent_at,notes,amount_minor\r\n\"0,3\",2026/07/07,Lunch,12.34\r\n",
        )
        .unwrap();

        let imported = import_rows(&mut conn, rows, fixed_now()).unwrap();
        let all = crate::read::expenses::all(&conn).unwrap();

        assert_eq!(imported, 1);
        assert_eq!(all[0].amount_minor, 1234);
        assert_eq!(all[0].spent_at, "2026-07-07");
        assert_eq!(all[0].tags.iter().map(|tag| tag.id).collect::<Vec<_>>(), vec![0, 3]);
    }

    #[test]
    fn import_rows_resolves_tag_names_case_insensitively_and_dedupes() {
        let mut conn = mem();
        // "daily food" (name, wrong case) and "0" (its id) refer to the same
        // tag — the link must be stored once.
        let rows = expenses_from_csv(
            "tags,spent_at,amount_minor\r\n\"daily food, 0, Grocery\",2026/07/07,10.00\r\n",
        )
        .unwrap();

        let imported = import_rows(&mut conn, rows, fixed_now()).unwrap();
        let all = crate::read::expenses::all(&conn).unwrap();

        assert_eq!(imported, 1);
        assert_eq!(all[0].tags.iter().map(|t| t.id).collect::<Vec<_>>(), vec![0, 1]);
    }

    #[test]
    fn import_rows_creates_missing_tag_names_and_links_them() {
        let mut conn = mem();
        let before = crate::read::tags::list(&conn).unwrap().len();
        let rows = expenses_from_csv(
            "tags,spent_at,amount_minor\r\n\"Pet Food, 0\",2026/07/07,10.00\r\npet food,2026/07/08,5.00\r\n",
        )
        .unwrap();

        let summary = import_rows_summary(&mut conn, rows, fixed_now()).unwrap();
        let tags = crate::read::tags::list(&conn).unwrap();
        let created = tags.iter().find(|tag| tag.name == "Pet Food").unwrap();
        let all = crate::read::expenses::all(&conn).unwrap();

        assert_eq!(summary, CsvImportSummary { imported: 2, created_tags: 1 });
        assert_eq!(tags.len(), before + 1);
        assert_eq!(created.category, DEFAULT_TAG_CATEGORY);
        assert_eq!(created.color, DEFAULT_TAG_COLOR);
        assert!(!created.is_transfer);
        for expense in &all {
            assert!(expense.tags.iter().any(|tag| tag.id == created.id));
        }
    }

    #[test]
    fn import_rows_reuses_existing_names_case_insensitively() {
        let mut conn = mem();
        let before = crate::read::tags::list(&conn).unwrap().len();
        let rows =
            expenses_from_csv("tags,spent_at,amount_minor\r\nGROCERY,2026/07/07,10.00\r\n").unwrap();

        let summary = import_rows_summary(&mut conn, rows, fixed_now()).unwrap();
        let all = crate::read::expenses::all(&conn).unwrap();

        assert_eq!(summary, CsvImportSummary { imported: 1, created_tags: 0 });
        assert_eq!(crate::read::tags::list(&conn).unwrap().len(), before);
        assert_eq!(all[0].tags.iter().map(|t| t.id).collect::<Vec<_>>(), vec![1]);
    }

    #[test]
    fn import_rows_still_rejects_unknown_numeric_ids() {
        let mut conn = mem();
        let rows =
            expenses_from_csv("tags,spent_at,amount_minor\r\n9999,2026/07/07,10.00\r\n").unwrap();

        let err = import_rows(&mut conn, rows, fixed_now()).unwrap_err();
        assert_eq!(err.to_string(), "unknown tag ID '9999'");
    }

    #[test]
    fn import_rows_is_all_or_nothing() {
        let mut conn = mem();
        let before = crate::read::tags::list(&conn).unwrap().len();
        let rows = expenses_from_csv(
            "tags,spent_at,amount_minor\r\nBrand New,2026/07/07,10.00\r\n9999,2026/07/08,20.00\r\n",
        )
        .unwrap();

        assert!(import_rows(&mut conn, rows, fixed_now()).is_err());
        let n: i64 = conn
            .query_row("SELECT COUNT(*) FROM expenses", [], |r| r.get(0))
            .unwrap();
        assert_eq!(n, 0);
        assert_eq!(crate::read::tags::list(&conn).unwrap().len(), before);
    }
}
