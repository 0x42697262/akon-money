//! Dismissing a "Usually next" prediction (decision 57), per predicted member: ✕ hides that
//! member for the day, whatever saved expense predicts it; three dismissals in a row stop it. "In a
//! row": one dismissal a day counts, and a day the member itself was saved (accepted, by ＋ or by
//! hand) breaks the row. Accepting or dismissing another member changes nothing for it.

use chrono::{DateTime, NaiveDate, Utc};
use rusqlite::Connection;
use zone::DeviceZone;

use crate::error::StoreError;
use crate::read::usually_next::{stored_dismissals, NextIndex};
use crate::usually_next_json::{self, id_of, Dismissal, STOP_AFTER};

/// Records the dismissal of the predicted `member` (a prediction's id) on `today`, in one
/// transaction with its sync capture. A member that is not predicted today, or already dismissed
/// today, writes nothing.
pub fn dismiss(
    conn: &mut Connection,
    index: &NextIndex,
    member: &str,
    today: NaiveDate,
    zone: &DeviceZone,
    now: DateTime<Utc>,
) -> Result<(), StoreError> {
    let Some(member) = id_of(member) else { return Ok(()) };
    let Some(found) = index.dismissable(member, today, zone) else { return Ok(()) };
    let tx = conn.transaction()?;
    let mut dismissals = stored_dismissals(&tx)?;
    let streak = match dismissals.of(member) {
        Some(kept) if kept.date == today => return Ok(()),
        Some(kept) if kept.date < today => {
            let broken = index.last_saved_before(&found, zone).is_some_and(|last| last > kept.date);
            if broken {
                1
            } else {
                kept.streak.saturating_add(1).min(STOP_AFTER)
            }
        }
        _ => 1,
    };
    dismissals.record(Dismissal { member, date: today, streak });
    crate::write::app_state::put_in(&tx, usually_next_json::KEY, &usually_next_json::encode(&dismissals), now)?;
    crate::sync::capture::flush(&tx, now)?;
    tx.commit()?;
    Ok(())
}
