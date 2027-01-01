use rusqlite::{params, Connection, OptionalExtension};

use crate::error::StoreError;
use crate::models::{RateNeed, StoredRate};

use std::collections::BTreeSet;

use crate::currency::lookup;
use crate::models::RateSource;
use crate::spent_at::needs_date;
use crate::write::currency::rate_date_for;
use zone::DeviceZone;

const RATE_COLUMNS: &str = "from_code, to_code, rate_date, rate, source";

fn row_to_rate(row: &rusqlite::Row) -> rusqlite::Result<StoredRate> {
    Ok(StoredRate {
        from_code: row.get(0)?,
        to_code: row.get(1)?,
        rate_date: row.get(2)?,
        rate: row.get(3)?,
        source: row.get(4)?,
    })
}

fn code(text: &str) -> String {
    lookup(text).map_or_else(|| text.trim().to_uppercase(), |currency| currency.code.to_string())
}

pub fn rate(
    conn: &Connection,
    from_code: &str,
    to_code: &str,
    rate_date: &str,
) -> Result<Option<StoredRate>, StoreError> {
    Ok(conn
        .query_row(
            &format!(
                "SELECT {RATE_COLUMNS} FROM exchange_rates WHERE from_code = ?1 AND to_code = ?2 AND rate_date = ?3"
            ),
            params![code(from_code), code(to_code), rate_date],
            row_to_rate,
        )
        .optional()?)
}

pub fn latest_rate(conn: &Connection, from_code: &str, to_code: &str) -> Result<Option<StoredRate>, StoreError> {
    Ok(conn
        .query_row(
            &format!(
                "SELECT {RATE_COLUMNS} FROM exchange_rates WHERE from_code = ?1 AND to_code = ?2
                 ORDER BY rate_date DESC, fetched_at DESC LIMIT 1"
            ),
            params![code(from_code), code(to_code)],
            row_to_rate,
        )
        .optional()?)
}

pub fn list_rates(conn: &Connection) -> Result<Vec<StoredRate>, StoreError> {
    let mut statement = conn.prepare(&format!(
        "SELECT {RATE_COLUMNS} FROM exchange_rates AS r
         WHERE NOT EXISTS (
             SELECT 1 FROM exchange_rates AS newer
             WHERE newer.from_code = r.from_code AND newer.to_code = r.to_code
               AND (newer.rate_date > r.rate_date
                    OR (newer.rate_date = r.rate_date AND newer.fetched_at > r.fetched_at))
         )
         ORDER BY from_code, to_code"
    ))?;
    let rows = statement.query_map([], row_to_rate)?;
    Ok(rows.collect::<rusqlite::Result<Vec<_>>>()?)
}

pub fn provisional_needs(conn: &Connection) -> Result<Vec<RateNeed>, StoreError> {
    let mut statement = conn.prepare(
        "SELECT DISTINCT currency_code, rate_date FROM expenses WHERE rate_source = ?1 AND amount_minor > 0 ORDER BY rate_date, currency_code",
    )?;
    let rows = statement.query_map(params![RateSource::EcbProvisional.as_str()], |row| {
        Ok(RateNeed { from_code: row.get(0)?, rate_date: row.get(1)? })
    })?;
    Ok(rows.collect::<rusqlite::Result<Vec<_>>>()?)
}

pub fn rebase_needs(conn: &Connection, new_main_code: &str, zone: &DeviceZone) -> Result<Vec<RateNeed>, StoreError> {
    let main = code(new_main_code);
    let mut statement =
        conn.prepare("SELECT currency_code, spent_at FROM expenses WHERE currency_code <> ?1 AND amount_minor > 0")?;
    let rows = statement.query_map(params![main], |row| Ok((row.get::<_, String>(0)?, row.get::<_, String>(1)?)))?;
    let mut needs = BTreeSet::new();
    for row in rows {
        let (from_code, spent_at) = row?;
        if needs_date(&spent_at, zone) {
            continue;
        }
        if let Some(rate_date) = rate_date_for(&spent_at, zone) {
            needs.insert((rate_date, from_code));
        }
    }
    Ok(needs.into_iter().map(|(rate_date, from_code)| RateNeed { from_code, rate_date }).collect())
}

/// The dollar the user saves most (a scan reads a bare `$` as it, decision 53): the most
/// expenses, the latest on a tie; [`receipt::currency::DEFAULT_DOLLAR`] without any.
pub fn most_used_dollar(conn: &Connection) -> Result<String, StoreError> {
    let dollars = receipt::currency::DOLLARS;
    let placeholders = vec!["?"; dollars.len()].join(", ");
    let found: Option<String> = conn
        .query_row(
            &format!(
                "SELECT currency_code FROM expenses WHERE currency_code IN ({placeholders})
                 GROUP BY currency_code ORDER BY COUNT(*) DESC, MAX(id) DESC LIMIT 1"
            ),
            rusqlite::params_from_iter(dollars.iter()),
            |row| row.get(0),
        )
        .optional()?;
    Ok(found.unwrap_or_else(|| receipt::currency::DEFAULT_DOLLAR.to_string()))
}

/// The currencies of the latest expenses other than `main_code`, newest first, at most `limit`
/// (the scan review's "Recent" currencies, decision 54).
pub fn recent_currencies(conn: &Connection, main_code: &str, limit: usize) -> Result<Vec<String>, StoreError> {
    let mut statement = conn.prepare(
        "SELECT currency_code FROM expenses WHERE currency_code <> ?1
         GROUP BY currency_code ORDER BY MAX(id) DESC LIMIT ?2",
    )?;
    let limit = i64::try_from(limit).unwrap_or(i64::MAX);
    let rows = statement.query_map(params![code(main_code), limit], |row| row.get(0))?;
    Ok(rows.collect::<rusqlite::Result<Vec<String>>>()?)
}

/// The rate from `from_code` to `to_code` for `rate_date`: its own, else the latest stored in the
/// [`DAY_RATE_WINDOW_DAYS`] days before (weekends and holidays have no reference rate). A scan
/// checks a pair's implied rate against it (decision 53).
pub fn day_rate(
    conn: &Connection,
    from_code: &str,
    to_code: &str,
    rate_date: &str,
) -> Result<Option<StoredRate>, StoreError> {
    Ok(conn
        .query_row(
            &format!(
                "SELECT {RATE_COLUMNS} FROM exchange_rates
                 WHERE from_code = ?1 AND to_code = ?2 AND rate_date <= ?3
                   AND rate_date >= date(?3, '-' || ?4 || ' days')
                 ORDER BY rate_date DESC, fetched_at DESC LIMIT 1"
            ),
            params![code(from_code), code(to_code), rate_date, DAY_RATE_WINDOW_DAYS],
            row_to_rate,
        )
        .optional()?)
}

/// How many days back a day's rate may come from.
pub const DAY_RATE_WINDOW_DAYS: u32 = 7;

#[cfg(test)]
mod tests {
    use rusqlite::Connection;

    use crate::models::{RateInput, RateNeed, RateSource};
    use crate::read::currency::{list_rates, rebase_needs};
    use crate::test_clock::fixed_now;
    use crate::write::currency::remember_rate;

    fn mem() -> Connection {
        let conn = Connection::open_in_memory().unwrap();
        crate::db::migrate(&conn, fixed_now()).unwrap();
        conn
    }

    fn remember(conn: &Connection, from: &str, to: &str, value: &str, source: RateSource, date: &str) {
        remember_rate(conn, from, to, &RateInput { rate: value.into(), source, date: date.into() }, fixed_now())
            .unwrap();
    }

    #[test]
    fn list_rates_is_empty_without_saved_rates() {
        assert!(list_rates(&mem()).unwrap().is_empty());
    }

    #[test]
    fn list_rates_keeps_the_newest_rate_of_each_pair() {
        let conn = mem();
        remember(&conn, "USD", "PHP", "58.1", RateSource::Ecb, "2025-04-14");
        remember(&conn, "USD", "PHP", "63.813", RateSource::Ecb, "2026-11-13");
        remember(&conn, "AED", "PHP", "15.62", RateSource::Manual, "2026-11-14");
        remember(&conn, "PHP", "USD", "0.0157", RateSource::EcbProvisional, "2026-11-12");
        let rates = list_rates(&conn).unwrap();
        let rows: Vec<(&str, &str, &str, &str, &str)> = rates
            .iter()
            .map(|row| {
                (
                    row.from_code.as_str(),
                    row.to_code.as_str(),
                    row.rate.as_str(),
                    row.rate_date.as_str(),
                    row.source.as_str(),
                )
            })
            .collect();
        assert_eq!(
            rows,
            vec![
                ("AED", "PHP", "15.62", "2026-11-14", "manual"),
                ("PHP", "USD", "0.0157", "2026-11-12", "ecb_provisional"),
                ("USD", "PHP", "63.813", "2026-11-13", "ecb"),
            ]
        );
    }

    fn insert_usd(conn: &Connection, spent_at: &str) -> i64 {
        conn.execute(
            "INSERT INTO expenses (amount_minor, currency_code, currency_exponent, notes, spent_at, created_at, updated_at,
                 main_amount_minor, main_currency_code, exchange_rate, rate_source, rate_date)
             VALUES (1000, 'USD', 2, '', ?1, '2026-01-01', '2026-01-01', 58000, 'PHP', '58', 'manual', '2026-11-14')",
            [spent_at],
        )
        .unwrap();
        conn.last_insert_rowid()
    }

    fn insert_in(conn: &Connection, code: &str) {
        conn.execute(
            "INSERT INTO expenses (amount_minor, currency_code, currency_exponent, notes, spent_at, created_at, updated_at,
                 main_amount_minor, main_currency_code, exchange_rate, rate_source, rate_date)
             VALUES (1000, ?1, 2, '', '2026-11-14', '2026-01-01', '2026-01-01', 58000, 'PHP', '58', 'manual', '2026-11-14')",
            [code],
        )
        .unwrap();
    }

    #[test]
    fn the_most_used_dollar_counts_only_dollars_and_the_latest_wins_a_tie() {
        let conn = mem();
        assert_eq!(crate::read::currency::most_used_dollar(&conn).unwrap(), "USD");
        for code in ["EUR", "EUR", "EUR", "SGD", "USD", "SGD"] {
            insert_in(&conn, code);
        }
        assert_eq!(crate::read::currency::most_used_dollar(&conn).unwrap(), "SGD");
        insert_in(&conn, "USD");
        assert_eq!(crate::read::currency::most_used_dollar(&conn).unwrap(), "USD");
    }

    #[test]
    fn the_rate_of_a_day_is_its_own_or_the_latest_in_the_week_before() {
        let conn = mem();
        remember(&conn, "USD", "PHP", "58.00", RateSource::Ecb, "2026-12-18");
        remember(&conn, "USD", "PHP", "58.15", RateSource::Ecb, "2026-12-25");
        let day =
            |date: &str| crate::read::currency::day_rate(&conn, "USD", "PHP", date).unwrap().map(|rate| rate.rate);
        assert_eq!(day("2026-12-25").as_deref(), Some("58.15"));
        assert_eq!(day("2026-12-27").as_deref(), Some("58.15"), "a weekend takes the last rate");
        assert_eq!(day("2026-12-24").as_deref(), Some("58.00"));
        assert_eq!(day("2027-01-02").as_deref(), None, "more than a week old is no day rate");
        assert_eq!(day("2026-12-10").as_deref(), None);
    }

    #[test]
    fn recent_currencies_are_the_latest_other_than_the_main_one() {
        let conn = mem();
        assert!(crate::read::currency::recent_currencies(&conn, "PHP", 3).unwrap().is_empty());
        for code in ["JPY", "EUR", "PHP", "USD", "EUR", "SGD"] {
            insert_in(&conn, code);
        }
        assert_eq!(crate::read::currency::recent_currencies(&conn, "PHP", 3).unwrap(), ["SGD", "EUR", "USD"]);
    }

    #[test]
    fn rebase_needs_leave_out_rows_that_need_a_date() {
        let conn = mem();
        insert_usd(&conn, "2026-11-14T12:00:00+08:00");
        for spent_at in
            ["+12026-07-08", "-0001-01-01", "9999-12-31T23:00:00-05:00", "0000-01-01T00:00:00+08:00", "someday"]
        {
            insert_usd(&conn, spent_at);
        }
        let manila = zone::DeviceZone::parse("Asia/Manila").unwrap();

        let needs = rebase_needs(&conn, "EUR", &manila).unwrap();

        assert_eq!(needs, vec![RateNeed { from_code: "USD".into(), rate_date: "2026-11-14".into() }]);
    }

    #[test]
    fn rebasing_still_refuses_while_a_foreign_row_needs_a_date() {
        let mut conn = mem();
        insert_usd(&conn, "+12026-07-08");
        let manila = zone::DeviceZone::parse("Asia/Manila").unwrap();

        let result = crate::write::currency::rebase_main_currency(&mut conn, "EUR", &[], &manila, fixed_now());

        assert!(result.is_err(), "{result:?}");
        let main: String = conn.query_row("SELECT main_currency_code FROM expenses", [], |row| row.get(0)).unwrap();
        assert_eq!(main, "PHP");
    }

    #[test]
    fn rebase_needs_never_ask_for_a_date_outside_four_digit_years_in_any_zone() {
        let conn = mem();
        for spent_at in
            ["2026-11-14T12:00:00+08:00", "0000-01-01T00:00:00Z", "9999-12-31T23:59:59Z", "0000-01-01", "9999-12-31"]
        {
            insert_usd(&conn, spent_at);
        }
        for id in ["Z", "Asia/Manila", "Europe/Berlin", "Pacific/Kiritimati", "America/New_York", "Pacific/Pago_Pago"] {
            let zone = zone::DeviceZone::parse(id).unwrap();
            let needs = rebase_needs(&conn, "EUR", &zone).unwrap();
            assert!(
                needs.iter().all(|need| chrono::NaiveDate::parse_from_str(&need.rate_date, "%Y-%m-%d").is_ok()
                    && need.rate_date.len() == 10
                    && !need.rate_date.starts_with(['+', '-'])),
                "{id}: {needs:?}"
            );
            assert!(needs.iter().any(|need| need.rate_date == "0000-01-01"), "{id}: bare dates stay");
        }
    }
}
