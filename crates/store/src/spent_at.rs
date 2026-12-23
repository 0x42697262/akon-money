//! Stored `spent_at` values that no read can place on a calendar day.
//!
//! Older versions could store a `spent_at` whose year is outside 0000–9999 (`+12026-07-08`,
//! `-0001-01-01`, or an instant whose UTC year is 10000 or -1), and a hand-edited database can
//! hold any text. Such a row "needs a date": every dated read leaves it out, and
//! [`crate::read::expenses::needing_date`] lists it so the user can set one.

use chrono::Datelike;
use rusqlite::functions::FunctionFlags;
use rusqlite::Connection;
use zone::DeviceZone;

use crate::error::StoreError;
use crate::write::expenses::has_four_digit_year;

const UTC_OFFSET_MINUTES: i32 = 0;
/// SQL name of the function [`register`] adds: `spent_at_needs_date(spent_at)` is 1 for a row that needs a date.
pub(crate) const NEEDS_DATE_FUNCTION: &str = "spent_at_needs_date";

/// Whether `spent_at` has no readable date, or a date (UTC for an instant, the write rule) outside 0000–9999.
pub fn needs_date(spent_at: &str) -> bool {
    DeviceZone::from_offset_minutes(UTC_OFFSET_MINUTES)
        .and_then(|utc| utc.local_date(spent_at))
        .is_none_or(|date| !has_four_digit_year(date.year()))
}

/// Adds [`NEEDS_DATE_FUNCTION`] to `conn`; a value that is not text also needs a date.
pub(crate) fn register(conn: &Connection) -> Result<(), StoreError> {
    conn.create_scalar_function(
        NEEDS_DATE_FUNCTION,
        1,
        FunctionFlags::SQLITE_UTF8 | FunctionFlags::SQLITE_DETERMINISTIC,
        |context| Ok(context.get_raw(0).as_str().map_or(true, needs_date)),
    )?;
    Ok(())
}
