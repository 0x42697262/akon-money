#![allow(clippy::unwrap_used, clippy::expect_used)]

use std::fmt::Debug;
use std::path::PathBuf;

use chrono::{DateTime, Utc};
use rusqlite::Connection;
use store::error::{BackupValueProblem, ErrorCode, SavedRateProblem, StoreError};
use store::models::{NewExpense, NewTag, RateInput, RateSource};
use zone::DeviceZone;

const FIXED_NOW: &str = "2026-11-14T03:04:05+00:00";
const SPENT_AT: &str = "2026-07-07T12:00:00+08:00";
const HEADER: &str = "tags,spent_at,amount_minor";
const RATE_HEADER: &str =
    "tags,spent_at,amount_minor,currency_code,exchange_rate,rate_source,rate_date,main_amount_minor,main_currency_code";

fn now() -> DateTime<Utc> {
    FIXED_NOW.parse().unwrap()
}

fn mem() -> Connection {
    let conn = Connection::open_in_memory().unwrap();
    conn.execute_batch("PRAGMA foreign_keys=ON;").unwrap();
    store::db::migrate(&conn, now()).unwrap();
    conn
}

fn invalid<T: Debug>(result: Result<T, StoreError>) -> ErrorCode {
    match result {
        Err(error @ StoreError::Validation(_)) => error.code(),
        other => panic!("expected a validation error, got {other:?}"),
    }
}

fn expense(amount_minor: u64) -> NewExpense {
    NewExpense {
        amount_minor,
        spent_at: SPENT_AT.into(),
        ..Default::default()
    }
}

fn tag(name: &str, id: Option<i64>) -> NewTag {
    NewTag {
        id,
        name: name.into(),
        color: "#000000".into(),
        category: "Food".into(),
        is_transfer: false,
    }
}

fn csv(text: &str) -> ErrorCode {
    invalid(store::write::csv_import::expenses_from_csv(text))
}

fn imported(text: &str) -> ErrorCode {
    let rows = store::write::csv_import::expenses_from_csv(text).unwrap();
    invalid(store::write::csv_import::import_rows_summary(
        &mut mem(),
        rows,
        now(),
    ))
}

fn scratch(name: &str) -> PathBuf {
    let dir = std::env::temp_dir().join(format!("akon_error_codes_{}", std::process::id()));
    std::fs::create_dir_all(&dir).unwrap();
    let path = dir.join(name);
    if path.exists() {
        std::fs::remove_file(&path).unwrap();
    }
    path
}

fn candidate_file(name: &str, setup: &str) -> String {
    let path = scratch(name);
    let conn = Connection::open(&path).unwrap();
    conn.execute_batch(setup).unwrap();
    drop(conn);
    path.to_str().unwrap().to_string()
}

fn insert_expense(conn: &Connection, spent_at: &str) -> i64 {
    conn.execute(
        "INSERT INTO expenses (amount_minor, currency_code, currency_exponent, notes, spent_at, created_at, updated_at,
             main_amount_minor, main_currency_code)
         VALUES (100, 'PHP', 2, '', ?1, '2026-01-01', '2026-01-01', 100, 'PHP')",
        [spent_at],
    )
    .unwrap();
    conn.last_insert_rowid()
}

fn backup_value(column: &str, value: &str) -> ErrorCode {
    let conn = mem();
    let id = insert_expense(&conn, SPENT_AT);
    conn.execute(
        &format!("UPDATE expenses SET {column} = {value} WHERE id = ?1"),
        [id],
    )
    .unwrap();
    invalid(store::read::backup::validate_current_db(&conn))
}

fn expense_value(column: &str, problem: BackupValueProblem) -> ErrorCode {
    ErrorCode::BackupExpenseValue {
        expense_id: 1,
        column: column.into(),
        problem,
    }
}

#[test]
fn amount_expressions_and_conversions_name_their_failure() {
    use store::expression::{convert, evaluate_amount};
    assert_eq!(invalid(evaluate_amount("abc", 2)), ErrorCode::AmountInvalid);
    assert_eq!(invalid(evaluate_amount("1+", 2)), ErrorCode::AmountInvalid);
    assert_eq!(
        invalid(evaluate_amount("10-20", 2)),
        ErrorCode::AmountNotPositive
    );
    assert_eq!(invalid(evaluate_amount("5/0", 2)), ErrorCode::DivideByZero);
    assert_eq!(
        invalid(evaluate_amount("99999999999999999999", 2)),
        ErrorCode::AmountTooLarge
    );
    assert_eq!(invalid(convert(100, 2, "abc", 2)), ErrorCode::RateInvalid);
    assert_eq!(
        invalid(convert(1, 0, "0.0001", 2)),
        ErrorCode::ConversionRoundsToZero
    );
    assert_eq!(
        invalid(convert(u64::MAX, 0, "2", 0)),
        ErrorCode::AmountTooLarge
    );
}

#[test]
fn expense_writes_name_their_failure() {
    use store::write::expenses::create;
    assert_eq!(
        invalid(create(&mut mem(), &expense(0), now())),
        ErrorCode::AmountNotPositive
    );
    let long_note = NewExpense {
        notes: "n".repeat(65),
        ..expense(100)
    };
    assert_eq!(
        invalid(create(&mut mem(), &long_note, now())),
        ErrorCode::NoteTooLong { max_chars: 64 }
    );
    let undated = NewExpense {
        spent_at: "yesterday".into(),
        ..expense(100)
    };
    assert_eq!(
        invalid(create(&mut mem(), &undated, now())),
        ErrorCode::DateInvalid
    );
    assert_eq!(
        store::write::expenses::delete(&mut mem(), 999)
            .unwrap_err()
            .code(),
        ErrorCode::NotFound
    );
}

#[test]
fn currency_rules_name_their_failure() {
    use store::write::expenses::create;
    let unknown = NewExpense {
        currency_code: Some("XXX".into()),
        ..expense(100)
    };
    assert_eq!(
        invalid(create(&mut mem(), &unknown, now())),
        ErrorCode::UnknownCurrency { code: "XXX".into() }
    );
    let unrated = NewExpense {
        currency_code: Some("USD".into()),
        ..expense(100)
    };
    assert_eq!(
        invalid(create(&mut mem(), &unrated, now())),
        ErrorCode::RateRequired {
            currency: "USD".into()
        }
    );
    let mut broken_main = mem();
    store::write::app_state::put(
        &mut broken_main,
        store::currency::MAIN_CURRENCY_KEY,
        "XXX",
        now(),
    )
    .unwrap();
    assert_eq!(
        invalid(create(&mut broken_main, &expense(100), now())),
        ErrorCode::UnknownCurrency { code: "XXX".into() }
    );
}

#[test]
fn rebasing_names_the_missing_rate_and_the_rows_that_need_a_date() {
    let zone = DeviceZone::parse("Asia/Manila").unwrap();
    let mut conn = mem();
    store::write::expenses::create(&mut conn, &expense(100), now()).unwrap();
    let missing = store::write::currency::rebase_main_currency(&mut conn, "USD", &[], &zone, now());
    assert_eq!(
        invalid(missing),
        ErrorCode::RateMissing {
            currency: "PHP".into(),
            date: "2026-07-07".into()
        }
    );

    let conn_with_bad_date = mem();
    let id = insert_expense(&conn_with_bad_date, "yesterday");
    let mut conn = conn_with_bad_date;
    let rates = [(
        "PHP".to_string(),
        RateInput {
            rate: "0.017".into(),
            source: RateSource::Manual,
            date: "2026-07-07".into(),
        },
    )];
    let unreadable =
        store::write::currency::rebase_main_currency(&mut conn, "USD", &rates, &zone, now());
    assert_eq!(
        invalid(unreadable),
        ErrorCode::MainCurrencyNeedsDates { expense_id: id }
    );
}

#[test]
fn rebasing_refuses_every_row_that_needs_a_date_with_its_own_code() {
    let zone = DeviceZone::parse("Asia/Manila").unwrap();
    for spent_at in [
        "+12026-07-08",
        "-0001-01-01",
        "9999-12-31T23:00:00-05:00",
        "0000-01-01T00:00:00+08:00",
        "someday",
    ] {
        let mut conn = mem();
        let id = insert_expense(&conn, spent_at);
        let refused = store::write::currency::rebase_main_currency(&mut conn, "USD", &[], &zone, now());
        assert_eq!(invalid(refused), ErrorCode::MainCurrencyNeedsDates { expense_id: id }, "{spent_at}");
    }
}

#[test]
fn tag_writes_name_their_failure() {
    use store::write::tags::{create, rename_category, update};
    let mut conn = mem();
    assert_eq!(
        invalid(create(&mut conn, &tag(" ", None), now())),
        ErrorCode::TagNameRequired
    );
    assert_eq!(
        invalid(create(&mut conn, &tag("Ramen", Some(-1)), now())),
        ErrorCode::TagIdNegative
    );
    let first = create(&mut conn, &tag("Ramen", None), now()).unwrap();
    let second = create(&mut conn, &tag("Udon", None), now()).unwrap();
    assert_eq!(
        invalid(create(&mut conn, &tag("Ramen", None), now())),
        ErrorCode::TagNameTaken
    );
    assert_eq!(
        invalid(create(&mut conn, &tag("Soba", Some(first.id)), now())),
        ErrorCode::TagIdOrNameTaken
    );
    assert_eq!(
        invalid(update(&mut conn, second.id, &tag("Ramen", None), now())),
        ErrorCode::TagNameTaken
    );
    let renumbered = tag("Ramen", Some(second.id.saturating_add(100)));
    assert_eq!(
        invalid(update(&mut conn, second.id, &renumbered, now())),
        ErrorCode::TagIdOrNameTaken
    );
    assert_eq!(
        invalid(rename_category(&mut conn, "Food", " ", now())),
        ErrorCode::CategoryNameRequired
    );
}

#[test]
fn settings_and_schema_name_their_failure() {
    assert_eq!(
        invalid(store::write::app_state::put(&mut mem(), " ", "x", now())),
        ErrorCode::AppStateKeyBlank
    );
    let newer = Connection::open_in_memory().unwrap();
    newer.execute_batch("PRAGMA user_version = 99;").unwrap();
    assert_eq!(
        invalid(store::db::migrate(&newer, now())),
        ErrorCode::SchemaTooNew {
            version: 99,
            supported: 7
        }
    );
}

#[test]
fn csv_export_names_its_failure() {
    let zone = DeviceZone::parse("Asia/Manila").unwrap();
    assert_eq!(
        invalid(store::read::csv_export::csv_bytes(&mem(), &[], &zone)),
        ErrorCode::CsvColumnsRequired
    );
    let conn = mem();
    let rows = store::read::expenses::all(&conn).unwrap();
    assert_eq!(
        invalid(store::read::csv_export::expenses_to_csv_with_columns(
            &rows,
            &[],
            &zone
        )),
        ErrorCode::CsvColumnsRequired
    );
}

#[test]
fn csv_structure_failures_name_their_failure() {
    assert_eq!(csv(""), ErrorCode::CsvEmpty);
    assert_eq!(
        csv("tags,spent_at,amount_minor\r\n\"open"),
        ErrorCode::CsvUnterminatedQuote
    );
    assert_eq!(
        csv("tags,amount_minor\r\n,1.00\r\n"),
        ErrorCode::CsvColumnMissing {
            column: "spent_at".into()
        }
    );
    assert_eq!(
        csv(&format!("{HEADER}\r\n,2026-07-07,\r\n")),
        ErrorCode::CsvFieldRequired {
            line: 2,
            column: "amount_minor".into()
        }
    );
    assert_eq!(
        csv(&format!("{HEADER}\r\n,,1.00\r\n")),
        ErrorCode::CsvFieldRequired {
            line: 2,
            column: "spent_at".into()
        }
    );
    assert_eq!(
        csv(&format!("{HEADER}\r\n,2026-07-07,₱\r\n")),
        ErrorCode::CsvFieldRequired {
            line: 2,
            column: "amount_minor".into()
        }
    );
}

#[test]
fn csv_amount_and_currency_failures_carry_their_line() {
    let coded = "tags,spent_at,amount_minor,currency_code,currency_exponent";
    assert_eq!(
        csv(&format!("{coded}\r\n,2026-07-07,1,XXX,\r\n")),
        ErrorCode::CsvUnknownCurrency {
            line: 2,
            code: "XXX".into()
        }
    );
    assert_eq!(
        csv(&format!("{coded}\r\n,2026-07-07,1,,two\r\n")),
        ErrorCode::CsvExponentInvalid { line: 2 }
    );
    assert_eq!(
        csv(&format!("{coded}\r\n,2026-07-07,1500,JPY,2\r\n")),
        ErrorCode::CsvExponentMismatch {
            line: 2,
            declared: 2,
            currency: "JPY".into(),
            exponent: 0
        }
    );
    assert_eq!(
        csv(&format!("{coded}\r\n,2026-07-07,1,,19\r\n")),
        ErrorCode::CsvExponentTooLarge { line: 2, max: 18 }
    );
    assert_eq!(
        csv(&format!("{HEADER}\r\n,2026-07-07,1.x\r\n")),
        ErrorCode::CsvAmountInvalid { line: 2 }
    );
    assert_eq!(
        csv(&format!("{HEADER}\r\n,2026-07-07,abc\r\n")),
        ErrorCode::CsvAmountInvalid { line: 2 }
    );
    assert_eq!(
        csv(&format!("{HEADER}\r\n,2026-07-07,1.234\r\n")),
        ErrorCode::CsvAmountTooPrecise {
            line: 2,
            exponent: 2
        }
    );
    assert_eq!(
        csv(&format!(
            "{HEADER}\r\n,2026-07-07,999999999999999999.99\r\n"
        )),
        ErrorCode::CsvAmountTooLarge { line: 2 }
    );
    assert_eq!(
        csv(&format!("{HEADER}\r\n,someday,1.00\r\n")),
        ErrorCode::CsvDateInvalid { line: 2 }
    );
}

#[test]
fn csv_rate_column_failures_carry_their_line() {
    let row = |cells: &str| {
        format!("{RATE_HEADER}\r\n,2026-07-07,1.00,PHP,1,same,,100,PHP\r\n{cells}\r\n")
    };
    assert_eq!(
        csv(&row(",2026-07-07,20.00,USD,63.8,bank,2026-07-07,1276,PHP")),
        ErrorCode::CsvUnknownRateSource {
            line: 3,
            rate_source: "bank".into()
        }
    );
    assert_eq!(
        csv(&row(",2026-07-07,20.00,USD,63.8,,2026-07-07,1276,PHP")),
        ErrorCode::CsvRateSourceRequired { line: 3 }
    );
    assert_eq!(
        csv(&row(",2026-07-07,20.00,USD,63.8,ecb,2026-07-07,1276,QQQ")),
        ErrorCode::CsvUnknownMainCurrency {
            line: 3,
            code: "QQQ".into()
        }
    );
    assert_eq!(
        csv(&row(",2026-07-07,20.00,USD,63.8,ecb,2026-07-07,12.5,PHP")),
        ErrorCode::CsvMainAmountInvalid { line: 3 }
    );
}

#[test]
fn csv_import_failures_carry_their_line_and_values() {
    let row = |cells: &str| {
        format!("{RATE_HEADER}\r\n,2026-07-07,1.00,PHP,1,same,,100,PHP\r\n{cells}\r\n")
    };
    assert_eq!(
        imported(&row(
            ",2026-07-07,20.00,USD,63.813,ecb,2026-07-07,127626,USD"
        )),
        ErrorCode::CsvMainCurrencyMismatch {
            line: 3,
            row_main: "USD".into(),
            main: "PHP".into()
        }
    );
    assert_eq!(
        imported(&row(
            ",2026-07-07,20.00,USD,63.813,ecb,2026-07-07,127627,PHP"
        )),
        ErrorCode::CsvMainAmountMismatch {
            line: 3,
            expected: 127_627,
            converted: 127_626
        }
    );
    assert_eq!(
        imported(&row(",2026-07-07,12.34,PHP,,manual,,,")),
        ErrorCode::CsvRateSourceNotForMain {
            line: 3,
            rate_source: "manual".into(),
            main: "PHP".into()
        }
    );
    assert_eq!(
        imported(&row(",2026-07-07,12.34,PHP,1,same,,999,PHP")),
        ErrorCode::CsvMainAmountNotAmount {
            line: 3,
            main_amount: 999,
            amount: 1_234,
            main: "PHP".into()
        }
    );
    assert_eq!(
        imported(&row(",2026-07-07,12.34,,,,,1235,")),
        ErrorCode::CsvMainAmountNotAmount {
            line: 3,
            main_amount: 1_235,
            amount: 1_234,
            main: "PHP".into()
        }
    );
    assert_eq!(
        imported(&row(",2026-07-07,20.00,USD,,,,,")),
        ErrorCode::CsvRateRequired {
            line: 3,
            currency: "USD".into(),
            main: "PHP".into()
        }
    );
    assert_eq!(
        imported(&row(
            ",2026-07-07,20.00,USD,63.813,same,2026-07-07,127626,PHP"
        )),
        ErrorCode::CsvSameSourceForeign {
            line: 3,
            main: "PHP".into()
        }
    );
    assert_eq!(
        imported(&row(",2026-07-07,20.00,USD,abc,ecb,2026-07-07,127626,PHP")),
        ErrorCode::CsvRateInvalid { line: 3 }
    );
    assert_eq!(
        imported(&row(
            ",2026-07-07,20.00,USD,63.813,ecb,07/07/2026,127626,PHP"
        )),
        ErrorCode::CsvRateDateInvalid { line: 3 }
    );
    assert_eq!(
        imported(&row(",2026-07-07,20.00,USD,63.813,ecb,2026-07-07,,")),
        ErrorCode::CsvMainColumnsRequired {
            line: 3,
            currency: "USD".into()
        }
    );
    assert_eq!(
        imported(&format!("{HEADER}\r\n99,2026-07-07,1.00\r\n")),
        ErrorCode::CsvUnknownTagId { id: 99 }
    );
}

#[test]
fn backup_file_checks_name_their_failure() {
    use store::read::backup::validate_db_file;
    let garbage = scratch("garbage.db");
    std::fs::write(
        &garbage,
        b"not a database at all, just synthetic bytes that are long enough",
    )
    .unwrap();
    assert!(matches!(
        invalid(validate_db_file(garbage.to_str().unwrap())),
        ErrorCode::BackupUnreadable { .. }
    ));

    let unversioned = candidate_file("unversioned.db", "CREATE TABLE expenses (id INTEGER);");
    assert_eq!(
        invalid(validate_db_file(&unversioned)),
        ErrorCode::BackupSchemaUnsupported { version: 0 }
    );
    let newer = candidate_file(
        "newer.db",
        "CREATE TABLE expenses (id INTEGER); PRAGMA user_version = 8;",
    );
    assert_eq!(
        invalid(validate_db_file(&newer)),
        ErrorCode::BackupSchemaUnsupported { version: 8 }
    );
    let tableless = candidate_file(
        "tableless.db",
        "CREATE TABLE other (id INTEGER); PRAGMA user_version = 7;",
    );
    assert_eq!(
        invalid(validate_db_file(&tableless)),
        ErrorCode::BackupTableMissing {
            table: "expenses".into()
        }
    );

    let dangling = scratch("dangling.db");
    let conn = store::db::open(dangling.to_str().unwrap(), now()).unwrap();
    conn.execute_batch(
        "PRAGMA foreign_keys=OFF; INSERT INTO expense_tags (expense_id, tag_id) VALUES (999, 999);",
    )
    .unwrap();
    drop(conn);
    assert_eq!(
        invalid(validate_db_file(dangling.to_str().unwrap())),
        ErrorCode::BackupForeignKeysFailed
    );
    let mut live = mem();
    let restored =
        store::write::backup::restore_from_file(&mut live, dangling.to_str().unwrap(), now());
    assert_eq!(invalid(restored), ErrorCode::BackupForeignKeysFailed);
}

#[test]
fn backup_value_checks_name_the_row_column_and_problem() {
    use BackupValueProblem::{
        ExponentOutOfRange, Malformed, NonInteger, Unknown, Unreadable,
    };
    assert_eq!(
        backup_value("amount_minor", "1.5"),
        expense_value("amount_minor", NonInteger)
    );
    assert_eq!(
        backup_value("main_amount_minor", "'12a'"),
        expense_value("main_amount_minor", NonInteger)
    );
    assert_eq!(
        backup_value("currency_code", "'XXX'"),
        expense_value("currency_code", Unknown)
    );
    assert_eq!(
        backup_value("currency_exponent", "19"),
        expense_value("currency_exponent", ExponentOutOfRange)
    );
    assert_eq!(
        backup_value("main_currency_code", "'XXX'"),
        expense_value("main_currency_code", Unknown)
    );
    assert_eq!(
        backup_value("rate_source", "'bank'"),
        expense_value("rate_source", Unknown)
    );
    assert_eq!(
        backup_value("rate_date", "'07/07/2026'"),
        expense_value("rate_date", Malformed)
    );
    assert_eq!(
        backup_value("spent_at", "X'32303236'"),
        expense_value("spent_at", Unreadable)
    );
    for needs_a_date in ["'yesterday'", "'+10000-01-01'"] {
        let conn = mem();
        let id = insert_expense(&conn, SPENT_AT);
        conn.execute(&format!("UPDATE expenses SET spent_at = {needs_a_date} WHERE id = ?1"), [id]).unwrap();
        assert!(store::read::backup::validate_current_db(&conn).is_ok(), "{needs_a_date}");
    }

    let conn = mem();
    conn.execute(
        "INSERT INTO exchange_rates (from_code, to_code, rate_date, rate, source, fetched_at)
         VALUES ('XXX', 'PHP', '2026-07-07', '56.5', 'ecb', '2026-11-14T00:00:00+00:00')",
        [],
    )
    .unwrap();
    assert_eq!(
        invalid(store::read::backup::validate_current_db(&conn)),
        ErrorCode::BackupSavedRateValue {
            rate_id: 1,
            column: "from_code".into(),
            problem: SavedRateProblem::Unknown
        }
    );

    let mut conn = mem();
    store::write::app_state::put(&mut conn, store::currency::MAIN_CURRENCY_KEY, "XXX", now())
        .unwrap();
    assert_eq!(
        invalid(store::read::backup::validate_current_db(&conn)),
        ErrorCode::BackupMainCurrencyUnknown
    );

    let conn = mem();
    conn.execute_batch("PRAGMA user_version = 6;").unwrap();
    assert_eq!(
        invalid(store::read::backup::validate_current_db(&conn)),
        ErrorCode::BackupSchemaMismatch {
            expected: 7,
            found: 6
        }
    );
}

#[test]
fn backup_integrity_failures_name_their_failure() {
    let path = scratch("damaged.db");
    let conn = Connection::open(&path).unwrap();
    conn.execute_batch(
        "PRAGMA page_size = 1024; CREATE TABLE expenses (id INTEGER PRIMARY KEY, note TEXT);
         CREATE INDEX expenses_note ON expenses (note);",
    )
    .unwrap();
    for index in 0..400 {
        conn.execute(
            "INSERT INTO expenses (note) VALUES (?1)",
            [format!("synthetic note {index:04}")],
        )
        .unwrap();
    }
    let root: i64 = conn
        .query_row(
            "SELECT rootpage FROM sqlite_master WHERE name = 'expenses_note'",
            [],
            |row| row.get(0),
        )
        .unwrap();
    drop(conn);
    let mut bytes = std::fs::read(&path).unwrap();
    let start = usize::try_from(root - 1).unwrap() * 1024;
    bytes[start..start + 8].fill(0xFF);
    std::fs::write(&path, bytes).unwrap();
    let code = invalid(store::read::backup::validate_db_file(
        path.to_str().unwrap(),
    ));
    assert!(
        matches!(code, ErrorCode::BackupIntegrityFailed { ref result } if !result.is_empty()),
        "{code:?}"
    );
}

#[test]
fn every_code_has_a_detail_without_personal_values() {
    let mismatch = ErrorCode::CsvMainAmountMismatch {
        line: 3,
        expected: 127_627,
        converted: 127_626,
    };
    assert_eq!(
        mismatch.to_string(),
        "line 3: main_amount_minor does not match the exchange rate"
    );
    let contradiction = ErrorCode::CsvMainAmountNotAmount {
        line: 3,
        main_amount: 999,
        amount: 1_234,
        main: "PHP".into(),
    };
    assert_eq!(
        contradiction.to_string(),
        "line 3: main_amount_minor does not match amount_minor of a PHP row; check its currency_code"
    );
}
