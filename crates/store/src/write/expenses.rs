//! Expense commands: create / update / set_spent_at / delete.

use chrono::{DateTime, Datelike, NaiveDate, Utc};
use rusqlite::{params, Connection};

use crate::constants::{ACCEPTED_BARE_DATE_FORMATS, BARE_DATE_FORMAT, MAX_SPENT_AT_YEAR, MIN_SPENT_AT_YEAR};
use crate::error::{as_param, ErrorCode, StoreError};
use crate::models::{ExpenseRecord, NewExpense};
use crate::read;

/// The longest note, in characters after trimming; the receipt note rule shortens to the same limit.
const MAX_NOTE_CHARS: usize = receipt::note::MAX_NOTE_CHARS;

pub fn create(conn: &mut Connection, new: &NewExpense, now: DateTime<Utc>) -> Result<ExpenseRecord, StoreError> {
    let tx = conn.transaction()?;
    let rec = create_in(&tx, new, now)?;
    crate::sync::capture::flush(&tx, now)?;
    tx.commit()?;
    Ok(rec)
}

/// Flip the sign of a row's amount and main amount, for a negative row read back from a CSV
/// export (rows kept negative by a restore of an old backup).
pub(crate) fn negate_in(conn: &Connection, id: i64) -> Result<ExpenseRecord, StoreError> {
    conn.execute(
        "UPDATE expenses SET amount_minor = -amount_minor, main_amount_minor = -main_amount_minor WHERE id = ?1",
        params![id],
    )?;
    read::expenses::get(conn, id)
}

pub(crate) fn create_in(conn: &Connection, new: &NewExpense, now: DateTime<Utc>) -> Result<ExpenseRecord, StoreError> {
    let spent_at = validate(new)?;
    let conversion =
        crate::write::currency::convert_for(conn, new.amount_minor, new.currency_code.as_deref(), new.rate.as_ref())?;
    let now = now.to_rfc3339();
    conn.execute(
        &format!(
            "INSERT INTO expenses
                (amount_minor, currency_code, currency_exponent, notes, spent_at, created_at, updated_at,
                 main_amount_minor, main_currency_code, exchange_rate, rate_source, rate_date, uuid)
             VALUES (?1, ?2, ?3, ?4, ?5, ?6, ?6, ?7, ?8, ?9, ?10, ?11, {})",
            crate::db::UUID4_SQL
        ),
        params![
            new.amount_minor as i64,
            conversion.currency.code,
            conversion.currency.exponent,
            new.notes,
            spent_at,
            now,
            conversion.main_amount_minor as i64,
            conversion.main.code,
            conversion.rate,
            conversion.source.as_str(),
            conversion.rate_date
        ],
    )?;
    let id = conn.last_insert_rowid();
    set_tags(conn, id, &new.tag_ids)?;
    read::expenses::get(conn, id)
}

pub fn retag_many(
    conn: &mut Connection,
    expense_ids: &[i64],
    add_tag_ids: &[i64],
    remove_tag_ids: &[i64],
    now: DateTime<Utc>,
) -> Result<usize, StoreError> {
    if expense_ids.is_empty() {
        return Ok(0);
    }
    for tag_id in add_tag_ids.iter().chain(remove_tag_ids) {
        read::tags::get(conn, *tag_id)?;
    }
    let stamp = now.to_rfc3339();
    let tx = conn.transaction()?;
    for expense_id in expense_ids {
        let changed = tx.execute("UPDATE expenses SET updated_at = ?2 WHERE id = ?1", params![expense_id, stamp])?;
        if changed == 0 {
            return Err(StoreError::NotFound);
        }
        for tag_id in add_tag_ids {
            tx.execute(
                "INSERT OR IGNORE INTO expense_tags (expense_id, tag_id) VALUES (?1, ?2)",
                params![expense_id, tag_id],
            )?;
        }
        for tag_id in remove_tag_ids {
            tx.execute("DELETE FROM expense_tags WHERE expense_id = ?1 AND tag_id = ?2", params![expense_id, tag_id])?;
        }
    }
    crate::sync::capture::flush(&tx, now)?;
    tx.commit()?;
    Ok(expense_ids.len())
}

pub fn update(
    conn: &mut Connection,
    id: i64,
    new: &NewExpense,
    now: DateTime<Utc>,
) -> Result<ExpenseRecord, StoreError> {
    let spent_at = validate(new)?;
    let clock = now;
    let now = now.to_rfc3339();
    let tx = conn.transaction()?;
    let conversion =
        crate::write::currency::convert_for(&tx, new.amount_minor, new.currency_code.as_deref(), new.rate.as_ref())?;
    let changed = tx.execute(
        "UPDATE expenses SET
            amount_minor = ?2, notes = ?3, spent_at = ?4, updated_at = ?5,
            currency_code = ?6, currency_exponent = ?7, main_amount_minor = ?8, main_currency_code = ?9,
            exchange_rate = ?10, rate_source = ?11, rate_date = ?12
         WHERE id = ?1",
        params![
            id,
            new.amount_minor as i64,
            new.notes,
            spent_at,
            now,
            conversion.currency.code,
            conversion.currency.exponent,
            conversion.main_amount_minor as i64,
            conversion.main.code,
            conversion.rate,
            conversion.source.as_str(),
            conversion.rate_date
        ],
    )?;
    if changed == 0 {
        return Err(StoreError::NotFound);
    }
    set_tags(&tx, id, &new.tag_ids)?;
    let rec = read::expenses::get(&tx, id)?;
    crate::sync::capture::flush(&tx, clock)?;
    tx.commit()?;
    Ok(rec)
}

/// Sets only the `spent_at` of expense `id` (normalized like a create), for a row that needs a date.
pub fn set_spent_at(
    conn: &mut Connection,
    id: i64,
    spent_at: &str,
    now: DateTime<Utc>,
) -> Result<ExpenseRecord, StoreError> {
    let spent_at = normalize_spent_at(spent_at).ok_or(StoreError::Validation(ErrorCode::DateInvalid))?;
    let tx = conn.transaction()?;
    let changed = tx.execute(
        "UPDATE expenses SET spent_at = ?2, updated_at = ?3 WHERE id = ?1",
        params![id, spent_at, now.to_rfc3339()],
    )?;
    if changed == 0 {
        return Err(StoreError::NotFound);
    }
    let record = read::expenses::get(&tx, id)?;
    crate::sync::capture::flush(&tx, now)?;
    tx.commit()?;
    Ok(record)
}

pub fn delete(conn: &mut Connection, id: i64, now: DateTime<Utc>) -> Result<(), StoreError> {
    let tx = conn.transaction()?;
    let changed = tx.execute("DELETE FROM expenses WHERE id = ?1", params![id])?;
    if changed == 0 {
        return Err(StoreError::NotFound);
    }
    crate::sync::capture::flush(&tx, now)?;
    tx.commit()?;
    Ok(())
}

pub fn delete_many(conn: &mut Connection, ids: &[i64], now: DateTime<Utc>) -> Result<Vec<ExpenseRecord>, StoreError> {
    let mut seen = std::collections::HashSet::new();
    let tx = conn.transaction()?;
    let mut deleted = Vec::new();
    for id in ids.iter().filter(|id| seen.insert(**id)) {
        let record = read::expenses::get(&tx, *id)?;
        tx.execute("DELETE FROM expenses WHERE id = ?1", params![id])?;
        deleted.push(record);
    }
    crate::sync::capture::flush(&tx, now)?;
    tx.commit()?;
    Ok(deleted)
}

/// Creates every row in one transaction, each through the normal create path (validation,
/// conversion, sync capture): all or nothing. Receipt import saves its reviewed rows with it.
pub fn create_many(
    conn: &mut Connection,
    rows: &[NewExpense],
    now: DateTime<Utc>,
) -> Result<Vec<ExpenseRecord>, StoreError> {
    let tx = conn.transaction()?;
    let created = rows.iter().map(|row| create_in(&tx, row, now)).collect::<Result<Vec<_>, _>>()?;
    crate::sync::capture::flush(&tx, now)?;
    tx.commit()?;
    Ok(created)
}

pub fn restore_many(
    conn: &mut Connection,
    rows: &[NewExpense],
    now: DateTime<Utc>,
) -> Result<Vec<ExpenseRecord>, StoreError> {
    create_many(conn, rows, now)
}

fn validate(new: &NewExpense) -> Result<String, StoreError> {
    if new.amount_minor == 0 {
        return Err(StoreError::Validation(ErrorCode::AmountNotPositive));
    }
    if new.notes.trim().chars().count() > MAX_NOTE_CHARS {
        return Err(StoreError::Validation(ErrorCode::NoteTooLong { max_chars: as_param(MAX_NOTE_CHARS) }));
    }
    normalize_spent_at(&new.spent_at).ok_or(StoreError::Validation(ErrorCode::DateInvalid))
}

pub(crate) fn normalize_spent_at(value: &str) -> Option<String> {
    let value = value.trim();
    if let Ok(moment) = DateTime::parse_from_rfc3339(value) {
        return has_four_digit_year(moment.naive_utc().year()).then(|| value.to_string());
    }
    ACCEPTED_BARE_DATE_FORMATS
        .iter()
        .find_map(|format| NaiveDate::parse_from_str(value, format).ok())
        .filter(|date| has_four_digit_year(date.year()))
        .map(|date| date.format(BARE_DATE_FORMAT).to_string())
}

pub(crate) fn has_four_digit_year(year: i32) -> bool {
    (MIN_SPENT_AT_YEAR..=MAX_SPENT_AT_YEAR).contains(&year)
}

fn set_tags(conn: &Connection, expense_id: i64, tag_ids: &[i64]) -> Result<(), StoreError> {
    conn.execute("DELETE FROM expense_tags WHERE expense_id = ?1", params![expense_id])?;
    let mut seen = std::collections::HashSet::new();
    for tid in tag_ids {
        if seen.insert(*tid) {
            conn.execute("INSERT INTO expense_tags (expense_id, tag_id) VALUES (?1, ?2)", params![expense_id, tid])?;
        }
    }
    Ok(())
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::read;
    use crate::test_clock::{fixed_now, FIXED_NOW};

    fn mem() -> Connection {
        let conn = Connection::open_in_memory().unwrap();
        conn.execute_batch("PRAGMA foreign_keys=ON;").unwrap();
        crate::db::migrate(&conn, fixed_now()).unwrap();
        conn
    }

    fn sample(amount: u64, tag_ids: Vec<i64>) -> NewExpense {
        NewExpense {
            amount_minor: amount,
            notes: "Lunch".into(),
            spent_at: "2026-07-07T12:00:00+08:00".into(),
            tag_ids,
            ..Default::default()
        }
    }

    fn tag_ids(conn: &Connection, id: i64) -> Vec<i64> {
        read::expenses::get(conn, id).unwrap().tags.iter().map(|tag| tag.id).collect()
    }

    #[test]
    fn writes_stamp_the_clock_they_are_given() {
        let mut conn = mem();
        let record = create(&mut conn, &sample(100, vec![]), fixed_now()).unwrap();
        assert_eq!((record.created_at.as_str(), record.updated_at.as_str()), (FIXED_NOW, FIXED_NOW));

        let later = fixed_now() + chrono::Duration::hours(1);
        let updated = update(&mut conn, record.id, &sample(200, vec![]), later).unwrap();
        assert_eq!((updated.created_at.as_str(), updated.updated_at), (FIXED_NOW, later.to_rfc3339()));

        let retagged_at = later + chrono::Duration::hours(1);
        retag_many(&mut conn, &[record.id], &[0], &[], retagged_at).unwrap();
        assert_eq!(read::expenses::get(&conn, record.id).unwrap().updated_at, retagged_at.to_rfc3339());
    }

    #[test]
    fn retag_many_adds_and_removes_keeping_existing_order() {
        let mut conn = mem();
        let first = create(&mut conn, &sample(100, vec![3, 0]), fixed_now()).unwrap().id;
        let second = create(&mut conn, &sample(200, vec![14]), fixed_now()).unwrap().id;

        let changed = retag_many(&mut conn, &[first, second], &[72, 0], &[3], fixed_now()).unwrap();

        assert_eq!(changed, 2);
        assert_eq!(tag_ids(&conn, first), [0, 72]);
        assert_eq!(tag_ids(&conn, second), [14, 72, 0]);
    }

    #[test]
    fn retag_many_is_all_or_nothing() {
        let mut conn = mem();
        let first = create(&mut conn, &sample(100, vec![0]), fixed_now()).unwrap().id;

        assert!(matches!(retag_many(&mut conn, &[first, 999_999], &[72], &[], fixed_now()), Err(StoreError::NotFound)));
        assert_eq!(tag_ids(&conn, first), [0]);
        assert!(retag_many(&mut conn, &[first], &[888_888], &[], fixed_now()).is_err());
        assert_eq!(tag_ids(&conn, first), [0]);
    }

    #[test]
    fn retag_many_with_nothing_to_do_changes_nothing() {
        let mut conn = mem();
        let first = create(&mut conn, &sample(100, vec![0]), fixed_now()).unwrap().id;
        assert_eq!(retag_many(&mut conn, &[], &[72], &[], fixed_now()).unwrap(), 0);
        assert_eq!(retag_many(&mut conn, &[first], &[], &[], fixed_now()).unwrap(), 1);
        assert_eq!(tag_ids(&conn, first), [0]);
    }

    #[test]
    fn creates_and_reads_back_with_tags() {
        let mut conn = mem();
        let rec = create(&mut conn, &sample(12345, vec![0, 3]), fixed_now()).unwrap();
        assert_eq!(rec.amount_minor, 12345);
        assert_eq!(rec.amount_display, "₱123.45");
        assert_eq!(rec.currency_code, "PHP");
        assert_eq!(rec.tags.len(), 2);

        let got = read::expenses::get(&conn, rec.id).unwrap();
        assert_eq!(got.notes, "Lunch");
    }

    #[test]
    fn rejects_zero_amount() {
        let mut conn = mem();
        assert!(matches!(create(&mut conn, &sample(0, vec![]), fixed_now()), Err(StoreError::Validation(_))));
    }

    #[test]
    fn rejects_overlong_note() {
        let mut conn = mem();
        let mut expense = sample(100, vec![]);
        expense.notes = "a".repeat(MAX_NOTE_CHARS + 1);
        let err = create(&mut conn, &expense, fixed_now()).unwrap_err();
        assert!(matches!(err, StoreError::Validation(_)));
        assert_eq!(err.to_string(), "note exceeds the maximum length of 64 characters");
    }

    #[test]
    fn accepts_note_at_max_length() {
        let mut conn = mem();
        let mut expense = sample(100, vec![]);
        expense.notes = "a".repeat(MAX_NOTE_CHARS);
        assert!(create(&mut conn, &expense, fixed_now()).is_ok());
    }

    #[test]
    fn edit_replaces_fields_and_tags() {
        let mut conn = mem();
        let rec = create(&mut conn, &sample(100, vec![0]), fixed_now()).unwrap();
        let mut edit = sample(500, vec![1, 2]);
        edit.notes = "Groceries".into();
        let updated = update(&mut conn, rec.id, &edit, fixed_now()).unwrap();
        assert_eq!(updated.amount_minor, 500);
        assert_eq!(updated.notes, "Groceries");
        assert_eq!(updated.tags.len(), 2);
        assert!(updated.tags.iter().all(|tag| tag.id != 0));
    }

    #[test]
    fn create_rolls_back_when_a_tag_link_fails() {
        let mut conn = mem();
        assert!(create(&mut conn, &sample(100, vec![9999]), fixed_now()).is_err());
        let count: i64 = conn.query_row("SELECT COUNT(*) FROM expenses", [], |row| row.get(0)).unwrap();
        assert_eq!(count, 0);
    }

    #[test]
    fn update_rolls_back_when_a_tag_link_fails() {
        let mut conn = mem();
        let rec = create(&mut conn, &sample(100, vec![0]), fixed_now()).unwrap();

        let mut edit = sample(999, vec![9999]);
        edit.notes = "should not stick".into();
        assert!(update(&mut conn, rec.id, &edit, fixed_now()).is_err());

        let unchanged = read::expenses::get(&conn, rec.id).unwrap();
        assert_eq!(unchanged.amount_minor, 100);
        assert_eq!(unchanged.notes, "Lunch");
        assert_eq!(unchanged.tags.iter().map(|tag| tag.id).collect::<Vec<_>>(), vec![0]);
    }

    #[test]
    fn rejects_spent_at_years_outside_four_digits() {
        let mut conn = mem();
        for bad in ["+12026-07-08", "+10000-01-01", "-1/1/1", "-0001-01-01T00:00:00Z"] {
            let mut expense = sample(100, vec![]);
            expense.spent_at = bad.into();
            let err = create(&mut conn, &expense, fixed_now()).unwrap_err();
            assert_eq!(err.to_string(), "invalid date", "{bad}");
        }
    }

    #[test]
    fn instants_must_fall_in_a_four_digit_utc_year_like_bare_dates() {
        let mut conn = mem();
        for bad in ["9999-12-31T23:00:00-05:00", "0000-01-01T00:00:00+08:00"] {
            let mut expense = sample(100, vec![]);
            expense.spent_at = bad.into();
            let err = create(&mut conn, &expense, fixed_now()).unwrap_err();
            assert_eq!(err.to_string(), "invalid date", "{bad}");
        }
        for edge in ["9999-12-31T23:59:59Z", "0000-01-01T00:00:00Z", "9999-12-31T23:00:00+08:00"] {
            let mut expense = sample(100, vec![]);
            expense.spent_at = edge.into();
            assert_eq!(create(&mut conn, &expense, fixed_now()).unwrap().spent_at, edge);
        }
    }

    #[test]
    fn rejects_unparseable_spent_at() {
        let mut conn = mem();
        let mut expense = sample(100, vec![]);
        expense.spent_at = "next tuesday".into();
        let err = create(&mut conn, &expense, fixed_now()).unwrap_err();
        assert!(matches!(err, StoreError::Validation(_)));
        assert_eq!(err.to_string(), "invalid date");
    }

    #[test]
    fn delete_removes_expense() {
        let mut conn = mem();
        let rec = create(&mut conn, &sample(100, vec![]), fixed_now()).unwrap();
        delete(&mut conn, rec.id, fixed_now()).unwrap();
        assert!(matches!(read::expenses::get(&conn, rec.id), Err(StoreError::NotFound)));
    }

    fn count(conn: &Connection) -> i64 {
        conn.query_row("SELECT COUNT(*) FROM expenses", [], |row| row.get(0)).unwrap()
    }

    #[test]
    fn delete_many_returns_the_deleted_records_in_the_given_order() {
        let mut conn = mem();
        let first = create(&mut conn, &sample(100, vec![0, 3]), fixed_now()).unwrap();
        let second = create(&mut conn, &sample(200, vec![]), fixed_now()).unwrap();
        let kept = create(&mut conn, &sample(300, vec![0]), fixed_now()).unwrap();

        let deleted = delete_many(&mut conn, &[second.id, first.id, second.id], fixed_now()).unwrap();

        assert_eq!(deleted.iter().map(|expense| expense.id).collect::<Vec<_>>(), [second.id, first.id]);
        assert_eq!(deleted[1].tags.iter().map(|tag| tag.id).collect::<Vec<_>>(), [0, 3]);
        assert_eq!(count(&conn), 1);
        assert!(read::expenses::get(&conn, kept.id).is_ok());
        let links: i64 = conn.query_row("SELECT COUNT(*) FROM expense_tags", [], |row| row.get(0)).unwrap();
        assert_eq!(links, 1);
    }

    #[test]
    fn delete_many_is_all_or_nothing() {
        let mut conn = mem();
        let first = create(&mut conn, &sample(100, vec![0]), fixed_now()).unwrap();
        assert!(matches!(delete_many(&mut conn, &[first.id, 999_999], fixed_now()), Err(StoreError::NotFound)));
        assert_eq!(count(&conn), 1);
        assert!(delete_many(&mut conn, &[], fixed_now()).unwrap().is_empty());
    }

    #[test]
    fn restore_many_recreates_every_row_in_one_go() {
        let mut conn = mem();
        let mut lunch = sample(100, vec![0, 3]);
        lunch.spent_at = "2026-07-01T08:00:00+08:00".into();
        let restored = restore_many(&mut conn, &[lunch, sample(200, vec![])], fixed_now()).unwrap();
        assert_eq!(restored.len(), 2);
        assert_eq!(restored[0].spent_at, "2026-07-01T08:00:00+08:00");
        assert_eq!(restored[0].tags.iter().map(|tag| tag.id).collect::<Vec<_>>(), [0, 3]);
        assert_eq!(restored[1].amount_minor, 200);
        assert_eq!(count(&conn), 2);
    }

    #[test]
    fn restore_many_rolls_back_when_one_row_is_invalid() {
        let mut conn = mem();
        assert!(restore_many(&mut conn, &[sample(100, vec![]), sample(0, vec![])], fixed_now()).is_err());
        assert!(restore_many(&mut conn, &[sample(100, vec![]), sample(100, vec![9999])], fixed_now()).is_err());
        assert_eq!(count(&conn), 0);
    }

    #[test]
    fn accepts_and_normalizes_date_only_spent_at() {
        let mut conn = mem();
        let mut expense = sample(100, vec![]);
        expense.spent_at = "2026/07/07".into();
        let rec = create(&mut conn, &expense, fixed_now()).unwrap();
        assert_eq!(rec.spent_at, "2026-07-07");
    }

    fn insert_undated(conn: &Connection, spent_at: &str) -> i64 {
        conn.execute(
            "INSERT INTO expenses (amount_minor, currency_code, currency_exponent, notes, spent_at, created_at, updated_at,
                 main_amount_minor, main_currency_code, exchange_rate, rate_source, rate_date)
             VALUES (1000, 'USD', 2, 'undated', ?1, '2026-01-01', '2026-01-01', 58000, 'PHP', '58', 'manual', '2026-11-14')",
            [spent_at],
        )
        .unwrap();
        let id = conn.last_insert_rowid();
        conn.execute("INSERT INTO expense_tags (expense_id, tag_id) VALUES (?1, 3)", [id]).unwrap();
        id
    }

    #[test]
    fn set_spent_at_gives_a_row_that_needs_a_date_its_date_and_keeps_the_rest() {
        let mut conn = mem();
        let id = insert_undated(&conn, "+12026-07-08");
        let later = fixed_now() + chrono::Duration::hours(1);

        let record = set_spent_at(&mut conn, id, "2026/07/08", later).unwrap();

        assert_eq!(record.spent_at, "2026-07-08");
        assert_eq!(record.updated_at, later.to_rfc3339());
        assert_eq!(
            (
                record.amount_minor,
                record.currency_code.as_str(),
                record.main_amount_minor,
                record.exchange_rate.as_str()
            ),
            (1000, "USD", 58000, "58")
        );
        assert_eq!(
            (record.rate_source.as_str(), record.rate_date.as_str(), record.notes.as_str()),
            ("manual", "2026-11-14", "undated")
        );
        assert_eq!(tag_ids(&conn, id), [3]);
        let manila = zone::DeviceZone::parse("Asia/Manila").unwrap();
        assert!(read::expenses::needing_date(&conn, &manila).unwrap().is_empty());
        assert_eq!(read::expenses::dated(&conn, &manila).unwrap().len(), 1);
    }

    #[test]
    fn set_spent_at_takes_an_instant_like_a_create() {
        let mut conn = mem();
        let id = insert_undated(&conn, "someday");
        let record = set_spent_at(&mut conn, id, " 2026-07-08T12:00:00+08:00 ", fixed_now()).unwrap();
        assert_eq!(record.spent_at, "2026-07-08T12:00:00+08:00");
    }

    #[test]
    fn set_spent_at_refuses_a_date_a_create_would_refuse_and_changes_nothing() {
        let mut conn = mem();
        let id = insert_undated(&conn, "someday");
        for bad in ["+12026-07-08", "-0001-01-01", "9999-12-31T23:00:00-05:00", "yesterday", ""] {
            let err = set_spent_at(&mut conn, id, bad, fixed_now()).unwrap_err();
            assert_eq!(err.to_string(), "invalid date", "{bad}");
        }
        let stored = read::expenses::get(&conn, id).unwrap();
        assert_eq!((stored.spent_at.as_str(), stored.updated_at.as_str()), ("someday", "2026-01-01"));
    }

    #[test]
    fn set_spent_at_on_a_missing_row_is_not_found() {
        let mut conn = mem();
        assert!(matches!(set_spent_at(&mut conn, 404, "2026-07-08", fixed_now()), Err(StoreError::NotFound)));
    }
}
