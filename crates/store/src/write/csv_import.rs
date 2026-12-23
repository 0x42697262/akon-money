//! CSV import: parse a user-supplied CSV into expenses and insert them all in
//! one transaction, so a bad row rolls the whole import back.

use chrono::{DateTime, Utc};
use rusqlite::Connection;

use crate::constants::{
    BOM_CHAR, CSV_HEADER_AMOUNT_MINOR, CSV_HEADER_CURRENCY_CODE, CSV_HEADER_CURRENCY_EXPONENT, CSV_HEADER_NOTES,
    CSV_HEADER_SPENT_AT, CSV_HEADER_TAGS, DECIMAL_BASE, MAX_CURRENCY_EXPONENT,
};
use crate::currency::{lookup, Currency};
use crate::error::StoreError;
use crate::models::{
    NewExpense, NewTag, Tag, CURRENCY_EXPONENT, CURRENCY_SYMBOL, DEFAULT_TAG_CATEGORY, DEFAULT_TAG_COLOR,
};
use crate::read;
use crate::write;

/// One parsed CSV row, before tag names/ids are resolved.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct CsvImportExpense {
    pub line: usize,
    pub currency: Option<&'static Currency>,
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
    let main = write::currency::main_currency(&tx)?;
    let mut summary = CsvImportSummary { imported: 0, created_tags: 0 };
    for row in rows {
        if let Some(currency) = row.currency.filter(|currency| currency.code != main.code) {
            return Err(StoreError::Validation(format!(
                "line {}: {} rows need an exchange rate; only {} rows can be imported",
                row.line, currency.code, main.code
            )));
        }
        let tag_ids = resolve_tag_ids(&tx, &mut all_tags, &row.tags, &mut summary.created_tags, now)?;
        let expense = NewExpense {
            amount_minor: row.amount_minor,
            notes: row.notes,
            spent_at: row.spent_at,
            tag_ids,
            currency_code: row.currency.map(|currency| currency.code.to_string()),
            ..Default::default()
        };
        write::expenses::create_in(&tx, &expense, now)?;
        summary.imported = summary.imported.saturating_add(1);
    }
    tx.commit()?;
    Ok(summary)
}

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
        let id = match value.parse::<i64>() {
            Ok(id) => existing_tag_id(all_tags, id)?,
            Err(_) => tag_id_for_name(conn, all_tags, value, created, now)?,
        };
        if !tag_ids.contains(&id) {
            tag_ids.push(id);
        }
    }
    Ok(tag_ids)
}

fn existing_tag_id(all_tags: &[Tag], id: i64) -> Result<i64, StoreError> {
    if all_tags.iter().any(|tag| tag.id == id) {
        Ok(id)
    } else {
        Err(StoreError::Validation(format!("unknown tag ID '{id}'")))
    }
}

fn tag_id_for_name(
    conn: &Connection,
    all_tags: &mut Vec<Tag>,
    name: &str,
    created: &mut usize,
    now: DateTime<Utc>,
) -> Result<i64, StoreError> {
    if let Some(tag) = all_tags.iter().find(|tag| tag.name.eq_ignore_ascii_case(name)) {
        return Ok(tag.id);
    }
    let tag = write::tags::create_in(
        conn,
        &NewTag {
            id: None,
            name: name.to_string(),
            color: DEFAULT_TAG_COLOR.to_string(),
            category: DEFAULT_TAG_CATEGORY.to_string(),
            is_transfer: false,
        },
        now,
    )?;
    *created = created.saturating_add(1);
    let id = tag.id;
    all_tags.push(tag);
    Ok(id)
}

/// Parse CSV text into import rows. Requires `amount_minor`, `spent_at` and
/// `tags` columns (any order); `notes` and `currency_exponent` are optional.
pub fn expenses_from_csv(input: &str) -> Result<Vec<CsvImportExpense>, StoreError> {
    let rows = parse_csv(input)?;
    let headers = rows
        .first()
        .ok_or_else(|| StoreError::Validation("CSV is empty".into()))?;
    let amount_idx = header_index(headers, CSV_HEADER_AMOUNT_MINOR)?;
    let spent_at_idx = header_index(headers, CSV_HEADER_SPENT_AT)?;
    let tags_idx = header_index(headers, CSV_HEADER_TAGS)?;
    let notes_idx = optional_header_index(headers, CSV_HEADER_NOTES);
    let exponent_idx = optional_header_index(headers, CSV_HEADER_CURRENCY_EXPONENT);
    let currency_idx = optional_header_index(headers, CSV_HEADER_CURRENCY_CODE);

    let mut expenses = Vec::new();
    for (row_index, row) in rows.iter().enumerate().skip(1) {
        if row.iter().all(|field| field.trim().is_empty()) {
            continue;
        }
        let line = row_index.saturating_add(1);
        let currency = match non_blank(field(row, currency_idx)) {
            Some(code) => Some(
                lookup(code)
                    .ok_or_else(|| StoreError::Validation(format!("line {line}: unknown currency: {code}")))?,
            ),
            None => None,
        };
        let declared_exponent = match non_blank(field(row, exponent_idx)) {
            Some(raw) => Some(raw.parse::<u32>().map_err(|_| {
                StoreError::Validation(format!("line {line}: currency_exponent is invalid"))
            })?),
            None => None,
        };
        let exponent = exponent_for(currency, declared_exponent)
            .map_err(|error| StoreError::Validation(format!("line {line}: {error}")))?;
        let amount_minor =
            parse_amount_minor(field_required(row, amount_idx, CSV_HEADER_AMOUNT_MINOR, line)?, exponent)
                .map_err(|error| StoreError::Validation(format!("line {line}: {error}")))?;
        let spent_at = write::expenses::normalize_spent_at(field_required(row, spent_at_idx, CSV_HEADER_SPENT_AT, line)?)
            .ok_or_else(|| {
                StoreError::Validation(format!("line {line}: spent_at must be RFC3339, YYYY-MM-DD, or YYYY/MM/DD"))
            })?;
        let tags = field(row, Some(tags_idx))
            .unwrap_or_default()
            .split(',')
            .map(str::trim)
            .filter(|tag| !tag.is_empty())
            .map(str::to_string)
            .collect();
        let notes = field(row, notes_idx).unwrap_or_default().trim().to_string();

        expenses.push(CsvImportExpense {
            line,
            currency,
            amount_minor,
            notes,
            spent_at,
            tags,
        });
    }
    Ok(expenses)
}

fn non_blank(value: Option<&str>) -> Option<&str> {
    value.map(str::trim).filter(|value| !value.is_empty())
}

fn exponent_for(currency: Option<&'static Currency>, declared: Option<u32>) -> Result<u32, String> {
    match (currency, declared) {
        (Some(currency), Some(declared)) if declared != currency.exponent => Err(format!(
            "currency_exponent {declared} does not match {} ({})",
            currency.code, currency.exponent
        )),
        (Some(currency), _) => Ok(currency.exponent),
        (None, Some(declared)) => Ok(declared),
        (None, None) => Ok(CURRENCY_EXPONENT),
    }
}

fn parse_amount_minor(raw: &str, exponent: u32) -> Result<u64, String> {
    if exponent > MAX_CURRENCY_EXPONENT {
        return Err("currency_exponent is too large".into());
    }
    let value = raw
        .trim()
        .trim_start_matches(BOM_CHAR)
        .trim_start_matches(CURRENCY_SYMBOL)
        .replace(',', "");
    if value.is_empty() {
        return Err("amount_minor is required".into());
    }
    match value.split_once('.') {
        Some((whole, fraction)) => parse_decimal(whole, fraction, exponent),
        None => value.parse::<u64>().map_err(|_| "amount_minor is invalid".into()),
    }
}

fn parse_decimal(whole: &str, fraction: &str, exponent: u32) -> Result<u64, String> {
    let digits = exponent as usize;
    if fraction.len() > digits {
        return Err("amount_minor has too many decimal places".into());
    }
    let whole = whole.parse::<u64>().map_err(|_| "amount_minor is invalid".to_string())?;
    let padded = format!("{fraction:0<digits$}");
    let fraction = if padded.is_empty() {
        0
    } else {
        padded.parse::<u64>().map_err(|_| "amount_minor is invalid".to_string())?
    };
    let scale = DECIMAL_BASE
        .checked_pow(exponent)
        .ok_or_else(|| "currency_exponent is too large".to_string())?;
    whole
        .checked_mul(scale)
        .and_then(|scaled| scaled.checked_add(fraction))
        .ok_or_else(|| "amount_minor is too large".to_string())
}

fn header_index(headers: &[String], name: &str) -> Result<usize, StoreError> {
    optional_header_index(headers, name)
        .ok_or_else(|| StoreError::Validation(format!("CSV requires '{name}' column")))
}

fn optional_header_index(headers: &[String], name: &str) -> Option<usize> {
    headers
        .iter()
        .position(|header| header.trim().trim_start_matches(BOM_CHAR).eq_ignore_ascii_case(name))
}

fn field(row: &[String], index: Option<usize>) -> Option<&str> {
    index.and_then(|position| row.get(position).map(String::as_str))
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
    use super::*;
    use crate::test_clock::fixed_now;

    fn mem() -> Connection {
        let conn = Connection::open_in_memory().unwrap();
        conn.execute_batch("PRAGMA foreign_keys=ON;").unwrap();
        crate::db::migrate(&conn, fixed_now()).unwrap();
        conn
    }

    fn rate(value: &str) -> Option<crate::models::RateInput> {
        Some(crate::models::RateInput {
            rate: value.into(),
            source: crate::models::RateSource::Manual,
            date: "2026-07-07".into(),
        })
    }

    fn foreign(amount_minor: u64, code: &str, spent_at: &str, rate_value: &str) -> NewExpense {
        NewExpense {
            amount_minor,
            notes: code.into(),
            spent_at: spent_at.into(),
            currency_code: Some(code.into()),
            rate: rate(rate_value),
            ..Default::default()
        }
    }

    fn exported(conn: &Connection) -> String {
        let bytes = crate::read::csv_export::csv_bytes(conn, &crate::read::csv_export::default_columns(), &zone::DeviceZone::parse("Asia/Manila").unwrap()).unwrap();
        String::from_utf8(bytes).unwrap()
    }

    fn with_main(code: &str) -> Connection {
        let mut conn = mem();
        crate::write::app_state::put(&mut conn, crate::currency::MAIN_CURRENCY_KEY, code, fixed_now()).unwrap();
        conn
    }

    fn count(conn: &Connection) -> i64 {
        conn.query_row("SELECT COUNT(*) FROM expenses", [], |row| row.get(0)).unwrap()
    }

    #[test]
    fn exported_usd_and_jpy_rows_are_refused_by_line_instead_of_relabeled_as_the_main_currency() {
        let mut source = mem();
        let peso = NewExpense { amount_minor: 12_345, spent_at: "2026-07-09T12:00:00+08:00".into(), ..Default::default() };
        crate::write::expenses::create(&mut source, &peso, fixed_now()).unwrap();
        crate::write::expenses::create(&mut source, &foreign(2_000, "USD", "2026-07-08T12:00:00+08:00", "56"), fixed_now()).unwrap();
        crate::write::expenses::create(&mut source, &foreign(1_500, "JPY", "2026-07-07T12:00:00+08:00", "0.39"), fixed_now()).unwrap();
        let csv = exported(&source);

        let mut target = mem();
        let rows = expenses_from_csv(&csv).unwrap();
        let err = import_rows_summary(&mut target, rows, fixed_now()).unwrap_err();
        assert_eq!(err.to_string(), "line 3: USD rows need an exchange rate; only PHP rows can be imported");
        assert_eq!(count(&target), 0);

        let jpy_only: String = csv.lines().enumerate().filter(|(index, _)| *index != 1 && *index != 2).map(|(_, line)| format!("{line}\r\n")).collect();
        let err = import_rows_summary(&mut target, expenses_from_csv(&jpy_only).unwrap(), fixed_now()).unwrap_err();
        assert_eq!(err.to_string(), "line 2: JPY rows need an exchange rate; only PHP rows can be imported");
        assert_eq!(count(&target), 0);
    }

    #[test]
    fn exported_rows_in_the_main_currency_round_trip_with_their_currency_and_exponent() {
        for (code, amount_minor, display) in [("JPY", 1_500, "¥1,500"), ("USD", 2_000, "$20.00")] {
            let mut source = with_main(code);
            let row = NewExpense { amount_minor, spent_at: "2026-07-07T12:00:00+08:00".into(), ..Default::default() };
            crate::write::expenses::create(&mut source, &row, fixed_now()).unwrap();

            let mut target = with_main(code);
            import_rows(&mut target, expenses_from_csv(&exported(&source)).unwrap(), fixed_now()).unwrap();

            let imported = &crate::read::expenses::all(&target).unwrap()[0];
            assert_eq!(imported.currency_code, code);
            assert_eq!(imported.amount_minor, i64::try_from(amount_minor).unwrap());
            assert_eq!(imported.amount_display, display);
        }
    }

    #[test]
    fn a_divided_jpy_amount_uses_the_currency_exponent() {
        let mut target = with_main("JPY");
        let rows = expenses_from_csv("tags,spent_at,amount_minor,currency_code\r\n,2026-07-07,1500\r\n").unwrap();
        import_rows(&mut target, rows, fixed_now()).unwrap();
        assert_eq!(crate::read::expenses::all(&target).unwrap()[0].amount_display, "¥1,500");
        let err = expenses_from_csv("tags,spent_at,amount_minor,currency_code\r\n,2026-07-07,15.00,JPY\r\n").unwrap_err();
        assert_eq!(err.to_string(), "line 2: amount_minor has too many decimal places");
    }

    #[test]
    fn unknown_or_mismatched_currencies_are_line_numbered_errors() {
        let err = expenses_from_csv("tags,spent_at,amount_minor,currency_code\r\n,2026-07-07,1.00,PHP\r\n,2026-07-07,1.00,XXX\r\n").unwrap_err();
        assert_eq!(err.to_string(), "line 3: unknown currency: XXX");
        let err = expenses_from_csv("tags,spent_at,amount_minor,currency_code,currency_exponent\r\n,2026-07-07,1500,JPY,2\r\n").unwrap_err();
        assert_eq!(err.to_string(), "line 2: currency_exponent 2 does not match JPY (0)");
    }

    #[test]
    fn spent_at_years_outside_four_digits_are_line_numbered_errors() {
        for (bad, line) in [("+12026-07-08", 3), ("-1/1/1", 3), ("+12026-07-08T12:00:00+08:00", 3), ("10000-01-01", 3), ("+10000-01-01", 3)] {
            let csv = format!("tags,spent_at,amount_minor\r\n,2026-07-07,1.00\r\n,{bad},1.00\r\n");
            let err = expenses_from_csv(&csv).unwrap_err();
            assert_eq!(
                err.to_string(),
                format!("line {line}: spent_at must be RFC3339, YYYY-MM-DD, or YYYY/MM/DD"),
                "{bad}"
            );
        }
        for (bad, line) in [("9999-12-31T23:00:00-05:00", 3), ("0000-01-01T00:00:00+08:00", 3)] {
            let csv = format!("tags,spent_at,amount_minor\r\n,2026-07-07,1.00\r\n,{bad},1.00\r\n");
            let err = expenses_from_csv(&csv).unwrap_err();
            assert_eq!(err.to_string(), format!("line {line}: spent_at must be RFC3339, YYYY-MM-DD, or YYYY/MM/DD"), "{bad}");
        }
        let rows = expenses_from_csv("tags,spent_at,amount_minor\r\n,0000-01-01,1.00\r\n,9999/12/31,1.00\r\n").unwrap();
        assert_eq!(rows.iter().map(|row| row.spent_at.as_str()).collect::<Vec<_>>(), vec!["0000-01-01", "9999-12-31"]);
    }

    #[test]
    fn rows_without_a_currency_code_still_import_as_the_main_currency() {
        let mut target = mem();
        let rows = expenses_from_csv("tags,spent_at,amount_minor,currency_code\r\n,2026-07-07,1.00,\r\n").unwrap();
        import_rows(&mut target, rows, fixed_now()).unwrap();
        let legacy = expenses_from_csv("tags,spent_at,amount_minor\r\n,2026-07-07,2.00\r\n").unwrap();
        import_rows(&mut target, legacy, fixed_now()).unwrap();
        let codes: Vec<String> = crate::read::expenses::all(&target).unwrap().into_iter().map(|row| row.currency_code).collect();
        assert_eq!(codes, vec!["PHP", "PHP"]);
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
        let rows = expenses_from_csv(
            "tags,spent_at,amount_minor\r\n\"daily food, 0, Grocery\",2026/07/07,10.00\r\n",
        )
        .unwrap();

        let imported = import_rows(&mut conn, rows, fixed_now()).unwrap();
        let all = crate::read::expenses::all(&conn).unwrap();

        assert_eq!(imported, 1);
        assert_eq!(all[0].tags.iter().map(|tag| tag.id).collect::<Vec<_>>(), vec![0, 1]);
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
        assert_eq!(all[0].tags.iter().map(|tag| tag.id).collect::<Vec<_>>(), vec![1]);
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
        let count: i64 = conn
            .query_row("SELECT COUNT(*) FROM expenses", [], |row| row.get(0))
            .unwrap();
        assert_eq!(count, 0);
        assert_eq!(crate::read::tags::list(&conn).unwrap().len(), before);
    }

    #[test]
    fn a_date_only_export_of_edge_year_instants_imports_again_in_every_zone() {
        let edges = ["9999-12-31T23:59:59Z", "0000-01-01T00:00:00Z"];
        for zone_id in ["Asia/Manila", "America/New_York", "Pacific/Kiritimati"] {
            let zone = zone::DeviceZone::parse(zone_id).unwrap();
            let mut source = mem();
            for spent_at in edges {
                let expense = NewExpense { amount_minor: 100, spent_at: spent_at.into(), ..Default::default() };
                crate::write::expenses::create(&mut source, &expense, fixed_now()).unwrap();
            }
            let mut columns = crate::read::csv_export::default_columns();
            for column in &mut columns {
                column.spent_at_date_only = true;
            }
            let bytes = crate::read::csv_export::csv_bytes(&source, &columns, &zone).unwrap();
            let text = String::from_utf8(bytes).unwrap();

            let rows = expenses_from_csv(text.trim_start_matches('\u{feff}')).unwrap();
            let mut target = mem();
            import_rows_summary(&mut target, rows, fixed_now()).unwrap();
            let mut dates: Vec<String> =
                crate::read::expenses::all(&target).unwrap().into_iter().map(|row| row.spent_at).collect();
            dates.sort();
            assert_eq!(dates, vec!["0000-01-01", "9999-12-31"], "{zone_id}");
        }
    }
}
