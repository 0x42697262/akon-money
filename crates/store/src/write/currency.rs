use chrono::{DateTime, Utc};
use zone::DeviceZone;
use rusqlite::{params, Connection};

use crate::currency::{lookup, Currency, DEFAULT_MAIN_CURRENCY, MAIN_CURRENCY_KEY};
use crate::error::{ErrorCode, StoreError};
use crate::models::{RateInput, RateSource};

pub struct Conversion {
    pub currency: &'static Currency,
    pub main: &'static Currency,
    pub main_amount_minor: u64,
    pub rate: String,
    pub source: RateSource,
    pub rate_date: String,
}

const SAME_RATE: &str = "1";

fn known(code: &str) -> Result<&'static Currency, StoreError> {
    lookup(code).ok_or_else(|| StoreError::Validation(ErrorCode::UnknownCurrency { code: code.trim().to_string() }))
}

pub fn main_currency(conn: &Connection) -> Result<&'static Currency, StoreError> {
    match crate::read::app_state::get(conn, MAIN_CURRENCY_KEY) {
        Ok(entry) => known(&entry.value),
        Err(StoreError::NotFound) => known(DEFAULT_MAIN_CURRENCY),
        Err(other) => Err(other),
    }
}

fn same(currency: &'static Currency, amount_minor: u64) -> Conversion {
    Conversion {
        currency,
        main: currency,
        main_amount_minor: amount_minor,
        rate: SAME_RATE.to_string(),
        source: RateSource::Same,
        rate_date: String::new(),
    }
}

fn converted(
    currency: &'static Currency,
    main: &'static Currency,
    amount_minor: u64,
    rate: &RateInput,
) -> Result<Conversion, StoreError> {
    if currency.code == main.code {
        return Ok(same(currency, amount_minor));
    }
    let main_amount_minor = crate::expression::convert(amount_minor, currency.exponent, &rate.rate, main.exponent)?;
    Ok(Conversion {
        currency,
        main,
        main_amount_minor,
        rate: rate.rate.trim().to_string(),
        source: rate.source,
        rate_date: rate.date.clone(),
    })
}

pub(crate) fn convert_for(
    conn: &Connection,
    amount_minor: u64,
    currency_code: Option<&str>,
    rate: Option<&RateInput>,
) -> Result<Conversion, StoreError> {
    let main = main_currency(conn)?;
    let currency = match currency_code {
        Some(code) => known(code)?,
        None => main,
    };
    if currency.code == main.code {
        return Ok(same(main, amount_minor));
    }
    let rate = rate.ok_or_else(|| StoreError::Validation(ErrorCode::RateRequired { currency: currency.code.to_string() }))?;
    converted(currency, main, amount_minor, rate)
}

/// The `YYYY-MM-DD` date `spent_at` falls on in the device zone, as used for rate lookups.
pub fn rate_date_for(spent_at: &str, zone: &DeviceZone) -> Option<String> {
    zone.local_date_key(spent_at)
}

pub fn remember_rate(conn: &Connection, from_code: &str, to_code: &str, rate: &RateInput, now: DateTime<Utc>) -> Result<(), StoreError> {
    crate::expression::parse_rate(&rate.rate)?;
    conn.execute(
        "INSERT INTO exchange_rates (from_code, to_code, rate_date, rate, source, fetched_at)
         VALUES (?1, ?2, ?3, ?4, ?5, ?6)
         ON CONFLICT(from_code, to_code, rate_date) DO UPDATE SET
            rate = excluded.rate, source = excluded.source, fetched_at = excluded.fetched_at",
        params![
            known(from_code)?.code,
            known(to_code)?.code,
            rate.date,
            rate.rate.trim(),
            rate.source.as_str(),
            now.to_rfc3339()
        ],
    )?;
    Ok(())
}

fn positive_minor(stored: i64) -> u64 {
    u64::try_from(stored).unwrap_or_default()
}

fn update_row(conn: &Connection, id: i64, conversion: &Conversion) -> Result<(), StoreError> {
    conn.execute(
        "UPDATE expenses SET main_amount_minor = ?2, main_currency_code = ?3, exchange_rate = ?4,
            rate_source = ?5, rate_date = ?6 WHERE id = ?1",
        params![
            id,
            conversion.main_amount_minor as i64,
            conversion.main.code,
            conversion.rate,
            conversion.source.as_str(),
            conversion.rate_date
        ],
    )?;
    Ok(())
}

pub fn apply_rate(conn: &mut Connection, from_code: &str, rate: &RateInput, now: DateTime<Utc>) -> Result<usize, StoreError> {
    let currency = known(from_code)?;
    let tx = conn.transaction()?;
    let main = main_currency(&tx)?;
    remember_rate(&tx, currency.code, main.code, rate, now)?;
    let rows: Vec<(i64, u64)> = {
        let mut statement = tx.prepare(
            "SELECT id, amount_minor FROM expenses
             WHERE currency_code = ?1 AND main_currency_code = ?2 AND rate_date = ?3 AND rate_source = ?4
                 AND amount_minor > 0",
        )?;
        let mapped = statement.query_map(
            params![currency.code, main.code, rate.date, RateSource::EcbProvisional.as_str()],
            |row| Ok((row.get::<_, i64>(0)?, positive_minor(row.get(1)?))),
        )?;
        mapped.collect::<rusqlite::Result<Vec<_>>>()?
    };
    for (id, amount_minor) in &rows {
        update_row(&tx, *id, &converted(currency, main, *amount_minor, rate)?)?;
    }
    tx.commit()?;
    Ok(rows.len())
}

pub fn rebase_main_currency(
    conn: &mut Connection,
    new_main_code: &str,
    rates: &[(String, RateInput)],
    zone: &DeviceZone,
    now: DateTime<Utc>,
) -> Result<usize, StoreError> {
    let main = known(new_main_code)?;
    let tx = conn.transaction()?;
    let rows: Vec<(i64, u64, String, String)> = {
        let mut statement = tx.prepare(
            "SELECT id, amount_minor, currency_code, spent_at FROM expenses WHERE amount_minor > 0",
        )?;
        let mapped = statement.query_map([], |row| {
            Ok((
                row.get::<_, i64>(0)?,
                positive_minor(row.get(1)?),
                row.get(2)?,
                row.get(3)?,
            ))
        })?;
        mapped.collect::<rusqlite::Result<Vec<_>>>()?
    };
    for (id, amount_minor, currency_code, spent_at) in &rows {
        let currency = known(currency_code)?;
        let conversion = if currency.code == main.code {
            same(main, *amount_minor)
        } else {
            let needs_date = StoreError::Validation(ErrorCode::MainCurrencyNeedsDates { expense_id: *id });
            if crate::spent_at::needs_date(spent_at, zone) {
                return Err(needs_date);
            }
            let date = rate_date_for(spent_at, zone).ok_or(needs_date)?;
            let rate = rates
                .iter()
                .find(|(code, rate)| lookup(code).is_some_and(|found| found.code == currency.code) && rate.date == date)
                .map(|(_, rate)| rate)
                .ok_or_else(|| StoreError::Validation(ErrorCode::RateMissing { currency: currency.code.to_string(), date: date.clone() }))?;
            remember_rate(&tx, currency.code, main.code, rate, now)?;
            converted(currency, main, *amount_minor, rate)?
        };
        update_row(&tx, *id, &conversion)?;
    }
    crate::write::app_state::put_in(&tx, MAIN_CURRENCY_KEY, main.code, now)?;
    tx.commit()?;
    Ok(rows.len())
}

#[cfg(test)]
mod tests {
    use rusqlite::Connection;

    use crate::error::StoreError;
    use crate::models::{NewExpense, RateInput, RateSource};
    use crate::read;
    use crate::write;
    use crate::test_clock::{fixed_now, FIXED_NOW};
    use crate::write::currency::{apply_rate, main_currency, rebase_main_currency, remember_rate};

    const MANILA: &str = "Asia/Manila";

    fn manila() -> zone::DeviceZone {
        zone::DeviceZone::parse(MANILA).unwrap()
    }

    fn mem() -> Connection {
        let conn = Connection::open_in_memory().unwrap();
        conn.execute_batch("PRAGMA foreign_keys=ON;").unwrap();
        crate::db::migrate(&conn, fixed_now()).unwrap();
        conn
    }

    fn rate(value: &str, source: RateSource, date: &str) -> RateInput {
        RateInput { rate: value.into(), source, date: date.into() }
    }

    fn expense(amount_minor: u64, currency: Option<&str>, rate: Option<RateInput>, date: &str) -> NewExpense {
        NewExpense {
            amount_minor,
            spent_at: format!("{date}T12:00:00+08:00"),
            currency_code: currency.map(String::from),
            rate,
            ..Default::default()
        }
    }

    #[test]
    fn main_currency_defaults_to_php_and_follows_app_state() {
        let mut conn = mem();
        assert_eq!(main_currency(&conn).unwrap().code, "PHP");
        write::app_state::put(&mut conn, crate::currency::MAIN_CURRENCY_KEY, "usd", fixed_now()).unwrap();
        assert_eq!(main_currency(&conn).unwrap().code, "USD");
    }

    #[test]
    fn a_main_currency_expense_needs_no_rate() {
        let mut conn = mem();
        let record = write::expenses::create(&mut conn, &expense(24_500, None, None, "2026-11-14"), fixed_now()).unwrap();
        assert_eq!((record.main_amount_minor, record.exchange_rate.as_str(), record.rate_source.as_str()), (24_500, "1", "same"));
        assert_eq!(record.amount_display, "₱245.00");
    }

    #[test]
    fn a_foreign_expense_is_converted_exactly_and_keeps_its_original_amount() {
        let mut conn = mem();
        let record = write::expenses::create(
            &mut conn,
            &expense(2_000, Some("usd"), Some(rate("63.813", RateSource::Ecb, "2026-11-13")), "2026-11-14"),
            fixed_now(),
        )
        .unwrap();
        assert_eq!(record.currency_code, "USD");
        assert_eq!(record.amount_display, "$20.00");
        assert_eq!(record.main_amount_minor, 127_626);
        assert_eq!(record.main_amount_display, "₱1,276.26");
        assert_eq!((record.rate_source.as_str(), record.rate_date.as_str()), ("ecb", "2026-11-13"));
    }

    #[test]
    fn zero_decimal_currencies_use_their_own_exponent() {
        let mut conn = mem();
        let record = write::expenses::create(
            &mut conn,
            &expense(1_500, Some("JPY"), Some(rate("0.39875", RateSource::Manual, "2025-04-15")), "2025-04-15"),
            fixed_now(),
        )
        .unwrap();
        assert_eq!(record.amount_display, "¥1,500");
        assert_eq!(record.main_amount_minor, 59_813);
    }

    #[test]
    fn foreign_expenses_without_a_valid_rate_or_currency_are_rejected() {
        let mut conn = mem();
        for bad in [
            expense(2_000, Some("USD"), None, "2026-11-14"),
            expense(2_000, Some("USD"), Some(rate("0", RateSource::Manual, "2026-11-14")), "2026-11-14"),
            expense(2_000, Some("USD"), Some(rate("abc", RateSource::Manual, "2026-11-14")), "2026-11-14"),
            expense(2_000, Some("XXX"), Some(rate("1", RateSource::Manual, "2026-11-14")), "2026-11-14"),
        ] {
            assert!(matches!(write::expenses::create(&mut conn, &bad, fixed_now()), Err(StoreError::Validation(_))));
        }
        assert_eq!(read::expenses::all(&conn).unwrap().len(), 0);
    }

    fn fetched_at(conn: &Connection) -> String {
        conn.query_row("SELECT fetched_at FROM exchange_rates", [], |row| row.get(0)).unwrap()
    }

    #[test]
    fn remembered_rates_stamp_the_clock_they_are_given() {
        let conn = mem();
        let later = fixed_now() + chrono::Duration::hours(1);
        remember_rate(&conn, "USD", "PHP", &rate("63.8", RateSource::Manual, "2026-11-14"), fixed_now()).unwrap();
        assert_eq!(fetched_at(&conn), FIXED_NOW);
        remember_rate(&conn, "USD", "PHP", &rate("64.1", RateSource::Ecb, "2026-11-14"), later).unwrap();
        assert_eq!(fetched_at(&conn), later.to_rfc3339());
    }

    #[test]
    fn remembered_rates_are_stored_and_replaced() {
        let conn = mem();
        remember_rate(&conn, "USD", "PHP", &rate("63.8", RateSource::Manual, "2026-11-14"), fixed_now()).unwrap();
        remember_rate(&conn, "USD", "PHP", &rate("64.1", RateSource::Ecb, "2026-11-14"), fixed_now()).unwrap();
        let stored = read::currency::rate(&conn, "USD", "PHP", "2026-11-14").unwrap().unwrap();
        assert_eq!((stored.rate.as_str(), stored.source.as_str()), ("64.1", "ecb"));
        assert_eq!(read::currency::latest_rate(&conn, "USD", "PHP").unwrap().unwrap().rate, "64.1");
    }

    #[test]
    fn an_official_rate_replaces_provisional_ones_only() {
        let mut conn = mem();
        let provisional = write::expenses::create(
            &mut conn,
            &expense(1_000, Some("USD"), Some(rate("60", RateSource::EcbProvisional, "2026-11-14")), "2026-11-14"),
            fixed_now(),
        )
        .unwrap();
        let manual = write::expenses::create(
            &mut conn,
            &expense(1_000, Some("USD"), Some(rate("50", RateSource::Manual, "2026-11-14")), "2026-11-14"),
            fixed_now(),
        )
        .unwrap();
        assert_eq!(read::currency::provisional_needs(&conn).unwrap().len(), 1);

        let changed = apply_rate(&mut conn, "USD", &rate("63", RateSource::Ecb, "2026-11-14"), fixed_now()).unwrap();

        assert_eq!(changed, 1);
        assert_eq!(read::expenses::get(&conn, provisional.id).unwrap().main_amount_minor, 63_000);
        assert_eq!(read::expenses::get(&conn, manual.id).unwrap().main_amount_minor, 50_000);
        assert!(read::currency::provisional_needs(&conn).unwrap().is_empty());
    }

    #[test]
    fn rebasing_converts_every_expense_or_none() {
        let mut conn = mem();
        let peso = write::expenses::create(&mut conn, &expense(12_762, None, None, "2026-11-14"), fixed_now()).unwrap();
        let dollar = write::expenses::create(
            &mut conn,
            &expense(2_000, Some("USD"), Some(rate("63.81", RateSource::Ecb, "2026-11-14")), "2026-11-14"),
            fixed_now(),
        )
        .unwrap();

        let needs = read::currency::rebase_needs(&conn, "USD", &manila()).unwrap();
        assert_eq!(needs.len(), 1);
        assert_eq!((needs[0].from_code.as_str(), needs[0].rate_date.as_str()), ("PHP", "2026-11-14"));

        assert!(rebase_main_currency(&mut conn, "USD", &[], &manila(), fixed_now()).is_err());
        assert_eq!(main_currency(&conn).unwrap().code, "PHP");
        assert_eq!(read::expenses::get(&conn, peso.id).unwrap().main_currency_code, "PHP");

        let changed = rebase_main_currency(
            &mut conn,
            "USD",
            &[("PHP".to_string(), rate("0.01567", RateSource::Ecb, "2026-11-14"))],
            &manila(),
            fixed_now(),
        )
        .unwrap();

        assert_eq!(changed, 2);
        assert_eq!(main_currency(&conn).unwrap().code, "USD");
        let peso_after = read::expenses::get(&conn, peso.id).unwrap();
        assert_eq!((peso_after.main_amount_minor, peso_after.main_currency_code.as_str()), (200, "USD"));
        let dollar_after = read::expenses::get(&conn, dollar.id).unwrap();
        assert_eq!((dollar_after.main_amount_minor, dollar_after.rate_source.as_str()), (2_000, "same"));
    }

    const NON_POSITIVE: [i64; 3] = [-1, 0, i64::MIN];

    fn insert_stored(
        conn: &Connection,
        amount: i64,
        currency: &str,
        source: &str,
        spent_on: &str,
    ) -> i64 {
        conn.execute(
            "INSERT INTO expenses (amount_minor, currency_code, notes, spent_at, created_at, updated_at,
                 main_amount_minor, main_currency_code, exchange_rate, rate_source, rate_date)
             VALUES (?1, ?2, '', ?3, ?3, ?3, ?1, 'PHP', '1', ?4, ?3)",
            rusqlite::params![amount, currency, spent_on, source],
        )
        .unwrap();
        conn.last_insert_rowid()
    }

    fn stored(conn: &Connection, id: i64) -> (i64, String, String, String) {
        let record = read::expenses::get(conn, id).unwrap();
        (
            record.main_amount_minor,
            record.main_currency_code,
            record.exchange_rate,
            record.rate_source,
        )
    }

    #[test]
    fn rebasing_skips_negative_and_zero_rows_and_leaves_them_unchanged() {
        let mut conn = mem();
        let peso = write::expenses::create(
            &mut conn,
            &expense(12_762, None, None, "2026-11-14"),
            fixed_now(),
        )
        .unwrap();
        let skipped: Vec<i64> = NON_POSITIVE
            .iter()
            .map(|amount| insert_stored(&conn, *amount, "PHP", "same", "2026-11-13"))
            .collect();
        let before: Vec<_> = skipped.iter().map(|id| stored(&conn, *id)).collect();

        let needs = read::currency::rebase_needs(&conn, "USD", &manila()).unwrap();
        assert_eq!(
            needs
                .iter()
                .map(|need| need.rate_date.as_str())
                .collect::<Vec<_>>(),
            vec!["2026-11-14"]
        );
        let changed = rebase_main_currency(
            &mut conn,
            "USD",
            &[(
                "PHP".to_string(),
                rate("0.01567", RateSource::Ecb, "2026-11-14"),
            )],
            &manila(),
            fixed_now(),
        )
        .unwrap();

        assert_eq!(changed, 1);
        assert_eq!(
            read::expenses::get(&conn, peso.id)
                .unwrap()
                .main_amount_minor,
            200
        );
        assert_eq!(
            skipped
                .iter()
                .map(|id| stored(&conn, *id))
                .collect::<Vec<_>>(),
            before
        );
    }

    #[test]
    fn an_official_rate_skips_negative_and_zero_provisional_rows() {
        let mut conn = mem();
        let provisional = write::expenses::create(
            &mut conn,
            &expense(
                1_000,
                Some("USD"),
                Some(rate("60", RateSource::EcbProvisional, "2026-11-14")),
                "2026-11-14",
            ),
            fixed_now(),
        )
        .unwrap();
        let skipped: Vec<i64> = NON_POSITIVE
            .iter()
            .map(|amount| insert_stored(&conn, *amount, "USD", "ecb_provisional", "2026-11-14"))
            .collect();
        let before: Vec<_> = skipped.iter().map(|id| stored(&conn, *id)).collect();

        let changed = apply_rate(
            &mut conn,
            "USD",
            &rate("63", RateSource::Ecb, "2026-11-14"),
            fixed_now(),
        )
        .unwrap();

        assert_eq!(changed, 1);
        assert_eq!(
            read::expenses::get(&conn, provisional.id)
                .unwrap()
                .main_amount_minor,
            63_000
        );
        assert_eq!(
            skipped
                .iter()
                .map(|id| stored(&conn, *id))
                .collect::<Vec<_>>(),
            before
        );
        assert!(read::currency::provisional_needs(&conn).unwrap().is_empty());
    }

    #[test]
    fn rebasing_looks_up_each_rate_on_the_device_zone_date_of_its_instant() {
        let mut conn = mem();
        let berlin = zone::DeviceZone::parse("Europe/Berlin").unwrap();
        for spent_at in ["2026-03-31T22:30:00Z", "2026-03-28T23:30:00Z", "2026-03-15"] {
            let peso = NewExpense { amount_minor: 1_000, spent_at: spent_at.into(), ..Default::default() };
            write::expenses::create(&mut conn, &peso, fixed_now()).unwrap();
        }

        let needs = read::currency::rebase_needs(&conn, "EUR", &berlin).unwrap();
        let dates: Vec<&str> = needs.iter().map(|need| need.rate_date.as_str()).collect();
        assert_eq!(dates, vec!["2026-03-15", "2026-03-29", "2026-04-01"]);

        let rates: Vec<(String, RateInput)> =
            dates.iter().map(|date| ("PHP".to_string(), rate("0.016", RateSource::Ecb, date))).collect();
        assert_eq!(rebase_main_currency(&mut conn, "EUR", &rates, &berlin, fixed_now()).unwrap(), 3);
    }
}
