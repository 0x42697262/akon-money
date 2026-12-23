//! Stored `spent_at` values that no read can place on a calendar day.
//!
//! Older versions could store a `spent_at` whose year is outside 0000–9999 (`+12026-07-08`,
//! `-0001-01-01`, or an instant whose UTC year is 10000 or -1), and a hand-edited database can
//! hold any text. An instant at the edge of those years can also leave them in the device zone
//! (`9999-12-31T23:59:59Z` in Asia/Manila). Such a row "needs a date" for a read in that zone:
//! every dated read leaves it out, and
//! [`crate::read::expenses::needing_date`] lists it so the user can set one. A restore first
//! rewrites the values whose date is unambiguous ([`repaired`]).

use chrono::{Datelike, NaiveDate};
use rusqlite::functions::FunctionFlags;
use rusqlite::Connection;
use zone::DeviceZone;

use crate::constants::{ACCEPTED_BARE_DATE_FORMATS, BARE_DATE_FORMAT, MIN_SPENT_AT_YEAR};
use crate::error::StoreError;
use crate::write::expenses::has_four_digit_year;

const UTC_OFFSET_MINUTES: i32 = 0;
const YEAR_SIGN: char = '+';
const YEAR_PADDING: char = '0';
const DATE_SEPARATORS: [char; 2] = ['-', '/'];
const FOUR_DIGIT_YEAR_LENGTH: usize = 4;
/// SQL name of the function [`register`] adds: `spent_at_needs_date(spent_at)` is 1 for a row that needs a date.
pub(crate) const NEEDS_DATE_FUNCTION: &str = "spent_at_needs_date";

/// Whether `spent_at` has no readable date, or a date outside 0000–9999 in UTC (the write rule)
/// or in `zone`, the device zone of the read.
pub fn needs_date(spent_at: &str, zone: &DeviceZone) -> bool {
    out_of_range(DeviceZone::from_offset_minutes(UTC_OFFSET_MINUTES).as_ref(), spent_at)
        || out_of_range(Some(zone), spent_at)
}

fn out_of_range(zone: Option<&DeviceZone>, spent_at: &str) -> bool {
    zone.and_then(|zone| zone.local_date(spent_at))
        .is_none_or(|date| !has_four_digit_year(date.year()))
}

/// Adds [`NEEDS_DATE_FUNCTION`] to `conn`; a value that is not text also needs a date.
pub(crate) fn register(conn: &Connection, zone: &DeviceZone) -> Result<(), StoreError> {
    let bound = zone.clone();
    conn.create_scalar_function(
        NEEDS_DATE_FUNCTION,
        1,
        FunctionFlags::SQLITE_UTF8 | FunctionFlags::SQLITE_DETERMINISTIC,
        move |context| Ok(context.get_raw(0).as_str().map_or(true, |spent_at| needs_date(spent_at, &bound))),
    )?;
    Ok(())
}

/// The canonical `YYYY-MM-DD` of a bare date whose year is written with a `+` sign or with more
/// than four digits of which the extra ones are leading zeros (`+02026-07-08`, `+2026/07/08`,
/// `02026-07-08`), if that year is 0000–9999; `None` for anything else.
pub fn repaired(spent_at: &str) -> Option<String> {
    let text = spent_at.trim();
    let unsigned = text.strip_prefix(YEAR_SIGN);
    let body = unsigned.unwrap_or(text);
    let (year_digits, rest) = body.split_at_checked(body.find(DATE_SEPARATORS)?)?;
    let padded = unsigned.is_some() || year_digits.len() > FOUR_DIGIT_YEAR_LENGTH;
    if !padded || year_digits.is_empty() || !year_digits.bytes().all(|byte| byte.is_ascii_digit()) {
        return None;
    }
    let significant = year_digits.trim_start_matches(YEAR_PADDING);
    let year: i32 = if significant.is_empty() {
        MIN_SPENT_AT_YEAR
    } else {
        significant.parse().ok()?
    };
    if !has_four_digit_year(year) {
        return None;
    }
    let candidate = format!("{year:04}{rest}");
    ACCEPTED_BARE_DATE_FORMATS
        .iter()
        .find_map(|format| NaiveDate::parse_from_str(&candidate, format).ok())
        .map(|date| date.format(BARE_DATE_FORMAT).to_string())
}

#[cfg(test)]
mod tests {
    use super::{needs_date, repaired};
    use zone::DeviceZone;

    fn zone(id: &str) -> DeviceZone {
        DeviceZone::parse(id).unwrap()
    }

    #[test]
    fn a_device_zone_date_outside_four_digit_years_needs_a_date_too() {
        for (spent_at, id, expected) in [
            ("0000-01-01T00:00:00Z", "Z", false),
            ("0000-01-01T00:00:00Z", "Asia/Manila", true),
            ("0000-01-01T00:00:00Z", "America/New_York", true),
            ("0000-01-01T00:00:00Z", "Pacific/Kiritimati", true),
            ("0000-01-01T00:00:00Z", "Europe/Berlin", false),
            ("9999-12-31T23:59:59Z", "Z", false),
            ("9999-12-31T23:59:59Z", "Asia/Manila", true),
            ("9999-12-31T23:59:59Z", "Europe/Berlin", true),
            ("9999-12-31T23:59:59Z", "Pacific/Kiritimati", true),
            ("9999-12-31T23:59:59Z", "America/New_York", false),
            ("9999-12-31T23:00:00-05:00", "America/New_York", true),
            ("9999-12-31", "Pacific/Kiritimati", false),
            ("0000-01-01", "America/New_York", false),
            ("2026-07-07T12:00:00+08:00", "Pacific/Pago_Pago", false),
        ] {
            assert_eq!(needs_date(spent_at, &zone(id)), expected, "{spent_at} in {id}");
        }
    }

    #[test]
    fn a_signed_or_zero_padded_bare_date_year_is_repaired() {
        for (stored, fixed) in [
            ("+02026-07-08", "2026-07-08"),
            ("+2026/07/08", "2026-07-08"),
            ("+2026-07-08", "2026-07-08"),
            ("02026-07-08", "2026-07-08"),
            ("000002026/7/8", "2026-07-08"),
            (" +02026-07-08 ", "2026-07-08"),
            ("+0026-07-07", "0026-07-07"),
            ("+00000-01-01", "0000-01-01"),
            ("+09999-12-31", "9999-12-31"),
            ("+2024-02-29", "2024-02-29"),
        ] {
            assert_eq!(repaired(stored).as_deref(), Some(fixed), "{stored}");
        }
    }

    #[test]
    fn nothing_else_is_repaired() {
        for stored in [
            "+12026-07-08",
            "+10000-01-01",
            "-0001-01-01",
            "-2026-07-08",
            "-0000-01-01",
            "2026-07-08",
            "2026/07/08",
            "0026-07-07",
            "+2025-02-29",
            "+2026-13-01",
            "+2026-07/08",
            "++2026-07-08",
            "+ 2026-07-08",
            "+02026-07-08T10:00:00Z",
            "+2026-07-08 notes",
            "+-07-08",
            "+",
            "someday",
            "",
            "2026-07-07T12:00:00+08:00",
        ] {
            assert_eq!(repaired(stored), None, "{stored}");
        }
    }

    #[test]
    fn every_repaired_value_is_a_date_every_read_can_place() {
        for stored in [
            "+02026-07-08",
            "+2026/07/08",
            "02026-07-08",
            "+00000-01-01",
            "+09999-12-31",
        ] {
            assert!(
                repaired(stored).is_some_and(|fixed| !needs_date(&fixed, &zone("Pacific/Kiritimati"))),
                "{stored}"
            );
        }
    }
}
