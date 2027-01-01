//! Dismissing a "Usually next" prediction (decision 57): ✕ hides that member for the day; three
//! dismissals in a row stop its group. "In a row": one dismissal a day at most counts, and a day
//! a member of the group was saved without a dismissal breaks the row.

use chrono::{DateTime, NaiveDate, Utc};
use rusqlite::Connection;
use zone::DeviceZone;

use crate::error::StoreError;
use crate::read::usually_next::{stored_dismissals, NextIndex};
use crate::usually_next_json::{self, id_of, Dismissal, MAX_HIDDEN, STOP_AFTER};

/// Records the dismissal of `member` of `group` (the ids of a prediction) on `today`, in one
/// transaction with its sync capture. A prediction that is not one of today's writes nothing.
pub fn dismiss(
    conn: &mut Connection,
    index: &NextIndex,
    group: &str,
    member: &str,
    today: NaiveDate,
    zone: &DeviceZone,
    now: DateTime<Utc>,
) -> Result<(), StoreError> {
    let (Some(group), Some(member)) = (id_of(group), id_of(member)) else { return Ok(()) };
    let Some(found) = index.dismissable(group, member, today, zone) else { return Ok(()) };
    let tx = conn.transaction()?;
    let mut dismissals = stored_dismissals(&tx)?;
    let record = match dismissals.of(group) {
        Some(kept) if kept.date == today => {
            let mut hidden = kept.hidden.clone();
            if !hidden.contains(&member) && hidden.len() < MAX_HIDDEN {
                hidden.push(member);
            }
            Dismissal { group, date: today, streak: kept.streak, hidden }
        }
        Some(kept) if kept.date < today => {
            let broken = index.last_day_before(&found, zone).is_some_and(|last| last > kept.date);
            let streak = if broken { 1 } else { kept.streak.saturating_add(1).min(STOP_AFTER) };
            Dismissal { group, date: today, streak, hidden: vec![member] }
        }
        _ => Dismissal { group, date: today, streak: 1, hidden: vec![member] },
    };
    dismissals.record(record);
    crate::write::app_state::put_in(&tx, usually_next_json::KEY, &usually_next_json::encode(&dismissals), now)?;
    crate::sync::capture::flush(&tx, now)?;
    tx.commit()?;
    Ok(())
}
