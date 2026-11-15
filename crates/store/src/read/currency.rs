use rusqlite::{params, Connection, OptionalExtension};

use crate::error::StoreError;
use crate::models::{RateNeed, StoredRate};

use std::collections::BTreeSet;

use crate::currency::lookup;
use crate::models::RateSource;
use crate::write::currency::rate_date_for;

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

pub fn rate(conn: &Connection, from_code: &str, to_code: &str, rate_date: &str) -> Result<Option<StoredRate>, StoreError> {
    Ok(conn
        .query_row(
            &format!("SELECT {RATE_COLUMNS} FROM exchange_rates WHERE from_code = ?1 AND to_code = ?2 AND rate_date = ?3"),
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

pub fn provisional_needs(conn: &Connection) -> Result<Vec<RateNeed>, StoreError> {
    let mut statement = conn.prepare(
        "SELECT DISTINCT currency_code, rate_date FROM expenses WHERE rate_source = ?1 ORDER BY rate_date, currency_code",
    )?;
    let rows = statement.query_map(params![RateSource::EcbProvisional.as_str()], |row| {
        Ok(RateNeed { from_code: row.get(0)?, rate_date: row.get(1)? })
    })?;
    Ok(rows.collect::<rusqlite::Result<Vec<_>>>()?)
}

pub fn rebase_needs(conn: &Connection, new_main_code: &str, zone_minutes: i32) -> Result<Vec<RateNeed>, StoreError> {
    let main = code(new_main_code);
    let mut statement = conn.prepare("SELECT currency_code, spent_at FROM expenses WHERE currency_code <> ?1")?;
    let rows = statement.query_map(params![main], |row| Ok((row.get::<_, String>(0)?, row.get::<_, String>(1)?)))?;
    let mut needs = BTreeSet::new();
    for row in rows {
        let (from_code, spent_at) = row?;
        if let Some(rate_date) = rate_date_for(&spent_at, zone_minutes) {
            needs.insert((rate_date, from_code));
        }
    }
    Ok(needs.into_iter().map(|(rate_date, from_code)| RateNeed { from_code, rate_date }).collect())
}
