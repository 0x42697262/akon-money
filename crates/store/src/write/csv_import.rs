//! CSV import: parse a user-supplied CSV into expenses and insert them all in
//! one transaction, so a bad row rolls the whole import back.

use chrono::{DateTime, Datelike, NaiveDate, Utc};
use rusqlite::Connection;

use crate::constants::{
    ACCEPTED_BARE_DATE_FORMATS, BARE_DATE_FORMAT, BOM_CHAR, CSV_COMMA, CSV_HEADER_AMOUNT_MINOR,
    CSV_HEADER_CURRENCY_CODE, CSV_HEADER_CURRENCY_EXPONENT, CSV_HEADER_EXCHANGE_RATE, CSV_HEADER_MAIN_AMOUNT,
    CSV_HEADER_MAIN_AMOUNT_MINOR, CSV_HEADER_MAIN_CURRENCY_CODE, CSV_HEADER_NOTES, CSV_HEADER_RATE_DATE,
    CSV_HEADER_RATE_SOURCE, CSV_HEADER_SPENT_AT, CSV_HEADER_TAGS, CSV_IMPORT_SEPARATORS, CSV_MINUS_SIGN, DECIMAL_BASE,
    MAX_CURRENCY_EXPONENT,
};
use crate::currency::{lookup, Currency};
use crate::error::{as_param, ErrorCode, StoreError};
use crate::models::{
    NewExpense, NewTag, RateInput, RateSource, Tag, CURRENCY_EXPONENT, CURRENCY_SYMBOL, DEFAULT_TAG_CATEGORY,
    DEFAULT_TAG_COLOR,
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
    /// The `rate_source` column, even when the row has no `exchange_rate`.
    pub rate_source: Option<RateSource>,
    /// The `exchange_rate`, `rate_source` and `rate_date` columns, when the row has a rate.
    pub rate: Option<RateInput>,
    /// The `main_currency_code` column the exporter wrote.
    pub main_currency: Option<&'static Currency>,
    /// The `main_amount_minor` column the exporter wrote.
    pub main_amount_minor: Option<u64>,
    /// The `main_amount` column (the main amount divided by the main currency's exponent), read
    /// in that exponent when the row is imported.
    pub main_amount_divided: Option<String>,
    /// The amount was written with a minus sign (a row kept from an old backup); `amount_minor` is
    /// its size. Only a main-currency row may be negative.
    pub amount_negative: bool,
    /// The main amount was written with a minus sign; `main_amount_minor` is its size.
    pub main_amount_negative: bool,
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
///
/// A row in another currency than the main one needs its exchange rate, rate
/// source, main amount and main currency; it is created with that rate and the
/// main amount the rate gives must equal the exported one. A main-currency row
/// is refused when its `rate_source` is not `same` or its `main_amount_minor`
/// is not its `amount_minor`. A row whose `main_currency_code` is not the
/// current main currency is refused.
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
        let row = with_divided_main_amount(row, main)?;
        if let Some(row_main) = row.main_currency.filter(|row_main| row_main.code != main.code) {
            return Err(StoreError::Validation(ErrorCode::CsvMainCurrencyMismatch {
                line: as_param(row.line),
                row_main: row_main.code.to_string(),
                main: main.code.to_string(),
            }));
        }
        let rate = match row.currency.filter(|currency| currency.code != main.code) {
            Some(_) if row.amount_negative => {
                return Err(StoreError::Validation(ErrorCode::CsvAmountInvalid { line: as_param(row.line) }));
            }
            Some(currency) => Some(foreign_rate(&row, currency, main)?),
            None => {
                check_main_row(&row, main)?;
                None
            }
        };
        let tag_ids = resolve_tag_ids(&tx, &mut all_tags, &row.tags, &mut summary.created_tags, now)?;
        let expense = NewExpense {
            amount_minor: row.amount_minor,
            notes: row.notes,
            spent_at: row.spent_at,
            tag_ids,
            currency_code: row.currency.map(|currency| currency.code.to_string()),
            rate,
        };
        let mut record = write::expenses::create_in(&tx, &expense, now)?;
        if row.amount_negative {
            record = write::expenses::negate_in(&tx, record.id)?;
        }
        let mismatch = row.main_amount_minor.filter(|expected| {
            expense.rate.is_some() && i64::try_from(*expected).ok() != Some(record.main_amount_minor)
        });
        if let Some(expected) = mismatch {
            return Err(StoreError::Validation(ErrorCode::CsvMainAmountMismatch {
                line: as_param(row.line),
                expected: as_param(expected),
                converted: record.main_amount_minor,
            }));
        }
        summary.imported = summary.imported.saturating_add(1);
    }
    crate::sync::capture::flush(&tx, now)?;
    tx.commit()?;
    Ok(summary)
}

fn with_divided_main_amount(row: CsvImportExpense, main: &'static Currency) -> Result<CsvImportExpense, StoreError> {
    let Some(text) = row.main_amount_divided.as_deref().filter(|_| row.main_amount_minor.is_none()) else {
        return Ok(row);
    };
    let line = as_param(row.line);
    let exponent = row.main_currency.unwrap_or(main).exponent;
    let (negative, size) = signed(text);
    let parsed = parse_amount_minor(size, exponent, line)
        .map_err(|_| StoreError::Validation(ErrorCode::CsvMainAmountInvalid { line }))?;
    Ok(CsvImportExpense { main_amount_minor: Some(parsed), main_amount_negative: negative, ..row })
}

fn check_main_row(row: &CsvImportExpense, main: &'static Currency) -> Result<(), StoreError> {
    let line = as_param(row.line);
    if let Some(source) = row.rate_source.filter(|source| *source != RateSource::Same) {
        return Err(StoreError::Validation(ErrorCode::CsvRateSourceNotForMain {
            line,
            rate_source: source.as_str().to_string(),
            main: main.code.to_string(),
        }));
    }
    let differs = |expected: &u64| *expected != row.amount_minor || row.main_amount_negative != row.amount_negative;
    if let Some(expected) = row.main_amount_minor.filter(differs) {
        return Err(StoreError::Validation(ErrorCode::CsvMainAmountNotAmount {
            line,
            main_amount: signed_param(expected, row.main_amount_negative),
            amount: signed_param(row.amount_minor, row.amount_negative),
            main: main.code.to_string(),
        }));
    }
    Ok(())
}

/// A field's minus sign and the rest of it.
fn signed(raw: &str) -> (bool, &str) {
    let trimmed = raw.trim().trim_start_matches(BOM_CHAR);
    match trimmed.strip_prefix(CSV_MINUS_SIGN) {
        Some(size) => (true, size),
        None => (false, trimmed),
    }
}

fn signed_param(size: u64, negative: bool) -> i64 {
    let value = as_param(size);
    if negative {
        value.saturating_neg()
    } else {
        value
    }
}

fn foreign_rate(
    row: &CsvImportExpense,
    currency: &'static Currency,
    main: &'static Currency,
) -> Result<RateInput, StoreError> {
    let line = as_param(row.line);
    let mut rate = row.rate.clone().ok_or_else(|| {
        StoreError::Validation(ErrorCode::CsvRateRequired {
            line,
            currency: currency.code.to_string(),
            main: main.code.to_string(),
        })
    })?;
    if rate.source == RateSource::Same {
        return Err(StoreError::Validation(ErrorCode::CsvSameSourceForeign { line, main: main.code.to_string() }));
    }
    crate::expression::parse_rate(&rate.rate)
        .map_err(|_| StoreError::Validation(ErrorCode::CsvRateInvalid { line }))?;
    rate.date = calendar_date(&rate.date).ok_or(StoreError::Validation(ErrorCode::CsvRateDateInvalid { line }))?;
    if row.main_amount_minor.is_none() || row.main_currency.is_none() {
        return Err(StoreError::Validation(ErrorCode::CsvMainColumnsRequired {
            line,
            currency: currency.code.to_string(),
        }));
    }
    Ok(rate)
}

fn calendar_date(text: &str) -> Option<String> {
    ACCEPTED_BARE_DATE_FORMATS
        .iter()
        .find_map(|format| NaiveDate::parse_from_str(text.trim(), format).ok())
        .filter(|date| write::expenses::has_four_digit_year(date.year()))
        .map(|date| date.format(BARE_DATE_FORMAT).to_string())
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
        Err(StoreError::Validation(ErrorCode::CsvUnknownTagId { id }))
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
    let headers = rows.first().ok_or(StoreError::Validation(ErrorCode::CsvEmpty))?;
    let amount_idx = header_index(headers, CSV_HEADER_AMOUNT_MINOR)?;
    let spent_at_idx = header_index(headers, CSV_HEADER_SPENT_AT)?;
    let tags_idx = header_index(headers, CSV_HEADER_TAGS)?;
    let notes_idx = optional_header_index(headers, CSV_HEADER_NOTES);
    let exponent_idx = optional_header_index(headers, CSV_HEADER_CURRENCY_EXPONENT);
    let currency_idx = optional_header_index(headers, CSV_HEADER_CURRENCY_CODE);
    let rate_columns = RateColumns {
        rate: optional_header_index(headers, CSV_HEADER_EXCHANGE_RATE),
        source: optional_header_index(headers, CSV_HEADER_RATE_SOURCE),
        date: optional_header_index(headers, CSV_HEADER_RATE_DATE),
        main_amount: optional_header_index(headers, CSV_HEADER_MAIN_AMOUNT_MINOR),
        main_amount_divided: optional_header_index(headers, CSV_HEADER_MAIN_AMOUNT),
        main_currency: optional_header_index(headers, CSV_HEADER_MAIN_CURRENCY_CODE),
    };

    let mut expenses = Vec::new();
    for (row_index, row) in rows.iter().enumerate().skip(1) {
        if row.iter().all(|field| field.trim().is_empty()) {
            continue;
        }
        let line = as_param(row_index.saturating_add(1));
        let currency = match non_blank(field(row, currency_idx)) {
            Some(code) => Some(lookup(code).ok_or_else(|| {
                StoreError::Validation(ErrorCode::CsvUnknownCurrency { line, code: code.to_string() })
            })?),
            None => None,
        };
        let declared_exponent = match non_blank(field(row, exponent_idx)) {
            Some(raw) => {
                Some(raw.parse::<u32>().map_err(|_| StoreError::Validation(ErrorCode::CsvExponentInvalid { line }))?)
            }
            None => None,
        };
        let exponent = exponent_for(currency, declared_exponent, line)?;
        let (amount_negative, amount_size) = signed(field_required(row, amount_idx, CSV_HEADER_AMOUNT_MINOR, line)?);
        let amount_minor = parse_amount_minor(amount_size, exponent, line)?;
        let spent_at =
            write::expenses::normalize_spent_at(field_required(row, spent_at_idx, CSV_HEADER_SPENT_AT, line)?)
                .ok_or(StoreError::Validation(ErrorCode::CsvDateInvalid { line }))?;
        let tags = field(row, Some(tags_idx))
            .unwrap_or_default()
            .split(',')
            .map(str::trim)
            .filter(|tag| !tag.is_empty())
            .map(str::to_string)
            .collect();
        let notes = field(row, notes_idx).unwrap_or_default().trim().to_string();
        let rate_source = rate_source_from(row, &rate_columns, line)?;
        let rate = rate_from(row, &rate_columns, rate_source, line)?;
        let main_currency = match non_blank(field(row, rate_columns.main_currency)) {
            Some(code) => Some(lookup(code).ok_or_else(|| {
                StoreError::Validation(ErrorCode::CsvUnknownMainCurrency { line, code: code.to_string() })
            })?),
            None => None,
        };
        let (main_amount_negative, main_amount_minor) = match non_blank(field(row, rate_columns.main_amount)) {
            Some(raw) => {
                let (negative, size) = signed(raw);
                let parsed = size
                    .parse::<u64>()
                    .map_err(|_| StoreError::Validation(ErrorCode::CsvMainAmountInvalid { line }))?;
                (negative, Some(parsed))
            }
            None => (false, None),
        };

        expenses.push(CsvImportExpense {
            line: row_index.saturating_add(1),
            currency,
            amount_minor,
            notes,
            spent_at,
            tags,
            rate_source,
            rate,
            main_currency,
            main_amount_minor,
            main_amount_divided: non_blank(field(row, rate_columns.main_amount_divided)).map(str::to_string),
            amount_negative,
            main_amount_negative,
        });
    }
    Ok(expenses)
}

struct RateColumns {
    rate: Option<usize>,
    source: Option<usize>,
    date: Option<usize>,
    main_amount: Option<usize>,
    main_amount_divided: Option<usize>,
    main_currency: Option<usize>,
}

fn rate_source_from(row: &[String], columns: &RateColumns, line: i64) -> Result<Option<RateSource>, StoreError> {
    match non_blank(field(row, columns.source)) {
        Some(raw) => RateSource::parse(&raw.to_ascii_lowercase()).map(Some).ok_or_else(|| {
            StoreError::Validation(ErrorCode::CsvUnknownRateSource { line, rate_source: raw.to_string() })
        }),
        None => Ok(None),
    }
}

fn rate_from(
    row: &[String],
    columns: &RateColumns,
    source: Option<RateSource>,
    line: i64,
) -> Result<Option<RateInput>, StoreError> {
    let Some(rate) = non_blank(field(row, columns.rate)) else {
        return Ok(None);
    };
    let source = source.ok_or(StoreError::Validation(ErrorCode::CsvRateSourceRequired { line }))?;
    Ok(Some(RateInput {
        rate: rate.to_string(),
        source,
        date: field(row, columns.date).unwrap_or_default().trim().to_string(),
    }))
}

fn non_blank(value: Option<&str>) -> Option<&str> {
    value.map(str::trim).filter(|value| !value.is_empty())
}

fn exponent_for(currency: Option<&'static Currency>, declared: Option<u32>, line: i64) -> Result<u32, StoreError> {
    match (currency, declared) {
        (Some(currency), Some(declared)) if declared != currency.exponent => {
            Err(StoreError::Validation(ErrorCode::CsvExponentMismatch {
                line,
                declared: i64::from(declared),
                currency: currency.code.to_string(),
                exponent: i64::from(currency.exponent),
            }))
        }
        (Some(currency), _) => Ok(currency.exponent),
        (None, Some(declared)) => Ok(declared),
        (None, None) => Ok(CURRENCY_EXPONENT),
    }
}

fn parse_amount_minor(raw: &str, exponent: u32, line: i64) -> Result<u64, StoreError> {
    if exponent > MAX_CURRENCY_EXPONENT {
        return Err(exponent_too_large(line));
    }
    let value = raw.trim().trim_start_matches(BOM_CHAR).trim_start_matches(CURRENCY_SYMBOL).replace(',', "");
    if value.is_empty() {
        return Err(StoreError::Validation(ErrorCode::CsvFieldRequired {
            line,
            column: CSV_HEADER_AMOUNT_MINOR.to_string(),
        }));
    }
    let invalid = StoreError::Validation(ErrorCode::CsvAmountInvalid { line });
    match value.split_once('.') {
        Some((whole, fraction)) => parse_decimal(whole, fraction, exponent, line),
        None => value.parse::<u64>().map_err(|_| invalid),
    }
}

fn exponent_too_large(line: i64) -> StoreError {
    StoreError::Validation(ErrorCode::CsvExponentTooLarge { line, max: i64::from(MAX_CURRENCY_EXPONENT) })
}

fn parse_decimal(whole: &str, fraction: &str, exponent: u32, line: i64) -> Result<u64, StoreError> {
    let digits = exponent as usize;
    if fraction.len() > digits {
        return Err(StoreError::Validation(ErrorCode::CsvAmountTooPrecise { line, exponent: i64::from(exponent) }));
    }
    let invalid = || StoreError::Validation(ErrorCode::CsvAmountInvalid { line });
    let whole = whole.parse::<u64>().map_err(|_| invalid())?;
    let padded = format!("{fraction:0<digits$}");
    let fraction = if padded.is_empty() { 0 } else { padded.parse::<u64>().map_err(|_| invalid())? };
    let scale = DECIMAL_BASE.checked_pow(exponent).ok_or_else(|| exponent_too_large(line))?;
    whole
        .checked_mul(scale)
        .and_then(|scaled| scaled.checked_add(fraction))
        .ok_or(StoreError::Validation(ErrorCode::CsvAmountTooLarge { line }))
}

fn header_index(headers: &[String], name: &str) -> Result<usize, StoreError> {
    optional_header_index(headers, name)
        .ok_or_else(|| StoreError::Validation(ErrorCode::CsvColumnMissing { column: name.to_string() }))
}

fn optional_header_index(headers: &[String], name: &str) -> Option<usize> {
    headers.iter().position(|header| header.trim().trim_start_matches(BOM_CHAR).eq_ignore_ascii_case(name))
}

fn field(row: &[String], index: Option<usize>) -> Option<&str> {
    index.and_then(|position| row.get(position).map(String::as_str))
}

fn field_required<'a>(row: &'a [String], index: usize, name: &str, line: i64) -> Result<&'a str, StoreError> {
    row.get(index)
        .map(String::as_str)
        .filter(|value| !value.trim().is_empty())
        .ok_or_else(|| StoreError::Validation(ErrorCode::CsvFieldRequired { line, column: name.to_string() }))
}

/// The separator of a file, read from its header line: a separator whose split of the header
/// finds `amount_minor` wins; among those (or, when none does, among all), the one that appears
/// most often outside quotes, comma then semicolon then tab on a tie.
fn separator_of(input: &str) -> char {
    let header = header_line(input);
    let counts = CSV_IMPORT_SEPARATORS.map(|separator| header_fields(header, separator).len());
    let finds_amount = CSV_IMPORT_SEPARATORS.map(|separator| {
        header_fields(header, separator).iter().any(|field| {
            field.trim().trim_start_matches(BOM_CHAR).trim_matches('"').eq_ignore_ascii_case(CSV_HEADER_AMOUNT_MINOR)
        })
    });
    let any_finds = finds_amount.contains(&true);
    CSV_IMPORT_SEPARATORS
        .into_iter()
        .zip(counts)
        .zip(finds_amount)
        .filter(|(_, finds)| *finds || !any_finds)
        .fold((CSV_COMMA, 0), |best, ((separator, count), _)| if count > best.1 { (separator, count) } else { best })
        .0
}

fn header_line(input: &str) -> &str {
    let mut in_quotes = false;
    for (at, ch) in input.char_indices() {
        if ch == '"' {
            in_quotes = !in_quotes;
        } else if !in_quotes && (ch == '\r' || ch == '\n') {
            return input.get(..at).unwrap_or(input);
        }
    }
    input
}

fn header_fields(header: &str, separator: char) -> Vec<&str> {
    let mut fields = Vec::new();
    let mut in_quotes = false;
    let mut start = 0;
    for (at, ch) in header.char_indices() {
        if ch == '"' {
            in_quotes = !in_quotes;
        } else if ch == separator && !in_quotes {
            fields.push(header.get(start..at).unwrap_or_default());
            start = at.saturating_add(ch.len_utf8());
        }
    }
    fields.push(header.get(start..).unwrap_or_default());
    fields
}

fn parse_csv(input: &str) -> Result<Vec<Vec<String>>, StoreError> {
    let separator = separator_of(input);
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
            _ if ch == separator && !in_quotes => {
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
        return Err(StoreError::Validation(ErrorCode::CsvUnterminatedQuote));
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
        let bytes = crate::read::csv_export::csv_bytes(
            conn,
            &crate::read::csv_export::default_columns(),
            &zone::DeviceZone::parse("Asia/Manila").unwrap(),
        )
        .unwrap();
        String::from_utf8(bytes).unwrap()
    }

    const RATE_KEYS: [crate::models::CsvColumnKey; 5] = [
        crate::models::CsvColumnKey::ExchangeRate,
        crate::models::CsvColumnKey::RateSource,
        crate::models::CsvColumnKey::RateDate,
        crate::models::CsvColumnKey::MainAmountMinor,
        crate::models::CsvColumnKey::MainCurrencyCode,
    ];

    fn exported_without(conn: &Connection, dropped: &[crate::models::CsvColumnKey]) -> String {
        let columns: Vec<_> = crate::read::csv_export::default_columns()
            .into_iter()
            .filter(|column| !dropped.contains(&column.key))
            .collect();
        let bytes =
            crate::read::csv_export::csv_bytes(conn, &columns, &zone::DeviceZone::parse("Asia/Manila").unwrap())
                .unwrap();
        String::from_utf8(bytes).unwrap()
    }

    fn exported_without_rates(conn: &Connection) -> String {
        exported_without(conn, &RATE_KEYS)
    }

    fn sourced(rate_value: &str, source: crate::models::RateSource, date: &str) -> Option<crate::models::RateInput> {
        Some(crate::models::RateInput { rate: rate_value.into(), source, date: date.into() })
    }

    fn usd_jpy_and_peso() -> Connection {
        let mut source = mem();
        let peso = NewExpense {
            amount_minor: 12_345,
            notes: "PHP".into(),
            spent_at: "2026-07-09T12:00:00+08:00".into(),
            ..Default::default()
        };
        let dollar = NewExpense {
            rate: sourced("63.813", crate::models::RateSource::Ecb, "2026-07-07"),
            ..foreign(2_000, "USD", "2026-07-08T12:00:00+08:00", "63.813")
        };
        let yen = NewExpense {
            rate: sourced("0.39875", crate::models::RateSource::EcbProvisional, "2026-07-07"),
            ..foreign(1_500, "JPY", "2026-07-07T23:30:00-05:00", "0.39875")
        };
        for expense in [peso, dollar, yen] {
            crate::write::expenses::create(&mut source, &expense, fixed_now()).unwrap();
        }
        source
    }

    type Kept = (String, i64, i64, String, String, String, String, String);

    fn kept(conn: &Connection) -> Vec<Kept> {
        let mut rows: Vec<Kept> = crate::read::expenses::all(conn)
            .unwrap()
            .into_iter()
            .map(|row| {
                (
                    row.currency_code,
                    row.amount_minor,
                    row.main_amount_minor,
                    row.main_currency_code,
                    row.exchange_rate,
                    row.rate_source,
                    row.rate_date,
                    row.spent_at,
                )
            })
            .collect();
        rows.sort();
        rows
    }

    fn import_text(conn: &mut Connection, csv: &str) -> Result<CsvImportSummary, StoreError> {
        import_rows_summary(conn, expenses_from_csv(csv.trim_start_matches(BOM_CHAR))?, fixed_now())
    }

    #[test]
    fn exported_usd_and_jpy_rows_round_trip_with_their_rate_and_main_amount() {
        let source = usd_jpy_and_peso();
        let mut target = mem();

        let summary = import_text(&mut target, &exported(&source)).unwrap();

        assert_eq!(summary.imported, 3);
        assert_eq!(kept(&target), kept(&source));
        let yen = kept(&target).into_iter().find(|row| row.0 == "JPY").unwrap();
        assert_eq!((yen.2, yen.4.as_str(), yen.5.as_str()), (59_813, "0.39875", "ecb_provisional"));
    }

    #[test]
    fn importing_rows_with_rates_leaves_the_saved_rates_unchanged() {
        let source = usd_jpy_and_peso();
        let mut target = mem();
        let saved = crate::models::RateInput {
            rate: "60".into(),
            source: crate::models::RateSource::Manual,
            date: "2026-07-07".into(),
        };
        crate::write::currency::remember_rate(&target, "USD", "PHP", &saved, fixed_now()).unwrap();
        let before = crate::read::currency::list_rates(&target).unwrap();

        import_text(&mut target, &exported(&source)).unwrap();

        assert_eq!(count(&target), 3);
        assert_eq!(crate::read::currency::list_rates(&target).unwrap(), before);
        assert_eq!(before.len(), 1);
    }

    #[test]
    fn rows_exported_with_the_rate_columns_moved_and_the_amount_divided_still_round_trip() {
        let source = usd_jpy_and_peso();
        let mut columns = crate::read::csv_export::default_columns();
        columns.reverse();
        for column in &mut columns {
            column.amount_minor_divided = true;
        }
        let bytes =
            crate::read::csv_export::csv_bytes(&source, &columns, &zone::DeviceZone::parse("Asia/Manila").unwrap())
                .unwrap();
        let mut target = mem();

        import_text(&mut target, &String::from_utf8(bytes).unwrap()).unwrap();

        assert_eq!(kept(&target), kept(&source));
    }

    #[test]
    fn a_csv_with_the_old_default_columns_still_imports_as_main_currency_rows() {
        let csv = "id,amount_display,amount_minor,currency_code,currency_exponent,notes,spent_at,tags\r\n\
                   7,\"₱1,234.56\",123456,PHP,2,Lunch,2026-07-07T12:00:00+08:00,\"Grocery, Pet Food\"\r\n";
        let mut target = mem();

        let summary = import_text(&mut target, csv).unwrap();

        assert_eq!(summary, CsvImportSummary { imported: 1, created_tags: 1 });
        let row = &crate::read::expenses::all(&target).unwrap()[0];
        assert_eq!(
            (row.amount_minor, row.main_amount_minor, row.main_currency_code.as_str()),
            (123_456, 123_456, "PHP")
        );
        assert_eq!((row.exchange_rate.as_str(), row.rate_source.as_str(), row.rate_date.as_str()), ("1", "same", ""));
    }

    #[test]
    fn a_main_amount_that_differs_from_the_rate_conversion_is_refused() {
        let csv = exported(&usd_jpy_and_peso()).replace(",127626,PHP", ",127627,PHP");
        let mut target = mem();

        let err = import_text(&mut target, &csv).unwrap_err();

        assert_eq!(
            err.code(),
            crate::error::ErrorCode::CsvMainAmountMismatch { line: 4, expected: 127_627, converted: 127_626 }
        );
        assert_eq!(err.to_string(), "line 4: main_amount_minor does not match the exchange rate");
        assert_eq!(count(&target), 0);
    }

    #[test]
    fn an_unknown_rate_source_is_refused() {
        let csv = exported(&usd_jpy_and_peso()).replace(",ecb,", ",bank,");

        let err = expenses_from_csv(csv.trim_start_matches(BOM_CHAR)).unwrap_err();

        assert_eq!(err.to_string(), "line 4: unknown rate_source: bank");
    }

    #[test]
    fn rate_sources_and_currency_codes_are_read_case_insensitively() {
        let csv = exported(&usd_jpy_and_peso()).replace(",ecb,", ",ECB,").replace(",PHP\r\n", ",php\r\n");
        let mut target = mem();

        import_text(&mut target, &csv).unwrap();

        assert_eq!(kept(&target), kept(&usd_jpy_and_peso()));
    }

    #[test]
    fn a_foreign_row_needs_a_usable_rate_source_rate_and_main_amount() {
        let header = "tags,spent_at,amount_minor,currency_code,exchange_rate,rate_source,rate_date,main_amount_minor,main_currency_code";
        for (row, message) in [
            (
                ",2026-07-07,20.00,USD,63.813,,2026-07-07,127626,PHP",
                "line 2: rate_source is required with an exchange_rate",
            ),
            (
                ",2026-07-07,20.00,USD,63.813,same,2026-07-07,127626,PHP",
                "line 2: rate_source 'same' is only for PHP rows",
            ),
            (",2026-07-07,20.00,USD,abc,manual,2026-07-07,127626,PHP", "line 2: exchange_rate is invalid"),
            (
                ",2026-07-07,20.00,USD,63.813,manual,2026-07-07,,PHP",
                "line 2: USD rows with an exchange_rate need main_amount_minor and main_currency_code",
            ),
            (
                ",2026-07-07,20.00,USD,63.813,manual,2026-07-07,127626,",
                "line 2: USD rows with an exchange_rate need main_amount_minor and main_currency_code",
            ),
            (",2026-07-07,20.00,USD,63.813,manual,2026-07-07,1276.26,PHP", "line 2: main_amount_minor is invalid"),
            (",2026-07-07,20.00,USD,63.813,manual,2026-07-07,127626,XXX", "line 2: unknown main_currency_code: XXX"),
            (
                ",2026-07-07,20.00,USD,,manual,2026-07-07,127626,PHP",
                "line 2: USD rows need an exchange rate; only PHP rows can be imported",
            ),
        ] {
            let mut target = mem();
            let err = import_text(&mut target, &format!("{header}\r\n{row}\r\n")).unwrap_err();
            assert_eq!(err.to_string(), message, "{row}");
            assert_eq!(count(&target), 0, "{row}");
        }
    }

    #[test]
    fn a_foreign_row_needs_a_calendar_rate_date_so_the_app_can_read_it_back() {
        let header = "tags,spent_at,amount_minor,currency_code,exchange_rate,rate_source,rate_date,main_amount_minor,main_currency_code";
        for rate_date in ["", "7/7/2026", "2026-02-30", "+12026-07-07", "2026-07-07T00:00:00Z"] {
            let mut target = mem();
            let csv = format!("{header}\r\n,2026-07-07,20.00,USD,63.813,ecb_provisional,{rate_date},127626,PHP\r\n");
            let err = import_text(&mut target, &csv).unwrap_err();
            assert_eq!(err.to_string(), "line 2: rate_date must be YYYY-MM-DD or YYYY/MM/DD", "{rate_date}");
            assert_eq!(count(&target), 0, "{rate_date}");
        }
        let mut target = mem();
        import_text(
            &mut target,
            &format!("{header}\r\n,2026-07-07,20.00,USD,63.813,ecb_provisional,2026/07/06,127626,PHP\r\n"),
        )
        .unwrap();
        assert_eq!(crate::read::currency::provisional_needs(&target).unwrap()[0].rate_date, "2026-07-06");
    }

    #[test]
    fn rows_from_another_main_currency_are_refused_before_anything_is_imported() {
        let mut source = with_main("USD");
        let dollar =
            NewExpense { amount_minor: 2_000, spent_at: "2026-07-07T12:00:00+08:00".into(), ..Default::default() };
        crate::write::expenses::create(&mut source, &dollar, fixed_now()).unwrap();
        crate::write::expenses::create(
            &mut source,
            &foreign(10_000, "PHP", "2026-07-08T12:00:00+08:00", "0.0175"),
            fixed_now(),
        )
        .unwrap();
        let csv = exported(&source);

        for (rows, line) in [
            (csv.clone(), 2),
            (
                csv.lines()
                    .enumerate()
                    .filter(|(index, _)| *index != 2)
                    .map(|(_, text)| format!("{text}\r\n"))
                    .collect(),
                2,
            ),
        ] {
            let mut target = mem();
            let err = import_text(&mut target, &rows).unwrap_err();
            assert_eq!(
                err.to_string(),
                format!("line {line}: main_currency_code USD does not match the main currency PHP; switch the main currency before importing")
            );
            assert_eq!(count(&target), 0);
        }
    }

    #[test]
    fn main_currency_rows_with_rate_source_same_and_equal_amounts_import_as_today() {
        let header = "tags,spent_at,amount_minor,currency_code,exchange_rate,rate_source,rate_date,main_amount_minor,main_currency_code";
        let mut target = mem();

        import_text(
            &mut target,
            &format!("{header}\r\n,2026-07-07,12.34,PHP,56,same,2026-07-07,1234,PHP\r\n,2026-07-08,1.00,,,,,,\r\n"),
        )
        .unwrap();

        let rows: Vec<(i64, i64, String)> = crate::read::expenses::all(&target)
            .unwrap()
            .into_iter()
            .map(|row| (row.amount_minor, row.main_amount_minor, row.rate_source))
            .collect();
        assert_eq!(rows, vec![(100, 100, "same".to_string()), (1_234, 1_234, "same".to_string())]);
    }

    #[test]
    fn foreign_rows_exported_without_currency_code_are_refused_instead_of_relabeled() {
        let source = usd_jpy_and_peso();
        let csv = exported_without(&source, &[crate::models::CsvColumnKey::CurrencyCode]);
        let mut target = mem();

        let err = import_text(&mut target, &csv).unwrap_err();

        assert_eq!(
            err.to_string(),
            "line 3: rate_source ecb_provisional does not fit a PHP row; check its currency_code"
        );
        assert_eq!(count(&target), 0);
    }

    #[test]
    fn a_main_currency_row_that_contradicts_its_rate_columns_is_refused() {
        let header = "tags,spent_at,amount_minor,currency_code,exchange_rate,rate_source,rate_date,main_amount_minor,main_currency_code";
        for (row, message) in [
            (
                ",2026-07-07,12.34,PHP,1,same,,999,PHP",
                "line 2: main_amount_minor does not match amount_minor of a PHP row; check its currency_code",
            ),
            (
                ",2026-07-07,20.00,,63.813,ecb,2026-07-07,127626,PHP",
                "line 2: rate_source ecb does not fit a PHP row; check its currency_code",
            ),
            (
                ",2026-07-07,12.34,,,manual,,,",
                "line 2: rate_source manual does not fit a PHP row; check its currency_code",
            ),
            (
                ",2026-07-07,12.34,,,,,1235,",
                "line 2: main_amount_minor does not match amount_minor of a PHP row; check its currency_code",
            ),
        ] {
            let mut target = mem();
            let csv = format!("{header}\r\n,2026-07-06,1.00,PHP,1,same,,100,PHP\r\n{row}\r\n");
            let err = import_text(&mut target, &csv).unwrap_err();
            assert_eq!(err.to_string(), message.replace("line 2", "line 3"), "{row}");
            assert_eq!(count(&target), 0, "{row}");
        }
    }

    #[test]
    fn an_old_csv_without_rate_columns_or_currency_code_still_imports_as_main_currency_rows() {
        let source = usd_jpy_and_peso();
        let mut dropped = RATE_KEYS.to_vec();
        dropped.push(crate::models::CsvColumnKey::CurrencyCode);
        let mut target = mem();

        let summary = import_text(&mut target, &exported_without(&source, &dropped)).unwrap();

        assert_eq!(summary.imported, 3);
        let codes: Vec<String> =
            crate::read::expenses::all(&target).unwrap().into_iter().map(|row| row.currency_code).collect();
        assert_eq!(codes, vec!["PHP", "PHP", "PHP"]);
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
        let peso =
            NewExpense { amount_minor: 12_345, spent_at: "2026-07-09T12:00:00+08:00".into(), ..Default::default() };
        crate::write::expenses::create(&mut source, &peso, fixed_now()).unwrap();
        crate::write::expenses::create(
            &mut source,
            &foreign(2_000, "USD", "2026-07-08T12:00:00+08:00", "56"),
            fixed_now(),
        )
        .unwrap();
        crate::write::expenses::create(
            &mut source,
            &foreign(1_500, "JPY", "2026-07-07T12:00:00+08:00", "0.39"),
            fixed_now(),
        )
        .unwrap();
        let csv = exported_without_rates(&source);

        let mut target = mem();
        let rows = expenses_from_csv(&csv).unwrap();
        let err = import_rows_summary(&mut target, rows, fixed_now()).unwrap_err();
        assert_eq!(err.to_string(), "line 3: USD rows need an exchange rate; only PHP rows can be imported");
        assert_eq!(count(&target), 0);

        let jpy_only: String = csv
            .lines()
            .enumerate()
            .filter(|(index, _)| *index != 1 && *index != 2)
            .map(|(_, line)| format!("{line}\r\n"))
            .collect();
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
        let err =
            expenses_from_csv("tags,spent_at,amount_minor,currency_code\r\n,2026-07-07,15.00,JPY\r\n").unwrap_err();
        assert_eq!(err.to_string(), "line 2: amount_minor has too many decimal places");
    }

    #[test]
    fn unknown_or_mismatched_currencies_are_line_numbered_errors() {
        let err = expenses_from_csv(
            "tags,spent_at,amount_minor,currency_code\r\n,2026-07-07,1.00,PHP\r\n,2026-07-07,1.00,XXX\r\n",
        )
        .unwrap_err();
        assert_eq!(err.to_string(), "line 3: unknown currency: XXX");
        let err = expenses_from_csv(
            "tags,spent_at,amount_minor,currency_code,currency_exponent\r\n,2026-07-07,1500,JPY,2\r\n",
        )
        .unwrap_err();
        assert_eq!(err.to_string(), "line 2: currency_exponent 2 does not match JPY (0)");
    }

    #[test]
    fn spent_at_years_outside_four_digits_are_line_numbered_errors() {
        for (bad, line) in [
            ("+12026-07-08", 3),
            ("-1/1/1", 3),
            ("+12026-07-08T12:00:00+08:00", 3),
            ("10000-01-01", 3),
            ("+10000-01-01", 3),
        ] {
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
            assert_eq!(
                err.to_string(),
                format!("line {line}: spent_at must be RFC3339, YYYY-MM-DD, or YYYY/MM/DD"),
                "{bad}"
            );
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
        let codes: Vec<String> =
            crate::read::expenses::all(&target).unwrap().into_iter().map(|row| row.currency_code).collect();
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
        let rows = expenses_from_csv("tags,spent_at,notes,amount_minor\r\n\"0,3\",2026/07/07,Lunch,12.34\r\n").unwrap();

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
        let rows =
            expenses_from_csv("tags,spent_at,amount_minor\r\n\"daily food, 0, Grocery\",2026/07/07,10.00\r\n").unwrap();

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
        let rows = expenses_from_csv("tags,spent_at,amount_minor\r\nGROCERY,2026/07/07,10.00\r\n").unwrap();

        let summary = import_rows_summary(&mut conn, rows, fixed_now()).unwrap();
        let all = crate::read::expenses::all(&conn).unwrap();

        assert_eq!(summary, CsvImportSummary { imported: 1, created_tags: 0 });
        assert_eq!(crate::read::tags::list(&conn).unwrap().len(), before);
        assert_eq!(all[0].tags.iter().map(|tag| tag.id).collect::<Vec<_>>(), vec![1]);
    }

    #[test]
    fn import_rows_still_rejects_unknown_numeric_ids() {
        let mut conn = mem();
        let rows = expenses_from_csv("tags,spent_at,amount_minor\r\n9999,2026/07/07,10.00\r\n").unwrap();

        let err = import_rows(&mut conn, rows, fixed_now()).unwrap_err();
        assert_eq!(err.to_string(), "unknown tag ID '9999'");
    }

    #[test]
    fn import_rows_is_all_or_nothing() {
        let mut conn = mem();
        let before = crate::read::tags::list(&conn).unwrap().len();
        let rows =
            expenses_from_csv("tags,spent_at,amount_minor\r\nBrand New,2026/07/07,10.00\r\n9999,2026/07/08,20.00\r\n")
                .unwrap();

        assert!(import_rows(&mut conn, rows, fixed_now()).is_err());
        let count: i64 = conn.query_row("SELECT COUNT(*) FROM expenses", [], |row| row.get(0)).unwrap();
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

    fn columns_of(
        keys: &[crate::models::CsvColumnKey],
        divided: bool,
        date_only: bool,
    ) -> Vec<crate::models::CsvColumnConfig> {
        keys.iter()
            .map(|key| crate::models::CsvColumnConfig {
                key: *key,
                header: String::new(),
                tags_as_ids: false,
                amount_minor_divided: divided && *key == crate::models::CsvColumnKey::AmountMinor,
                spent_at_date_only: date_only && *key == crate::models::CsvColumnKey::SpentAt,
                main_amount_divided: divided && *key == crate::models::CsvColumnKey::MainAmountMinor,
            })
            .collect()
    }

    fn export_with(
        conn: &Connection,
        columns: &[crate::models::CsvColumnConfig],
        separator: crate::models::CsvSeparator,
    ) -> String {
        let bytes = crate::read::csv_export::filtered_csv_bytes(
            conn,
            columns,
            &crate::models::CsvExportFilter::default(),
            separator,
            &zone::DeviceZone::parse("Asia/Manila").unwrap(),
        )
        .unwrap();
        String::from_utf8(bytes).unwrap()
    }

    const SEPARATORS: [crate::models::CsvSeparator; 3] =
        [crate::models::CsvSeparator::Comma, crate::models::CsvSeparator::Semicolon, crate::models::CsvSeparator::Tab];

    #[test]
    fn a_divided_main_amount_is_read_back_in_the_main_currency_exponent() {
        let source = usd_jpy_and_peso();
        let mut columns = crate::read::csv_export::default_columns();
        for column in &mut columns {
            column.amount_minor_divided = true;
            column.main_amount_divided = true;
            column.header.clear();
        }
        let csv = export_with(&source, &columns, crate::models::CsvSeparator::Comma);
        assert!(csv.contains(",main_amount,"), "{csv}");
        let mut target = mem();

        import_text(&mut target, &csv).unwrap();

        assert_eq!(kept(&target), kept(&source));
    }

    #[test]
    fn a_divided_main_amount_that_is_not_a_decimal_of_the_main_currency_is_refused() {
        let header = "tags,spent_at,amount_minor,currency_code,exchange_rate,rate_source,rate_date,main_amount,main_currency_code";
        for row in [
            ",2026-07-07,20.00,USD,63.813,manual,2026-07-07,1276.261,PHP",
            ",2026-07-07,20.00,USD,63.813,manual,2026-07-07,abc,PHP",
        ] {
            let mut target = mem();
            let err = import_text(&mut target, &format!("{header}\r\n{row}\r\n")).unwrap_err();
            assert_eq!(err.to_string(), "line 2: main_amount_minor is invalid", "{row}");
        }
    }

    #[test]
    fn semicolon_and_tab_files_import_like_comma_files() {
        for separator in [";", "\t"] {
            let csv = ["amount_minor", "spent_at", "tags", "notes"].join(separator)
                + "\r\n"
                + &["125.50", "2026-01-05", "\"Coffee, Snacks\"", "a, b"].join(separator)
                + "\r\n";
            let mut target = mem();

            let summary = import_text(&mut target, &csv).unwrap();

            assert_eq!(summary.imported, 1, "{separator:?}");
            let row = crate::read::expenses::all(&target).unwrap().remove(0);
            assert_eq!((row.amount_minor, row.notes.as_str()), (12_550, "a, b"), "{separator:?}");
            assert_eq!(row.tags.len(), 2, "{separator:?}");
        }
    }

    #[test]
    fn every_importable_preset_round_trips_with_every_separator() {
        use crate::models::CsvColumnKey as Key;
        let reimportable = [
            Key::AmountMinor,
            Key::CurrencyCode,
            Key::CurrencyExponent,
            Key::Notes,
            Key::SpentAt,
            Key::Tags,
            Key::ExchangeRate,
            Key::RateSource,
            Key::RateDate,
            Key::MainAmountMinor,
            Key::MainCurrencyCode,
        ];
        let spreadsheet = [Key::SpentAt, Key::Notes, Key::AmountMinor, Key::CurrencyCode, Key::Tags];
        let main_only = [Key::SpentAt, Key::Notes, Key::Tags, Key::MainAmountMinor];
        let mut pesos = mem();
        for (amount, note, spent_at) in
            [(12_345, "Lunch; with \"friends\"", "2026-07-09T12:00:00+08:00"), (99, "Tab\there", "2026-07-10")]
        {
            let expense = NewExpense {
                amount_minor: amount,
                notes: note.into(),
                spent_at: spent_at.into(),
                ..Default::default()
            };
            crate::write::expenses::create(&mut pesos, &expense, fixed_now()).unwrap();
        }
        let source = usd_jpy_and_peso();
        let dated = |conn: &Connection| -> Vec<(String, i64, String, String)> {
            let mut rows: Vec<_> = crate::read::expenses::all(conn)
                .unwrap()
                .into_iter()
                .map(|row| (row.currency_code, row.amount_minor, row.notes, row.spent_at.chars().take(10).collect()))
                .collect();
            rows.sort();
            rows
        };

        for separator in SEPARATORS {
            let mut target = mem();
            import_text(&mut target, &export_with(&source, &columns_of(&reimportable, false, false), separator))
                .unwrap();
            assert_eq!(kept(&target), kept(&source), "re-importable {separator:?}");

            let mut target = mem();
            import_text(&mut target, &export_with(&pesos, &columns_of(&spreadsheet, true, true), separator)).unwrap();
            assert_eq!(dated(&target), dated(&pesos), "spreadsheet {separator:?}");

            let err = import_text(&mut mem(), &export_with(&pesos, &columns_of(&main_only, true, true), separator))
                .unwrap_err();
            assert_eq!(err.to_string(), "CSV requires 'amount_minor' column", "main currency only {separator:?}");
        }
    }

    #[test]
    fn a_tie_between_separators_goes_to_comma_then_semicolon() {
        assert_eq!(separator_of("a,b;c\r\n1,2;3"), ',');
        assert_eq!(separator_of("a;b\tc"), ';');
        assert_eq!(separator_of("a\tb,c;d"), ',');
        assert_eq!(separator_of("alone"), ',');
        assert_eq!(separator_of("\"a;b;c\",d\r\n"), ',');
    }

    #[test]
    fn the_separator_that_finds_amount_minor_wins_over_a_more_frequent_one() {
        let csv = "amount_minor,spent_at,tags,a;b;c;d;e\r\n125.50,2026-01-05,Coffee,x\r\n";
        let mut target = mem();

        assert_eq!(separator_of(csv), ',');
        assert_eq!(import_text(&mut target, csv).unwrap().imported, 1);
        assert_eq!(separator_of("spent_at;tags;amount_minor;x,y,z,w"), ';');
    }

    fn negative_pesos() -> Connection {
        let conn = mem();
        for (amount, spent_at) in [(-5_i64, "2026-07-07T10:00:00+08:00"), (-12_345, "2026-07-08T11:30:00+08:00")] {
            conn.execute(
                "INSERT INTO expenses (amount_minor, notes, spent_at, created_at, updated_at, main_amount_minor)
                 VALUES (?1, 'refund', ?2, '2026-07-07', '2026-07-07', ?1)",
                rusqlite::params![amount, spent_at],
            )
            .unwrap();
        }
        conn
    }

    #[test]
    fn negative_main_currency_rows_round_trip_with_minor_and_divided_amounts() {
        let source = negative_pesos();
        let mut divided = crate::read::csv_export::default_columns();
        for column in &mut divided {
            column.amount_minor_divided = true;
            column.main_amount_divided = true;
            column.header.clear();
        }

        for columns in [crate::read::csv_export::default_columns(), divided] {
            for separator in SEPARATORS {
                let csv = export_with(&source, &columns, separator);
                let mut target = mem();

                import_text(&mut target, &csv).unwrap_or_else(|err| panic!("{err}: {csv}"));

                assert_eq!(kept(&target), kept(&source), "{csv}");
            }
        }
    }

    #[test]
    fn a_negative_amount_needs_the_same_negative_main_amount_and_the_main_currency() {
        let header = "tags,spent_at,amount_minor,currency_code,exchange_rate,rate_source,rate_date,main_amount,main_currency_code";
        for (row, message) in [
            (",2026-07-07,-20.00,USD,63.813,manual,2026-07-07,-1276.26,PHP", "line 2: amount_minor is invalid"),
            (
                ",2026-07-07,-0.05,PHP,1,same,,0.05,PHP",
                "line 2: main_amount_minor does not match amount_minor of a PHP row; check its currency_code",
            ),
        ] {
            let mut target = mem();
            let err = import_text(&mut target, &format!("{header}\r\n{row}\r\n")).unwrap_err();
            assert_eq!(err.to_string(), message, "{row}");
            assert_eq!(count(&target), 0, "{row}");
        }
    }
}
