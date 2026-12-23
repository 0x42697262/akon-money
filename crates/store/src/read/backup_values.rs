use chrono::NaiveDate;
use rusqlite::types::ValueRef;
use rusqlite::{Connection, OptionalExtension, Row};

use crate::constants::{BARE_DATE_FORMAT, ISO_DATE_DASHES, ISO_DATE_LENGTH, MAX_CURRENCY_EXPONENT};
use crate::currency::{lookup, MAIN_CURRENCY_KEY};
use crate::error::{BackupValueProblem, ErrorCode, SavedRateProblem, StoreError};
use crate::models::RateSource;
use crate::read::backup::invalid_backup;

const INTEGER_TYPE: &str = "integer";
const AMOUNT_COLUMN: &str = "amount_minor";
const MAIN_AMOUNT_COLUMN: &str = "main_amount_minor";
const CURRENCY_COLUMN: &str = "currency_code";
const EXPONENT_COLUMN: &str = "currency_exponent";
const MAIN_CURRENCY_COLUMN: &str = "main_currency_code";
const RATE_SOURCE_COLUMN: &str = "rate_source";
const RATE_DATE_COLUMN: &str = "rate_date";
const SPENT_AT_COLUMN: &str = "spent_at";
const FROM_CODE_COLUMN: &str = "from_code";
const TO_CODE_COLUMN: &str = "to_code";
const SOURCE_COLUMN: &str = "source";

pub(crate) fn validate(conn: &Connection) -> Result<(), StoreError> {
    check_expenses(conn)?;
    check_saved_rates(conn)?;
    check_main_currency(conn)
}

fn check_expenses(conn: &Connection) -> Result<(), StoreError> {
    let mut statement = conn
        .prepare(
            "SELECT id, typeof(amount_minor), typeof(main_amount_minor), currency_code, main_currency_code,
                    rate_source, rate_date, spent_at, currency_exponent
             FROM expenses",
        )
        .map_err(invalid_backup)?;
    let mut rows = statement.query([]).map_err(invalid_backup)?;
    while let Some(row) = rows.next().map_err(invalid_backup)? {
        if let Some((column, problem)) = expense_problem(row)? {
            let expense_id: i64 = row.get(0).map_err(invalid_backup)?;
            return Err(refused(ErrorCode::BackupExpenseValue { expense_id, column: column.into(), problem }));
        }
    }
    Ok(())
}

type Problem = (&'static str, BackupValueProblem);

fn expense_problem(row: &Row) -> Result<Option<Problem>, StoreError> {
    if text(row, 1)? != Some(INTEGER_TYPE) {
        return Ok(Some((AMOUNT_COLUMN, BackupValueProblem::NonInteger)));
    }
    if text(row, 2)? != Some(INTEGER_TYPE) {
        return Ok(Some((MAIN_AMOUNT_COLUMN, BackupValueProblem::NonInteger)));
    }
    if !text(row, 3)?.is_some_and(known_currency) {
        return Ok(Some((CURRENCY_COLUMN, BackupValueProblem::Unknown)));
    }
    if !known_exponent(row.get_ref(8).map_err(invalid_backup)?) {
        return Ok(Some((EXPONENT_COLUMN, BackupValueProblem::ExponentOutOfRange)));
    }
    if !text(row, 4)?.is_some_and(known_currency) {
        return Ok(Some((MAIN_CURRENCY_COLUMN, BackupValueProblem::Unknown)));
    }
    if !text(row, 5)?.is_some_and(known_source) {
        return Ok(Some((RATE_SOURCE_COLUMN, BackupValueProblem::Unknown)));
    }
    if !text(row, 6)?.is_some_and(|rate_date| rate_date.trim().is_empty() || is_iso_date(rate_date)) {
        return Ok(Some((RATE_DATE_COLUMN, BackupValueProblem::Malformed)));
    }
    if text(row, 7)?.is_none() {
        return Ok(Some((SPENT_AT_COLUMN, BackupValueProblem::Unreadable)));
    }
    Ok(None)
}

fn check_saved_rates(conn: &Connection) -> Result<(), StoreError> {
    let mut statement = conn
        .prepare("SELECT rowid, from_code, to_code, rate_date, source FROM exchange_rates")
        .map_err(invalid_backup)?;
    let mut rows = statement.query([]).map_err(invalid_backup)?;
    while let Some(row) = rows.next().map_err(invalid_backup)? {
        if let Some((column, problem)) = saved_rate_problem(row)? {
            let rate_id: i64 = row.get(0).map_err(invalid_backup)?;
            return Err(refused(ErrorCode::BackupSavedRateValue { rate_id, column: column.into(), problem }));
        }
    }
    Ok(())
}

fn saved_rate_problem(row: &Row) -> Result<Option<(&'static str, SavedRateProblem)>, StoreError> {
    if !text(row, 1)?.is_some_and(known_currency) {
        return Ok(Some((FROM_CODE_COLUMN, SavedRateProblem::Unknown)));
    }
    if !text(row, 2)?.is_some_and(known_currency) {
        return Ok(Some((TO_CODE_COLUMN, SavedRateProblem::Unknown)));
    }
    if !text(row, 3)?.is_some_and(is_iso_date) {
        return Ok(Some((RATE_DATE_COLUMN, SavedRateProblem::Malformed)));
    }
    if !text(row, 4)?.is_some_and(known_source) {
        return Ok(Some((SOURCE_COLUMN, SavedRateProblem::Unknown)));
    }
    Ok(None)
}

fn check_main_currency(conn: &Connection) -> Result<(), StoreError> {
    let value: Option<String> = conn
        .query_row("SELECT value FROM app_state WHERE key = ?1", [MAIN_CURRENCY_KEY], |row| row.get(0))
        .optional()
        .map_err(invalid_backup)?;
    match value {
        Some(code) if !known_currency(&code) => Err(refused(ErrorCode::BackupMainCurrencyUnknown)),
        _ => Ok(()),
    }
}

fn text<'row>(row: &'row Row, index: usize) -> Result<Option<&'row str>, StoreError> {
    match row.get_ref(index).map_err(invalid_backup)? {
        ValueRef::Text(bytes) => Ok(std::str::from_utf8(bytes).ok()),
        _ => Ok(None),
    }
}

fn known_currency(code: &str) -> bool {
    lookup(code).is_some()
}

fn known_exponent(value: ValueRef) -> bool {
    match value {
        ValueRef::Integer(exponent) => u32::try_from(exponent).is_ok_and(|exponent| exponent <= MAX_CURRENCY_EXPONENT),
        _ => false,
    }
}

fn known_source(source: &str) -> bool {
    RateSource::parse(&source.trim().to_ascii_lowercase()).is_some()
}

fn is_iso_date(text: &str) -> bool {
    let date = text.trim();
    let shaped = date.len() == ISO_DATE_LENGTH
        && date.bytes().enumerate().all(|(index, byte)| {
            if ISO_DATE_DASHES.contains(&index) {
                byte == b'-'
            } else {
                byte.is_ascii_digit()
            }
        });
    shaped && NaiveDate::parse_from_str(date, BARE_DATE_FORMAT).is_ok()
}

fn refused(code: ErrorCode) -> StoreError {
    StoreError::Validation(code)
}

#[cfg(test)]
mod tests {
    use rusqlite::{params, Connection};

    use crate::error::StoreError;
    use crate::read::backup::validate_current_db;
    use crate::test_clock::fixed_now;

    fn candidate() -> Connection {
        let conn = Connection::open_in_memory().unwrap();
        crate::db::migrate(&conn, fixed_now()).unwrap();
        conn
    }

    fn insert(conn: &Connection, spent_at: &str) -> i64 {
        conn.execute(
            "INSERT INTO expenses (amount_minor, currency_code, currency_exponent, notes, spent_at, created_at, updated_at,
                 main_amount_minor, main_currency_code)
             VALUES (100, 'PHP', 2, '', ?1, '2026-01-01', '2026-01-01', 100, 'PHP')",
            [spent_at],
        )
        .unwrap();
        conn.last_insert_rowid()
    }

    fn with_spent_at(spent_at: &str) -> Connection {
        let conn = candidate();
        insert(&conn, spent_at);
        conn
    }

    fn with_expense_value(column: &str, value: rusqlite::types::Value) -> (Connection, i64) {
        let conn = candidate();
        let id = insert(&conn, "2026-07-07T12:00:00+08:00");
        conn.execute(&format!("UPDATE expenses SET {column} = ?1 WHERE id = ?2"), params![value, id]).unwrap();
        (conn, id)
    }

    fn with_rate(from_code: &str, to_code: &str, rate_date: &str, source: &str) -> Connection {
        let conn = candidate();
        conn.execute(
            "INSERT INTO exchange_rates (from_code, to_code, rate_date, rate, source, fetched_at)
             VALUES (?1, ?2, ?3, '56.5', ?4, '2026-11-14T00:00:00+00:00')",
            params![from_code, to_code, rate_date, source],
        )
        .unwrap();
        conn
    }

    fn refusal(conn: &Connection) -> String {
        match validate_current_db(conn) {
            Err(StoreError::Validation(code)) => code.to_string(),
            other => panic!("expected a refusal, got {other:?}"),
        }
    }

    fn assert_accepted(conn: &Connection, what: &str) {
        let result = validate_current_db(conn);
        assert!(result.is_ok(), "{what}: {result:?}");
    }

    fn text(value: &str) -> rusqlite::types::Value {
        rusqlite::types::Value::Text(value.into())
    }

    #[test]
    fn a_utc_spent_at_passes() {
        assert_accepted(&with_spent_at("2026-07-07T04:00:00Z"), "Z");
    }

    #[test]
    fn a_utc_spent_at_with_milliseconds_passes() {
        assert_accepted(&with_spent_at("2026-07-07T04:00:00.123Z"), ".sssZ");
    }

    #[test]
    fn an_offset_spent_at_passes() {
        assert_accepted(&with_spent_at("2026-07-07T12:00:00+08:00"), "+08:00");
        assert_accepted(&with_spent_at("2026-07-06T23:00:00-05:00"), "-05:00");
    }

    #[test]
    fn a_bare_date_spent_at_passes() {
        assert_accepted(&with_spent_at("2026-07-07"), "bare date");
    }

    #[test]
    fn a_space_separated_spent_at_passes() {
        assert_accepted(&with_spent_at("2026-07-07 12:00:00+08:00"), "space and offset");
        assert_accepted(&with_spent_at("2026-07-07 04:00:00Z"), "space and Z");
        assert_accepted(&with_spent_at("2026-07-07 12:00+08:00"), "space without seconds");
        assert_accepted(&with_spent_at("2026-07-07 12:00:00"), "space without offset");
    }

    #[test]
    fn every_other_shape_the_zone_crate_reads_passes() {
        for spent_at in [
            "2026-07-07t04:00:00z",
            "2026-07-07T12:00+08:00",
            "2026-07-07T04:00Z",
            "2026-07-07T12:00:00",
            "2026-07-07T12:00:00.250",
            "2026-07-07T12:00",
            " 2026-07-07 ",
            "2026-1-4",
            "2026-07-07 notes",
            "0000-01-01",
            "9999-12-31",
            "0000-01-01T00:00:00Z",
            "9999-12-31T23:59:59Z",
        ] {
            assert_accepted(&with_spent_at(spent_at), spent_at);
        }
    }

    #[test]
    fn a_spent_at_no_read_can_place_on_a_day_passes() {
        for spent_at in [
            "",
            "yesterday",
            "2026/07/07",
            "07/07/2026",
            "2026-13-01",
            "never",
        ] {
            assert_accepted(&with_spent_at(spent_at), spent_at);
        }
    }

    #[test]
    fn every_spent_at_shape_old_versions_stored_outside_four_digit_years_passes() {
        for spent_at in [
            "+10000-01-01",
            "+12026-07-08",
            "-0001-01-01",
            "-0001-12-31",
            "0000-01-01T00:00:00+08:00",
            "9999-12-31T23:00:00-05:00",
        ] {
            assert_accepted(&with_spent_at(spent_at), spent_at);
        }
    }

    #[test]
    fn a_spent_at_that_is_not_text_is_still_refused() {
        let (conn, _) = with_expense_value(
            "spent_at",
            rusqlite::types::Value::Blob(b"2026-07-07".to_vec()),
        );
        assert_eq!(
            refusal(&conn),
            "invalid backup: expense 1 has an unreadable spent_at"
        );
        let (conn, _) =
            with_expense_value("spent_at", rusqlite::types::Value::Blob(vec![0xFF, 0xFE]));
        assert_eq!(
            refusal(&conn),
            "invalid backup: expense 1 has an unreadable spent_at"
        );
    }

    #[test]
    fn a_row_with_an_unreadable_spent_at_is_still_refused_for_its_other_values() {
        for (column, value, problem) in [
            ("currency_code", text("XXX"), "an unknown currency_code"),
            ("rate_source", text("bank"), "an unknown rate_source"),
            ("rate_date", text("14/11/2026"), "a malformed rate_date"),
            (
                "amount_minor",
                rusqlite::types::Value::Real(1.5),
                "a non-integer amount_minor",
            ),
        ] {
            let conn = candidate();
            let id = insert(&conn, "+12026-07-08");
            conn.execute(
                &format!("UPDATE expenses SET {column} = ?1 WHERE id = ?2"),
                params![value, id],
            )
            .unwrap();
            assert_eq!(
                refusal(&conn),
                format!("invalid backup: expense {id} has {problem}"),
                "{column}"
            );
        }
    }

    #[test]
    fn non_integer_amounts_are_refused() {
        for (column, value) in [
            ("amount_minor", rusqlite::types::Value::Real(1.5)),
            ("amount_minor", text("12a")),
            ("main_amount_minor", rusqlite::types::Value::Real(2.5)),
            ("main_amount_minor", rusqlite::types::Value::Blob(vec![1])),
        ] {
            let (conn, id) = with_expense_value(column, value);
            assert_eq!(refusal(&conn), format!("invalid backup: expense {id} has a non-integer {column}"));
        }
    }

    #[test]
    fn a_currency_exponent_outside_what_import_accepts_is_refused() {
        for value in [
            rusqlite::types::Value::Integer(-1),
            rusqlite::types::Value::Integer(19),
            rusqlite::types::Value::Integer(64),
            rusqlite::types::Value::Real(2.5),
            text("two"),
        ] {
            let (conn, id) = with_expense_value("currency_exponent", value.clone());
            assert_eq!(
                refusal(&conn),
                format!("invalid backup: expense {id} has a currency_exponent outside 0-18"),
                "{value:?}"
            );
        }
    }

    #[test]
    fn every_currency_exponent_up_to_eighteen_passes() {
        for exponent in [0, 2, 3, 18] {
            let (conn, _) = with_expense_value("currency_exponent", rusqlite::types::Value::Integer(exponent));
            assert_accepted(&conn, &exponent.to_string());
        }
    }

    #[test]
    fn integer_text_amounts_are_stored_as_integers_and_pass() {
        let (conn, _) = with_expense_value("amount_minor", text("250"));
        assert_accepted(&conn, "integer text");
    }

    #[test]
    fn unknown_currency_codes_are_refused() {
        for column in ["currency_code", "main_currency_code"] {
            let (conn, id) = with_expense_value(column, text("XXX"));
            assert_eq!(refusal(&conn), format!("invalid backup: expense {id} has an unknown {column}"));
        }
    }

    #[test]
    fn currency_codes_match_like_the_currency_table_lookup() {
        let (conn, _) = with_expense_value("currency_code", text(" php "));
        assert_accepted(&conn, "lowercase code");
    }

    #[test]
    fn an_unknown_rate_source_is_refused() {
        for source in ["bank", "", "ecb provisional"] {
            let (conn, id) = with_expense_value("rate_source", text(source));
            assert_eq!(refusal(&conn), format!("invalid backup: expense {id} has an unknown rate_source"), "{source}");
        }
    }

    #[test]
    fn every_rate_source_the_app_reads_passes() {
        for source in ["same", "ecb", "ecb_provisional", "manual", "Manual", " ecb "] {
            let (conn, _) = with_expense_value("rate_source", text(source));
            assert_accepted(&conn, source);
        }
    }

    #[test]
    fn a_malformed_rate_date_is_refused() {
        for rate_date in ["2026-1-4", "14/11/2026", "2026-02-30", "2026-11-14T00:00:00Z", "+10000-01-01"] {
            let (conn, id) = with_expense_value("rate_date", text(rate_date));
            assert_eq!(refusal(&conn), format!("invalid backup: expense {id} has a malformed rate_date"), "{rate_date}");
        }
    }

    #[test]
    fn a_blank_or_iso_rate_date_passes() {
        for rate_date in ["", " ", "2026-11-14", " 2026-11-14 ", "0000-01-01", "9999-12-31"] {
            let (conn, _) = with_expense_value("rate_date", text(rate_date));
            assert_accepted(&conn, rate_date);
        }
    }

    #[test]
    fn saved_rates_with_bad_values_are_refused() {
        for (from_code, to_code, rate_date, source, problem) in [
            ("XXX", "PHP", "2026-11-14", "ecb", "an unknown from_code"),
            ("USD", "ZZZ", "2026-11-14", "ecb", "an unknown to_code"),
            ("USD", "PHP", "", "ecb", "a malformed rate_date"),
            ("USD", "PHP", "2026-11-31", "ecb", "a malformed rate_date"),
            ("USD", "PHP", "2026-11-14", "frankfurter", "an unknown source"),
        ] {
            assert_eq!(
                refusal(&with_rate(from_code, to_code, rate_date, source)),
                format!("invalid backup: saved exchange rate 1 has {problem}")
            );
        }
    }

    #[test]
    fn saved_rates_the_app_writes_pass() {
        for source in ["ecb", "ecb_provisional", "manual"] {
            assert_accepted(&with_rate("USD", "PHP", "2026-11-14", source), source);
        }
    }

    #[test]
    fn an_unknown_main_currency_setting_is_refused() {
        let conn = candidate();
        conn.execute(
            "INSERT INTO app_state (key, version, value, updated_at) VALUES (?1, 1, 'XXX', '2026-11-14')",
            [crate::currency::MAIN_CURRENCY_KEY],
        )
        .unwrap();
        assert_eq!(refusal(&conn), "invalid backup: the main currency setting is not a known currency");
        conn.execute("UPDATE app_state SET value = 'USD'", []).unwrap();
        assert_accepted(&conn, "known main currency");
    }

    #[test]
    fn the_first_bad_row_is_named_by_its_id() {
        let conn = candidate();
        insert(&conn, "2026-07-07");
        insert(&conn, "2026-07-08");
        let bad = insert(&conn, "never");
        let later = insert(&conn, "also never");
        conn.execute(
            "UPDATE expenses SET currency_code = 'XXX' WHERE id IN (?1, ?2)",
            [bad, later],
        )
        .unwrap();
        assert_eq!(
            refusal(&conn),
            format!("invalid backup: expense {bad} has an unknown currency_code")
        );
    }
}
