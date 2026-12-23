//! CSV export of rendered expenses (RFC 4180 quoting), with caller-configured
//! columns.

use chrono::{DateTime, Datelike, NaiveDate};
use rusqlite::Connection;
use zone::DeviceZone;

use crate::constants::{
    CSV_HEADER_AMOUNT_DISPLAY, CSV_HEADER_AMOUNT_MINOR, CSV_HEADER_CURRENCY_CODE,
    CSV_HEADER_CURRENCY_EXPONENT, CSV_HEADER_EXCHANGE_RATE, CSV_HEADER_ID,
    CSV_HEADER_MAIN_AMOUNT_MINOR, CSV_HEADER_MAIN_CURRENCY_CODE, CSV_HEADER_NOTES,
    CSV_HEADER_RATE_DATE, CSV_HEADER_RATE_SOURCE, CSV_HEADER_SPENT_AT, CSV_HEADER_TAGS,
    CSV_MINUS_SIGN, SLASH_DATE_FORMAT, UTF8_BOM,
};
use crate::error::StoreError;
use crate::models::{CsvColumnConfig, CsvColumnKey, ExpenseRecord};
use crate::read;
use crate::write::expenses::has_four_digit_year;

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
            Self::Tags if config.tags_as_ids => expense
                .tags
                .iter()
                .map(|tag| tag.id.to_string())
                .collect::<Vec<_>>()
                .join(","),
            Self::Tags => expense
                .tags
                .iter()
                .map(|tag| tag.name.as_str())
                .collect::<Vec<_>>()
                .join(", "),
            Self::ExchangeRate => expense.exchange_rate.clone(),
            Self::RateSource => expense.rate_source.clone(),
            Self::RateDate => expense.rate_date.clone(),
            Self::MainAmountMinor => expense.main_amount_minor.to_string(),
            Self::MainCurrencyCode => expense.main_currency_code.clone(),
        }
    }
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
    })
    .collect()
}

/// Export every expense as UTF-8-BOM-prefixed CSV bytes, ready to write to a
/// file (the BOM keeps Excel happy with the ₱ symbol).
pub fn csv_bytes(conn: &Connection, columns: &[CsvColumnConfig], zone: &DeviceZone) -> Result<Vec<u8>, StoreError> {
    let rows = read::expenses::all(conn)?;
    let csv = expenses_to_csv_with_columns(&rows, columns, zone)?;
    let mut bytes = Vec::with_capacity(UTF8_BOM.len().saturating_add(csv.len()));
    bytes.extend_from_slice(UTF8_BOM);
    bytes.extend_from_slice(csv.as_bytes());
    if bytes.len() == UTF8_BOM.len() {
        Err(StoreError::Validation("CSV export is empty".into()))
    } else {
        Ok(bytes)
    }
}

/// Render expenses as a CSV document with caller-selected columns and headers.
pub fn expenses_to_csv_with_columns(
    rows: &[ExpenseRecord],
    columns: &[CsvColumnConfig],
    zone: &DeviceZone,
) -> Result<String, StoreError> {
    if columns.is_empty() {
        return Err(StoreError::Validation("select at least one CSV column".into()));
    }

    let mut out = String::new();
    out.push_str(
        &columns
            .iter()
            .map(|column| {
                let header = column.header.trim();
                escape_field(if header.is_empty() {
                    column.key.default_header()
                } else {
                    header
                })
            })
            .collect::<Vec<_>>()
            .join(","),
    );
    out.push_str("\r\n");
    for expense in rows {
        let line = columns
            .iter()
            .map(|column| escape_field(&column.key.value(expense, column, zone)))
            .collect::<Vec<_>>()
            .join(",");
        out.push_str(&line);
        out.push_str("\r\n");
    }
    Ok(out)
}

/// Quote a field if it contains a comma, quote, CR, or LF; internal quotes are
/// doubled (`"` → `""`), per RFC 4180.
pub fn escape_field(field: &str) -> String {
    if field.contains(['"', ',', '\n', '\r']) {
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
    use crate::test_clock::fixed_now;
    use crate::models::{NewExpense, Tag};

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
            Tag { id: 3, name: "Eating Out".into(), color: "#FF9500".into(), category: "Food".into(), is_transfer: false },
            Tag { id: 27, name: "Date".into(), color: "#AF52DE".into(), category: "Shopping".into(), is_transfer: false },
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
        let keys: Vec<CsvColumnKey> = default_columns()
            .into_iter()
            .map(|column| column.key)
            .collect();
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

        let csv = expenses_to_csv_with_columns(
            &[dollar, rec(24_500, "", vec![])],
            &rate_columns,
            &manila(),
        )
        .unwrap();
        let lines: Vec<&str> = csv.lines().collect();

        assert_eq!(lines[1], "63.8130,ecb_provisional,2026-11-13,127626,PHP");
        assert_eq!(lines[2], "1,same,,24500,PHP");
    }

    #[test]
    fn the_main_amount_stays_in_minor_units_when_the_amount_is_divided() {
        let mut divided = col(CsvColumnKey::MainAmountMinor, "main_amount_minor");
        divided.amount_minor_divided = true;

        let csv =
            expenses_to_csv_with_columns(&[rec(5, "", vec![])], &[divided], &manila()).unwrap();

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
        assert_eq!(
            lines[1],
            "2026-07-07T20:00:00+08:00,\"₱1,234.56\",\"he said \"\"great\"\"\""
        );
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
        for spent_at in [
            "2026-07-07",
            "+12026-07-08",
            "-0001-01-01",
            "9999-12-31T23:00:00-05:00",
            "someday",
        ] {
            conn.execute(
                "INSERT INTO expenses (amount_minor, notes, spent_at, created_at, updated_at, main_amount_minor)
                 VALUES (100, '', ?1, '2026-07-07', '2026-07-07', 100)",
                [spent_at],
            )
            .unwrap();
        }
        let mut date_only = col(CsvColumnKey::SpentAt, "date");
        date_only.spent_at_date_only = true;
        let columns = [
            col(CsvColumnKey::Id, "id"),
            col(CsvColumnKey::SpentAt, "spent_at"),
            date_only,
        ];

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
}
