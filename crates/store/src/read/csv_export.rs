//! CSV export of rendered expenses (RFC 4180 quoting), with caller-configured
//! columns.

use std::collections::HashMap;

use chrono::{DateTime, Datelike, NaiveDate};
use rusqlite::Connection;
use zone::DeviceZone;

use crate::constants::{
    CSV_COMMA, CSV_HEADER_AMOUNT_DISPLAY, CSV_HEADER_AMOUNT_MINOR, CSV_HEADER_CURRENCY_CODE,
    CSV_HEADER_CURRENCY_EXPONENT, CSV_HEADER_EXCHANGE_RATE, CSV_HEADER_ID, CSV_HEADER_MAIN_AMOUNT,
    CSV_HEADER_MAIN_AMOUNT_MINOR, CSV_HEADER_MAIN_CURRENCY_CODE, CSV_HEADER_NOTES, CSV_HEADER_RATE_DATE,
    CSV_HEADER_RATE_SOURCE, CSV_HEADER_SPENT_AT, CSV_HEADER_TAGS, CSV_MINUS_SIGN, CSV_PREVIEW_ROWS, CSV_SEMICOLON,
    CSV_TAB, SLASH_DATE_FORMAT, UTF8_BOM,
};
use crate::error::{ErrorCode, StoreError};
use crate::models::{CsvColumnConfig, CsvColumnKey, CsvExportFilter, CsvExportSummary, CsvSeparator, ExpenseRecord};
use crate::read;
use crate::spent_at::needs_date;
use crate::write::expenses::has_four_digit_year;

const LINE_END: &str = "\r\n";
const PREVIEW_LINE_BREAK: &str = "\n";

impl CsvColumnKey {
    pub(crate) fn default_header(self) -> &'static str {
        match self {
            Self::Id => CSV_HEADER_ID,
            Self::AmountDisplay => CSV_HEADER_AMOUNT_DISPLAY,
            Self::AmountMinor => CSV_HEADER_AMOUNT_MINOR,
            Self::CurrencyCode => CSV_HEADER_CURRENCY_CODE,
            Self::CurrencyExponent => CSV_HEADER_CURRENCY_EXPONENT,
            Self::Notes => CSV_HEADER_NOTES,
            Self::SpentAt => CSV_HEADER_SPENT_AT,
            Self::Tags => CSV_HEADER_TAGS,
            Self::ExchangeRate => CSV_HEADER_EXCHANGE_RATE,
            Self::RateSource => CSV_HEADER_RATE_SOURCE,
            Self::RateDate => CSV_HEADER_RATE_DATE,
            Self::MainAmountMinor => CSV_HEADER_MAIN_AMOUNT_MINOR,
            Self::MainCurrencyCode => CSV_HEADER_MAIN_CURRENCY_CODE,
        }
    }

    fn value(self, expense: &ExpenseRecord, config: &CsvColumnConfig, zone: &DeviceZone) -> String {
        match self {
            Self::Id => expense.id.to_string(),
            Self::AmountDisplay => expense.amount_display.clone(),
            Self::AmountMinor if config.amount_minor_divided => {
                divide_minor_by_exponent(expense.amount_minor, expense.currency_exponent)
            }
            Self::AmountMinor => expense.amount_minor.to_string(),
            Self::CurrencyCode => expense.currency_code.clone(),
            Self::CurrencyExponent => expense.currency_exponent.to_string(),
            Self::Notes => expense.notes.clone(),
            Self::SpentAt if config.spent_at_date_only => spent_at_yyyy_mm_dd(&expense.spent_at, zone),
            Self::SpentAt => expense.spent_at.clone(),
            Self::Tags if config.tags_as_ids => {
                expense.tags.iter().map(|tag| tag.id.to_string()).collect::<Vec<_>>().join(",")
            }
            Self::Tags => expense.tags.iter().map(|tag| tag.name.as_str()).collect::<Vec<_>>().join(", "),
            Self::ExchangeRate => expense.exchange_rate.clone(),
            Self::RateSource => expense.rate_source.clone(),
            Self::RateDate => expense.rate_date.clone(),
            Self::MainAmountMinor if config.main_amount_divided => {
                divide_minor_by_exponent(expense.main_amount_minor, expense.main_currency_exponent)
            }
            Self::MainAmountMinor => expense.main_amount_minor.to_string(),
            Self::MainCurrencyCode => expense.main_currency_code.clone(),
        }
    }
}

impl CsvColumnConfig {
    /// The header written when the column's own header is blank; it follows the column's flags.
    pub fn default_header(&self) -> &'static str {
        if self.key == CsvColumnKey::MainAmountMinor && self.main_amount_divided {
            CSV_HEADER_MAIN_AMOUNT
        } else {
            self.key.default_header()
        }
    }
}

/// The header each column writes when its own header is blank.
pub fn default_headers(columns: &[CsvColumnConfig]) -> Vec<String> {
    columns.iter().map(|column| column.default_header().to_string()).collect()
}

/// The full column set in default order, with default headers.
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
        CsvColumnKey::ExchangeRate,
        CsvColumnKey::RateSource,
        CsvColumnKey::RateDate,
        CsvColumnKey::MainAmountMinor,
        CsvColumnKey::MainCurrencyCode,
    ]
    .into_iter()
    .map(|key| CsvColumnConfig {
        key,
        header: key.default_header().into(),
        tags_as_ids: false,
        amount_minor_divided: false,
        spent_at_date_only: false,
        main_amount_divided: false,
    })
    .collect()
}

/// Export every expense as UTF-8-BOM-prefixed CSV bytes, ready to write to a
/// file (the BOM keeps Excel happy with the ₱ symbol).
pub fn csv_bytes(conn: &Connection, columns: &[CsvColumnConfig], zone: &DeviceZone) -> Result<Vec<u8>, StoreError> {
    let bytes = filtered_csv_bytes(conn, columns, &CsvExportFilter::default(), CsvSeparator::Comma, zone)?;
    if bytes.len() == UTF8_BOM.len() {
        Err(StoreError::Validation(ErrorCode::CsvExportEmpty))
    } else {
        Ok(bytes)
    }
}

/// Export the expenses the filter keeps, with the given separator, as UTF-8-BOM-prefixed bytes.
pub fn filtered_csv_bytes(
    conn: &Connection,
    columns: &[CsvColumnConfig],
    filter: &CsvExportFilter,
    separator: CsvSeparator,
    zone: &DeviceZone,
) -> Result<Vec<u8>, StoreError> {
    let rows = read::expenses::all(conn)?;
    let kept: Vec<ExpenseRecord> = rows.into_iter().filter(|row| keeps(row, filter, zone)).collect();
    let csv = expenses_to_csv_separated(&kept, columns, separator, zone)?;
    Ok(with_bom(&csv))
}

/// The preview, row count, size and currencies in use of the export the filter describes.
pub fn summary(
    conn: &Connection,
    columns: &[CsvColumnConfig],
    filter: &CsvExportFilter,
    separator: CsvSeparator,
    zone: &DeviceZone,
) -> Result<CsvExportSummary, StoreError> {
    summary_of(&read::expenses::all(conn)?, columns, filter, separator, zone)
}

/// [`summary`] over rows already read (every expense, newest first).
pub fn summary_of(
    all: &[ExpenseRecord],
    columns: &[CsvColumnConfig],
    filter: &CsvExportFilter,
    separator: CsvSeparator,
    zone: &DeviceZone,
) -> Result<CsvExportSummary, StoreError> {
    let kept: Vec<&ExpenseRecord> = all.iter().filter(|row| keeps(row, filter, zone)).collect();
    let header = header_line(columns, separator)?;
    let lines: Vec<String> = kept.iter().map(|row| row_line(row, columns, separator, zone)).collect();
    let preview = std::iter::once(header.clone())
        .chain(lines.iter().take(CSV_PREVIEW_ROWS).cloned())
        .collect::<Vec<_>>()
        .join(PREVIEW_LINE_BREAK);
    let body: usize = lines.iter().map(|line| line.len().saturating_add(LINE_END.len())).sum();
    let size = UTF8_BOM.len().saturating_add(header.len()).saturating_add(LINE_END.len()).saturating_add(body);
    Ok(CsvExportSummary {
        preview,
        row_count: kept.len() as u64,
        size_bytes: size as u64,
        currencies: currencies_in_use(all),
    })
}

/// Whether the filter keeps an expense: its device-zone date within the bounds (a row that needs
/// a date has none, so any bound leaves it out), any of the included tags, none of the excluded
/// tags, and the chosen currency.
pub fn keeps(expense: &ExpenseRecord, filter: &CsvExportFilter, zone: &DeviceZone) -> bool {
    let has = |ids: &[i64]| expense.tags.iter().any(|tag| ids.contains(&tag.id));
    let in_range = if filter.from.is_none() && filter.to.is_none() {
        true
    } else if needs_date(&expense.spent_at, zone) {
        false
    } else {
        zone.local_date(&expense.spent_at)
            .is_some_and(|date| filter.from.is_none_or(|from| date >= from) && filter.to.is_none_or(|to| date <= to))
    };
    in_range
        && (filter.include_tag_ids.is_empty() || has(&filter.include_tag_ids))
        && !has(&filter.exclude_tag_ids)
        && filter.currency_code.as_deref().is_none_or(|code| code == expense.currency_code)
}

/// [`expenses_to_csv_with_columns`] with a chosen separator; a field holding it is quoted.
pub fn expenses_to_csv_separated(
    rows: &[ExpenseRecord],
    columns: &[CsvColumnConfig],
    separator: CsvSeparator,
    zone: &DeviceZone,
) -> Result<String, StoreError> {
    let mut out = header_line(columns, separator)?;
    out.push_str(LINE_END);
    for expense in rows {
        out.push_str(&row_line(expense, columns, separator, zone));
        out.push_str(LINE_END);
    }
    Ok(out)
}

fn header_line(columns: &[CsvColumnConfig], separator: CsvSeparator) -> Result<String, StoreError> {
    if columns.is_empty() {
        return Err(StoreError::Validation(ErrorCode::CsvColumnsRequired));
    }
    let delimiter = separator.delimiter();
    Ok(columns
        .iter()
        .map(|column| {
            let header = column.header.trim();
            escape_field_with(if header.is_empty() { column.default_header() } else { header }, delimiter)
        })
        .collect::<Vec<_>>()
        .join(&delimiter.to_string()))
}

fn row_line(
    expense: &ExpenseRecord,
    columns: &[CsvColumnConfig],
    separator: CsvSeparator,
    zone: &DeviceZone,
) -> String {
    let delimiter = separator.delimiter();
    columns
        .iter()
        .map(|column| escape_field_with(&column.key.value(expense, column, zone), delimiter))
        .collect::<Vec<_>>()
        .join(&delimiter.to_string())
}

fn with_bom(csv: &str) -> Vec<u8> {
    let mut bytes = Vec::with_capacity(UTF8_BOM.len().saturating_add(csv.len()));
    bytes.extend_from_slice(UTF8_BOM);
    bytes.extend_from_slice(csv.as_bytes());
    bytes
}

fn currencies_in_use(rows: &[ExpenseRecord]) -> Vec<String> {
    let mut counts: HashMap<&str, u64> = HashMap::new();
    for row in rows {
        let count = counts.entry(row.currency_code.as_str()).or_default();
        *count = count.saturating_add(1);
    }
    let mut codes: Vec<(&str, u64)> = counts.into_iter().collect();
    codes.sort_by(|left, right| right.1.cmp(&left.1).then_with(|| left.0.cmp(right.0)));
    codes.into_iter().map(|(code, _)| code.to_string()).collect()
}

impl CsvSeparator {
    fn delimiter(self) -> char {
        match self {
            Self::Comma => CSV_COMMA,
            Self::Semicolon => CSV_SEMICOLON,
            Self::Tab => CSV_TAB,
        }
    }
}

/// Render expenses as a CSV document with caller-selected columns and headers.
pub fn expenses_to_csv_with_columns(
    rows: &[ExpenseRecord],
    columns: &[CsvColumnConfig],
    zone: &DeviceZone,
) -> Result<String, StoreError> {
    expenses_to_csv_separated(rows, columns, CsvSeparator::Comma, zone)
}

/// Quote a field if it contains a comma, quote, CR, or LF; internal quotes are
/// doubled (`"` → `""`), per RFC 4180.
pub fn escape_field(field: &str) -> String {
    escape_field_with(field, CSV_COMMA)
}

fn escape_field_with(field: &str, delimiter: char) -> String {
    if field.contains(['"', delimiter, '\n', '\r']) {
        format!("\"{}\"", field.replace('"', "\"\""))
    } else {
        field.to_string()
    }
}

fn divide_minor_by_exponent(amount_minor: i64, exponent: u32) -> String {
    let sign = if amount_minor < 0 { CSV_MINUS_SIGN.to_string() } else { String::new() };
    format!("{sign}{}", divide_magnitude(amount_minor.unsigned_abs(), exponent))
}

fn divide_magnitude(amount_minor: u64, exponent: u32) -> String {
    let scale = exponent as usize;
    if scale == 0 {
        return amount_minor.to_string();
    }

    let mut digits = amount_minor.to_string();
    if digits.len() <= scale {
        digits = format!("{}{}", "0".repeat(scale.saturating_add(1).saturating_sub(digits.len())), digits);
    }
    match digits.split_at_checked(digits.len().saturating_sub(scale)) {
        Some((whole, fraction)) => format!("{whole}.{fraction}"),
        None => digits,
    }
}

fn spent_at_yyyy_mm_dd(spent_at: &str, zone: &DeviceZone) -> String {
    zone.local_date(spent_at)
        .filter(|date| has_four_digit_year(date.year()))
        .or_else(|| own_offset_date(spent_at))
        .map_or_else(|| spent_at.to_string(), |date| date.format(SLASH_DATE_FORMAT).to_string())
}

fn own_offset_date(spent_at: &str) -> Option<NaiveDate> {
    DateTime::parse_from_rfc3339(spent_at.trim())
        .ok()
        .map(|moment| moment.date_naive())
        .filter(|date| has_four_digit_year(date.year()))
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::models::{NewExpense, Tag};
    use crate::test_clock::fixed_now;

    fn manila() -> DeviceZone {
        DeviceZone::parse("Asia/Manila").unwrap()
    }

    fn col(key: CsvColumnKey, header: &str) -> CsvColumnConfig {
        CsvColumnConfig {
            key,
            header: header.into(),
            tags_as_ids: false,
            amount_minor_divided: false,
            spent_at_date_only: false,
            main_amount_divided: false,
        }
    }

    fn rec(amount_minor: i64, notes: &str, tags: Vec<Tag>) -> ExpenseRecord {
        ExpenseRecord {
            id: 1,
            amount_minor,
            currency_code: "PHP".into(),
            currency_exponent: 2,
            notes: notes.into(),
            spent_at: "2026-07-07T20:00:00+08:00".into(),
            created_at: "2026-07-07T20:00:00+08:00".into(),
            updated_at: "2026-07-07T20:00:00+08:00".into(),
            tags,
            amount_display: crate::money::render_with_symbol(amount_minor, 2, "₱"),
            main_amount_minor: amount_minor,
            main_currency_code: "PHP".into(),
            main_currency_exponent: 2,
            main_amount_display: crate::money::render_with_symbol(amount_minor, 2, "₱"),
            exchange_rate: "1".into(),
            rate_source: "same".into(),
            rate_date: String::new(),
        }
    }

    fn two_tags() -> Vec<Tag> {
        vec![
            Tag {
                id: 3,
                name: "Eating Out".into(),
                color: "#FF9500".into(),
                category: "Food".into(),
                is_transfer: false,
            },
            Tag {
                id: 27,
                name: "Date".into(),
                color: "#AF52DE".into(),
                category: "Shopping".into(),
                is_transfer: false,
            },
        ]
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
        assert_eq!(escape_field("₱1,234.56"), "\"₱1,234.56\"");
    }

    #[test]
    fn renders_row_with_headers_and_tags() {
        let csv = expenses_to_csv_with_columns(
            &[rec(123456, "he said \"great\"", two_tags())],
            &default_columns(),
            &manila(),
        )
        .unwrap();
        let lines: Vec<&str> = csv.lines().collect();
        assert_eq!(
            lines[0],
            "id,amount_display,amount_minor,currency_code,currency_exponent,notes,spent_at,tags,\
             exchange_rate,rate_source,rate_date,main_amount_minor,main_currency_code"
        );
        assert!(lines[1].contains("\"he said \"\"great\"\"\""));
        assert!(lines[1].contains("\"₱1,234.56\""));
        assert!(lines[1].contains("\"Eating Out, Date\""));
    }

    #[test]
    fn default_columns_keep_the_old_columns_in_order_and_end_with_the_rate_columns() {
        let keys: Vec<CsvColumnKey> = default_columns().into_iter().map(|column| column.key).collect();
        assert_eq!(
            keys,
            vec![
                CsvColumnKey::Id,
                CsvColumnKey::AmountDisplay,
                CsvColumnKey::AmountMinor,
                CsvColumnKey::CurrencyCode,
                CsvColumnKey::CurrencyExponent,
                CsvColumnKey::Notes,
                CsvColumnKey::SpentAt,
                CsvColumnKey::Tags,
                CsvColumnKey::ExchangeRate,
                CsvColumnKey::RateSource,
                CsvColumnKey::RateDate,
                CsvColumnKey::MainAmountMinor,
                CsvColumnKey::MainCurrencyCode,
            ]
        );
    }

    #[test]
    fn renders_the_exact_rate_and_main_amount_of_foreign_and_main_rows() {
        let dollar = ExpenseRecord {
            amount_minor: 2_000,
            currency_code: "USD".into(),
            main_amount_minor: 127_626,
            exchange_rate: "63.8130".into(),
            rate_source: "ecb_provisional".into(),
            rate_date: "2026-11-13".into(),
            ..rec(2_000, "", vec![])
        };
        let rate_columns = [
            col(CsvColumnKey::ExchangeRate, "exchange_rate"),
            col(CsvColumnKey::RateSource, "rate_source"),
            col(CsvColumnKey::RateDate, "rate_date"),
            col(CsvColumnKey::MainAmountMinor, "main_amount_minor"),
            col(CsvColumnKey::MainCurrencyCode, "main_currency_code"),
        ];

        let csv = expenses_to_csv_with_columns(&[dollar, rec(24_500, "", vec![])], &rate_columns, &manila()).unwrap();
        let lines: Vec<&str> = csv.lines().collect();

        assert_eq!(lines[1], "63.8130,ecb_provisional,2026-11-13,127626,PHP");
        assert_eq!(lines[2], "1,same,,24500,PHP");
    }

    #[test]
    fn the_main_amount_stays_in_minor_units_when_the_amount_is_divided() {
        let mut divided = col(CsvColumnKey::MainAmountMinor, "main_amount_minor");
        divided.amount_minor_divided = true;

        let csv = expenses_to_csv_with_columns(&[rec(5, "", vec![])], &[divided], &manila()).unwrap();

        assert_eq!(csv.lines().nth(1), Some("5"));
    }

    #[test]
    fn renders_selected_columns_with_custom_headers() {
        let csv = expenses_to_csv_with_columns(
            &[rec(123456, "he said \"great\"", vec![])],
            &[
                col(CsvColumnKey::SpentAt, "Date"),
                col(CsvColumnKey::AmountDisplay, "Amount, PHP"),
                col(CsvColumnKey::Notes, "Memo"),
            ],
            &manila(),
        )
        .unwrap();
        let lines: Vec<&str> = csv.lines().collect();

        assert_eq!(lines[0], "Date,\"Amount, PHP\",Memo");
        assert_eq!(lines[1], "2026-07-07T20:00:00+08:00,\"₱1,234.56\",\"he said \"\"great\"\"\"");
    }

    #[test]
    fn renders_tag_ids_when_requested() {
        let mut tags = col(CsvColumnKey::Tags, "tags");
        tags.tags_as_ids = true;

        let csv = expenses_to_csv_with_columns(&[rec(123456, "", two_tags())], &[tags], &manila()).unwrap();
        let lines: Vec<&str> = csv.lines().collect();

        assert_eq!(lines[0], "tags");
        assert_eq!(lines[1], "\"3,27\"");
    }

    #[test]
    fn negative_and_zero_stored_amounts_export_signed() {
        let conn = rusqlite::Connection::open_in_memory().unwrap();
        crate::db::migrate(&conn, fixed_now()).unwrap();
        for amount in [-1_i64, 0, i64::MIN] {
            conn.execute(
                "INSERT INTO expenses (amount_minor, notes, spent_at, created_at, updated_at, main_amount_minor)
                 VALUES (?1, '', '2026-07-07', '2026-07-07', '2026-07-07', ?1)",
                [amount],
            )
            .unwrap();
        }
        let mut divided = col(CsvColumnKey::AmountMinor, "divided");
        divided.amount_minor_divided = true;
        let columns = [col(CsvColumnKey::AmountDisplay, "display"), col(CsvColumnKey::AmountMinor, "minor"), divided];

        let bytes = csv_bytes(&conn, &columns, &manila()).unwrap();

        let text = String::from_utf8(bytes).unwrap();
        let mut lines: Vec<&str> = text.lines().skip(1).collect();
        lines.sort_unstable();
        assert_eq!(
            lines,
            vec![
                "\"−₱92,233,720,368,547,758.08\",-9223372036854775808,-92233720368547758.08",
                "₱0.00,0,0.00",
                "−₱0.01,-1,-0.01",
            ]
        );
    }

    #[test]
    fn renders_amount_minor_divided_by_currency_exponent_when_requested() {
        let mut amount = col(CsvColumnKey::AmountMinor, "amount");
        amount.amount_minor_divided = true;

        let csv = expenses_to_csv_with_columns(&[rec(5, "", vec![])], &[amount], &manila()).unwrap();
        let lines: Vec<&str> = csv.lines().collect();

        assert_eq!(lines[0], "amount");
        assert_eq!(lines[1], "0.05");
    }

    #[test]
    fn renders_spent_at_as_yyyy_mm_dd_when_requested() {
        let mut spent_at = col(CsvColumnKey::SpentAt, "spent_at");
        spent_at.spent_at_date_only = true;

        let csv = expenses_to_csv_with_columns(&[rec(5, "", vec![])], &[spent_at], &manila()).unwrap();
        let lines: Vec<&str> = csv.lines().collect();

        assert_eq!(lines[0], "spent_at");
        assert_eq!(lines[1], "2026/07/07");
    }

    #[test]
    fn date_only_spent_at_is_the_device_zone_date_of_the_instant() {
        let mut spent_at = col(CsvColumnKey::SpentAt, "spent_at");
        spent_at.spent_at_date_only = true;
        let seven_in_manila = ExpenseRecord { spent_at: "2026-11-13T23:00:00Z".into(), ..rec(5, "", vec![]) };
        let bare = ExpenseRecord { spent_at: "2026-11-15".into(), ..rec(6, "", vec![]) };
        let rows = [seven_in_manila, bare];

        let in_zone = |id: &str| {
            let zone = DeviceZone::parse(id).unwrap();
            let csv = expenses_to_csv_with_columns(&rows, std::slice::from_ref(&spent_at), &zone).unwrap();
            csv.lines().skip(1).map(str::to_string).collect::<Vec<_>>()
        };
        assert_eq!(in_zone("Asia/Manila"), vec!["2026/11/14", "2026/11/15"]);
        assert_eq!(in_zone("America/New_York"), vec!["2026/11/13", "2026/11/15"]);
    }

    #[test]
    fn rejects_no_selected_columns() {
        let err = expenses_to_csv_with_columns(&[], &[], &manila()).unwrap_err();
        assert_eq!(err.to_string(), "select at least one CSV column");
    }

    #[test]
    fn csv_bytes_are_bom_prefixed_and_include_rows() {
        let mut conn = rusqlite::Connection::open_in_memory().unwrap();
        conn.execute_batch("PRAGMA foreign_keys=ON;").unwrap();
        crate::db::migrate(&conn, fixed_now()).unwrap();
        crate::write::expenses::create(
            &mut conn,
            &NewExpense {
                amount_minor: 1234,
                notes: "Lunch".into(),
                spent_at: "2026-07-07T12:00:00+08:00".into(),
                tag_ids: vec![],
                ..Default::default()
            },
            fixed_now(),
        )
        .unwrap();

        let bytes = csv_bytes(&conn, &default_columns(), &manila()).unwrap();

        assert!(bytes.starts_with(b"\xEF\xBB\xBFid,amount_display,amount_minor"));
        assert!(bytes.windows(b"Lunch".len()).any(|window| window == b"Lunch"));
    }

    #[test]
    fn rows_that_need_a_date_export_with_their_stored_text() {
        let conn = rusqlite::Connection::open_in_memory().unwrap();
        crate::db::migrate(&conn, fixed_now()).unwrap();
        for spent_at in ["2026-07-07", "+12026-07-08", "-0001-01-01", "9999-12-31T23:00:00-05:00", "someday"] {
            conn.execute(
                "INSERT INTO expenses (amount_minor, notes, spent_at, created_at, updated_at, main_amount_minor)
                 VALUES (100, '', ?1, '2026-07-07', '2026-07-07', 100)",
                [spent_at],
            )
            .unwrap();
        }
        let mut date_only = col(CsvColumnKey::SpentAt, "date");
        date_only.spent_at_date_only = true;
        let columns = [col(CsvColumnKey::Id, "id"), col(CsvColumnKey::SpentAt, "spent_at"), date_only];

        let text = String::from_utf8(csv_bytes(&conn, &columns, &manila()).unwrap()).unwrap();

        let mut lines: Vec<&str> = text.lines().skip(1).collect();
        lines.sort_unstable();
        assert_eq!(
            lines,
            vec![
                "1,2026-07-07,2026/07/07",
                "2,+12026-07-08,+12026-07-08",
                "3,-0001-01-01,-0001-01-01",
                "4,9999-12-31T23:00:00-05:00,9999/12/31",
                "5,someday,someday",
            ]
        );
    }

    fn tagged(id: i64, spent_at: &str, currency: &str, tag_ids: &[i64]) -> ExpenseRecord {
        let tags = tag_ids
            .iter()
            .map(|tag| Tag {
                id: *tag,
                name: format!("Tag {tag}"),
                color: "#FF9500".into(),
                category: "Food".into(),
                is_transfer: false,
            })
            .collect();
        ExpenseRecord { id, spent_at: spent_at.into(), currency_code: currency.into(), ..rec(100, "", tags) }
    }

    fn kept(rows: &[ExpenseRecord], filter: &CsvExportFilter, zone: &DeviceZone) -> Vec<i64> {
        rows.iter().filter(|row| keeps(row, filter, zone)).map(|row| row.id).collect()
    }

    fn day(text: &str) -> Option<NaiveDate> {
        NaiveDate::parse_from_str(text, "%Y-%m-%d").ok()
    }

    #[test]
    fn the_default_filter_keeps_every_row_even_one_that_needs_a_date() {
        let rows = [tagged(1, "2026-11-01T10:00:00+08:00", "PHP", &[]), tagged(2, "someday", "USD", &[4])];

        assert_eq!(kept(&rows, &CsvExportFilter::default(), &manila()), vec![1, 2]);
    }

    #[test]
    fn included_tags_keep_rows_with_any_of_them_and_excluded_tags_drop_rows_with_any_of_them() {
        let rows = [
            tagged(1, "2026-11-01", "PHP", &[1]),
            tagged(2, "2026-11-01", "PHP", &[2]),
            tagged(3, "2026-11-01", "PHP", &[1, 3]),
            tagged(4, "2026-11-01", "PHP", &[]),
            tagged(5, "2026-11-01", "PHP", &[3]),
        ];
        let include = CsvExportFilter { include_tag_ids: vec![1, 2], ..CsvExportFilter::default() };
        let exclude = CsvExportFilter { exclude_tag_ids: vec![3], ..CsvExportFilter::default() };
        let both =
            CsvExportFilter { include_tag_ids: vec![1, 2], exclude_tag_ids: vec![3], ..CsvExportFilter::default() };

        assert_eq!(kept(&rows, &include, &manila()), vec![1, 2, 3]);
        assert_eq!(kept(&rows, &exclude, &manila()), vec![1, 2, 4]);
        assert_eq!(kept(&rows, &both, &manila()), vec![1, 2]);
    }

    #[test]
    fn date_bounds_are_inclusive_device_zone_dates_and_leave_out_rows_that_need_a_date() {
        let rows = [
            tagged(1, "2026-11-13T23:00:00Z", "PHP", &[]),
            tagged(2, "2026-11-01", "PHP", &[]),
            tagged(3, "2026-10-31T23:30:00+08:00", "PHP", &[]),
            tagged(4, "2026-11-30T23:59:00+08:00", "PHP", &[]),
            tagged(5, "someday", "PHP", &[]),
            tagged(6, "+12026-11-08", "PHP", &[]),
        ];
        let november = CsvExportFilter { from: day("2026-11-01"), to: day("2026-11-30"), ..CsvExportFilter::default() };
        let from_the_14th = CsvExportFilter { from: day("2026-11-14"), ..CsvExportFilter::default() };
        let new_york = DeviceZone::parse("America/New_York").unwrap();

        assert_eq!(kept(&rows, &november, &manila()), vec![1, 2, 4]);
        assert_eq!(kept(&rows, &from_the_14th, &manila()), vec![1, 4]);
        assert_eq!(kept(&rows, &from_the_14th, &new_york), vec![4]);
    }

    #[test]
    fn the_currency_filter_keeps_rows_in_that_currency_only() {
        let rows = [
            tagged(1, "2026-11-01", "PHP", &[]),
            tagged(2, "2026-11-01", "USD", &[]),
            tagged(3, "2026-11-02", "USD", &[]),
        ];
        let dollars = CsvExportFilter { currency_code: Some("USD".into()), ..CsvExportFilter::default() };

        assert_eq!(kept(&rows, &dollars, &manila()), vec![2, 3]);
    }

    #[test]
    fn a_semicolon_or_tab_separator_joins_fields_and_quotes_only_fields_holding_it() {
        let row = rec(123456, "a;b\tc", vec![]);
        let columns = [col(CsvColumnKey::AmountDisplay, "amount"), col(CsvColumnKey::Notes, "note; memo")];

        let semicolon =
            expenses_to_csv_separated(std::slice::from_ref(&row), &columns, CsvSeparator::Semicolon, &manila())
                .unwrap();
        let tab =
            expenses_to_csv_separated(std::slice::from_ref(&row), &columns, CsvSeparator::Tab, &manila()).unwrap();

        assert_eq!(semicolon, "amount;\"note; memo\"\r\n₱1,234.56;\"a;b\tc\"\r\n");
        assert_eq!(tab, "amount\tnote; memo\r\n₱1,234.56\t\"a;b\tc\"\r\n");
    }

    #[test]
    fn the_comma_separator_renders_exactly_like_the_unfiltered_export() {
        let rows = [rec(123456, "he said \"great\"", two_tags()), rec(5, "a;b", vec![])];

        assert_eq!(
            expenses_to_csv_separated(&rows, &default_columns(), CsvSeparator::Comma, &manila()).unwrap(),
            expenses_to_csv_with_columns(&rows, &default_columns(), &manila()).unwrap()
        );
    }

    #[test]
    fn the_summary_previews_the_header_and_first_three_kept_rows_and_counts_the_whole_file() {
        let rows: Vec<ExpenseRecord> = (1..=6)
            .map(|id| ExpenseRecord {
                notes: format!("row {id}"),
                ..tagged(id, "2026-11-01", if id == 2 { "USD" } else { "PHP" }, &[])
            })
            .collect();
        let columns = [col(CsvColumnKey::Id, "id"), col(CsvColumnKey::Notes, "note")];
        let pesos = CsvExportFilter { currency_code: Some("PHP".into()), ..CsvExportFilter::default() };

        let summary = summary_of(&rows, &columns, &pesos, CsvSeparator::Semicolon, &manila()).unwrap();

        assert_eq!(summary.preview, "id;note\n1;row 1\n3;row 3\n4;row 4");
        assert_eq!(summary.row_count, 5);
        let file = "id;note\r\n1;row 1\r\n3;row 3\r\n4;row 4\r\n5;row 5\r\n6;row 6\r\n";
        assert_eq!(summary.size_bytes, (UTF8_BOM.len() + file.len()) as u64);
        assert_eq!(summary.currencies, vec!["PHP".to_string(), "USD".to_string()]);
    }

    #[test]
    fn the_currencies_in_use_come_from_every_row_most_used_first_then_by_code() {
        let rows = [
            tagged(1, "2026-11-01", "USD", &[]),
            tagged(2, "2026-11-01", "JPY", &[]),
            tagged(3, "2026-11-01", "USD", &[]),
            tagged(4, "2026-11-01", "EUR", &[]),
        ];
        let yen = CsvExportFilter { currency_code: Some("JPY".into()), ..CsvExportFilter::default() };

        let summary = summary_of(&rows, &[col(CsvColumnKey::Id, "id")], &yen, CsvSeparator::Comma, &manila()).unwrap();

        assert_eq!(summary.currencies, vec!["USD".to_string(), "EUR".to_string(), "JPY".to_string()]);
        assert_eq!(summary.row_count, 1);
    }

    #[test]
    fn a_summary_without_columns_is_refused_like_the_export() {
        let err = summary_of(&[], &[], &CsvExportFilter::default(), CsvSeparator::Comma, &manila()).unwrap_err();

        assert_eq!(err.to_string(), "select at least one CSV column");
    }

    #[test]
    fn filtered_bytes_keep_only_the_rows_the_filter_keeps() {
        let conn = rusqlite::Connection::open_in_memory().unwrap();
        crate::db::migrate(&conn, fixed_now()).unwrap();
        for (spent_at, code) in [("2026-11-01", "PHP"), ("2026-11-02", "USD"), ("2026-10-31", "PHP")] {
            conn.execute(
                "INSERT INTO expenses (amount_minor, currency_code, notes, spent_at, created_at, updated_at, main_amount_minor)
                 VALUES (100, ?2, '', ?1, '2026-07-07', '2026-07-07', 100)",
                [spent_at, code],
            )
            .unwrap();
        }
        let filter = CsvExportFilter {
            from: day("2026-11-01"),
            currency_code: Some("PHP".into()),
            ..CsvExportFilter::default()
        };

        let bytes =
            filtered_csv_bytes(&conn, &[col(CsvColumnKey::SpentAt, "date")], &filter, CsvSeparator::Tab, &manila())
                .unwrap();

        assert_eq!(bytes, b"\xEF\xBB\xBFdate\r\n2026-11-01\r\n".to_vec());
    }

    #[test]
    fn the_main_amount_divides_by_the_main_exponent_under_its_own_header_only_when_asked() {
        let mut divided = col(CsvColumnKey::MainAmountMinor, "");
        divided.main_amount_divided = true;
        let yen_main =
            ExpenseRecord { main_currency_code: "JPY".into(), main_currency_exponent: 0, ..rec(7_100, "", vec![]) };
        let rows = [rec(7_100, "", vec![]), rec(-5, "", vec![]), yen_main];

        let csv =
            expenses_to_csv_with_columns(&rows, &[divided.clone(), col(CsvColumnKey::MainAmountMinor, "")], &manila())
                .unwrap();

        assert_eq!(
            csv.lines().collect::<Vec<_>>(),
            vec!["main_amount,main_amount_minor", "71.00,7100", "-0.05,-5", "7100,7100"]
        );
        let renamed = CsvColumnConfig { header: "PHP".into(), ..divided };
        assert_eq!(expenses_to_csv_with_columns(&rows[..1], &[renamed], &manila()).unwrap(), "PHP\r\n71.00\r\n");
    }
}
