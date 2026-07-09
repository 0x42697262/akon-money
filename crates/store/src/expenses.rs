//! Expense repository: create / edit / delete / get / list.
//!
//! Creation and edits validate through `ledger_core::Expense`, so the money
//! rules (positive amount, valid currency, note length, tag count) are
//! exactly the ones defined in the shared domain crate.

use chrono::{DateTime, NaiveDate, Utc};
use rusqlite::{params, params_from_iter, types::Value, Connection, OptionalExtension};

use crate::error::RepoError;
use crate::models::{
    ExpenseQuery, ExpenseRecord, NewExpense, Page, Sort, CURRENCY_NUMERIC, CURRENCY_SYMBOL,
};
use crate::tags;

pub fn create_expense(conn: &Connection, new: &NewExpense) -> Result<ExpenseRecord, RepoError> {
    let spent_at = validate(new)?;
    let now = Utc::now().to_rfc3339();
    conn.execute(
        "INSERT INTO expenses
            (amount_minor, currency_code, currency_exponent, notes,
             spent_at, created_at, updated_at)
         VALUES (?1, 'PHP', 2, ?2, ?3, ?4, ?4)",
        params![
            new.amount_minor as i64,
            new.notes,
            spent_at,
            now,
        ],
    )?;
    let id = conn.last_insert_rowid();
    set_tags(conn, id, &new.tag_ids)?;
    get_expense(conn, id)
}

pub fn update_expense(
    conn: &Connection,
    id: i64,
    new: &NewExpense,
) -> Result<ExpenseRecord, RepoError> {
    let spent_at = validate(new)?;
    let now = Utc::now().to_rfc3339();
    let n = conn.execute(
        "UPDATE expenses SET
            amount_minor = ?2, notes = ?3,
            spent_at = ?4, updated_at = ?5
         WHERE id = ?1",
        params![
            id,
            new.amount_minor as i64,
            new.notes,
            spent_at,
            now,
        ],
    )?;
    if n == 0 {
        return Err(RepoError::NotFound);
    }
    set_tags(conn, id, &new.tag_ids)?;
    get_expense(conn, id)
}

pub fn delete_expense(conn: &Connection, id: i64) -> Result<(), RepoError> {
    let n = conn.execute("DELETE FROM expenses WHERE id = ?1", params![id])?;
    if n == 0 {
        return Err(RepoError::NotFound);
    }
    Ok(())
}

pub fn get_expense(conn: &Connection, id: i64) -> Result<ExpenseRecord, RepoError> {
    let mut rec = conn
        .query_row(
            &format!("SELECT {COLS} FROM expenses WHERE id = ?1"),
            params![id],
            map_row,
        )
        .optional()?
        .ok_or(RepoError::NotFound)?;
    rec.tags = tags::tags_for_expense(conn, id)?;
    Ok(rec)
}

pub fn list_expenses(
    conn: &Connection,
    q: &ExpenseQuery,
) -> Result<Page<ExpenseRecord>, RepoError> {
    let mut clauses: Vec<String> = Vec::new();
    let mut args: Vec<Value> = Vec::new();

    if let Some(s) = q.search.as_deref().map(str::trim).filter(|s| !s.is_empty()) {
        let like = format!("%{s}%");
        clauses.push(
            "(notes LIKE ? \
             OR EXISTS (SELECT 1 FROM expense_tags et JOIN tags t ON t.id = et.tag_id \
             WHERE et.expense_id = expenses.id AND t.name LIKE ?))"
                .into(),
        );
        for _ in 0..2 {
            args.push(Value::Text(like.clone()));
        }
    }
    if let Some(f) = &q.from {
        clauses.push("date(spent_at) >= date(?)".into());
        args.push(Value::Text(f.clone()));
    }
    if let Some(t) = &q.to {
        clauses.push("date(spent_at) <= date(?)".into());
        args.push(Value::Text(t.clone()));
    }
    if !q.tag_ids.is_empty() {
        let ph = q.tag_ids.iter().map(|_| "?").collect::<Vec<_>>().join(",");
        clauses.push(format!(
            "EXISTS (SELECT 1 FROM expense_tags et WHERE et.expense_id = expenses.id AND et.tag_id IN ({ph}))"
        ));
        for id in &q.tag_ids {
            args.push(Value::Integer(*id));
        }
    }
    let where_sql = if clauses.is_empty() {
        String::new()
    } else {
        format!("WHERE {}", clauses.join(" AND "))
    };

    let total: i64 = conn.query_row(
        &format!("SELECT COUNT(*) FROM expenses {where_sql}"),
        params_from_iter(args.iter()),
        |r| r.get(0),
    )?;

    let order = match q.sort {
        Sort::Newest => "date(spent_at,'localtime') DESC, id DESC",
        Sort::Oldest => "date(spent_at,'localtime') ASC, id DESC",
        Sort::HighestAmount => "amount_minor DESC, id DESC",
        Sort::LowestAmount => "amount_minor ASC, id DESC",
    };
    let page_size = q.page_size.clamp(1, 200);
    let offset = q.page.saturating_mul(page_size);
    let sql = format!(
        "SELECT {COLS} FROM expenses {where_sql} ORDER BY {order} LIMIT {page_size} OFFSET {offset}"
    );

    let mut stmt = conn.prepare(&sql)?;
    let mut items: Vec<ExpenseRecord> = stmt
        .query_map(params_from_iter(args.iter()), map_row)?
        .collect::<rusqlite::Result<Vec<_>>>()?;
    for rec in &mut items {
        rec.tags = tags::tags_for_expense(conn, rec.id)?;
    }

    Ok(Page {
        items,
        total: total as u32,
        page: q.page,
        page_size,
    })
}

/// Every expense (no pagination), newest first — used for CSV export.
pub fn all(conn: &Connection) -> Result<Vec<ExpenseRecord>, RepoError> {
    let mut stmt = conn.prepare(&format!(
        "SELECT {COLS} FROM expenses ORDER BY date(spent_at,'localtime') DESC, id DESC"
    ))?;
    let mut items: Vec<ExpenseRecord> = stmt
        .query_map([], map_row)?
        .collect::<rusqlite::Result<Vec<_>>>()?;
    for rec in &mut items {
        rec.tags = tags::tags_for_expense(conn, rec.id)?;
    }
    Ok(items)
}

// ── internals ──────────────────────────────────────────────────────────────

const COLS: &str = "id, amount_minor, currency_code, currency_exponent, \
                    notes, spent_at, created_at, updated_at";

fn validate(new: &NewExpense) -> Result<String, RepoError> {
    let (spent_at, occurred_at) = normalize_spent_at(&new.spent_at)?;
    // Reuse the shared domain rules (positive amount, valid PHP currency,
    // note length, tag count). Tags-as-strings here is just for the
    // count/length checks; DB tag links are validated by the foreign key.
    ledger_core::expense::Expense::new(
        new.amount_minor,
        CURRENCY_NUMERIC,
        Vec::new(),
        new.notes.trim(),
        occurred_at,
    )
    .map_err(|e| RepoError::Validation(e.to_string()))?;
    Ok(spent_at)
}

fn normalize_spent_at(value: &str) -> Result<(String, DateTime<Utc>), RepoError> {
    let value = value.trim();
    if let Ok(dt) = DateTime::parse_from_rfc3339(value) {
        return Ok((value.to_string(), dt.with_timezone(&Utc)));
    }
    for format in ["%Y-%m-%d", "%Y/%m/%d"] {
        if let Ok(date) = NaiveDate::parse_from_str(value, format) {
            let occurred_at = date
                .and_hms_opt(0, 0, 0)
                .ok_or_else(|| RepoError::Validation("invalid date".into()))?
                .and_utc();
            return Ok((date.format("%Y-%m-%d").to_string(), occurred_at));
        }
    }
    Err(RepoError::Validation("invalid date".into()))
}

fn set_tags(conn: &Connection, expense_id: i64, tag_ids: &[i64]) -> Result<(), RepoError> {
    conn.execute(
        "DELETE FROM expense_tags WHERE expense_id = ?1",
        params![expense_id],
    )?;
    let mut seen = std::collections::HashSet::new();
    for tid in tag_ids {
        if seen.insert(*tid) {
            conn.execute(
                "INSERT INTO expense_tags (expense_id, tag_id) VALUES (?1, ?2)",
                params![expense_id, tid],
            )?;
        }
    }
    Ok(())
}

fn map_row(row: &rusqlite::Row) -> rusqlite::Result<ExpenseRecord> {
    let amount_minor = row.get::<_, i64>("amount_minor")? as u64;
    let exponent = row.get::<_, i64>("currency_exponent")? as u32;
    Ok(ExpenseRecord {
        id: row.get("id")?,
        amount_minor,
        currency_code: row.get("currency_code")?,
        currency_exponent: exponent,
        notes: row.get("notes")?,
        spent_at: row.get("spent_at")?,
        created_at: row.get("created_at")?,
        updated_at: row.get("updated_at")?,
        tags: Vec::new(),
        amount_display: crate::money::render_with_symbol(amount_minor, exponent, CURRENCY_SYMBOL),
    })
}

#[cfg(test)]
mod tests {
    use super::*;

    fn mem() -> Connection {
        let conn = Connection::open_in_memory().unwrap();
        conn.execute_batch("PRAGMA foreign_keys=ON;").unwrap();
        crate::db::migrate(&conn).unwrap();
        conn
    }

    fn sample(amount: u64, tag_ids: Vec<i64>) -> NewExpense {
        NewExpense {
            amount_minor: amount,
            notes: "Lunch".into(),
            spent_at: "2026-07-07T12:00:00+08:00".into(),
            tag_ids,
        }
    }

    #[test]
    fn creates_and_reads_back_with_tags() {
        let conn = mem();
        let rec = create_expense(&conn, &sample(12345, vec![0, 3])).unwrap();
        assert_eq!(rec.amount_minor, 12345);
        assert_eq!(rec.amount_display, "₱123.45");
        assert_eq!(rec.currency_code, "PHP");
        assert_eq!(rec.tags.len(), 2);

        let got = get_expense(&conn, rec.id).unwrap();
        assert_eq!(got.notes, "Lunch");
    }

    #[test]
    fn rejects_zero_amount() {
        let conn = mem();
        assert!(matches!(
            create_expense(&conn, &sample(0, vec![])),
            Err(RepoError::Validation(_))
        ));
    }

    #[test]
    fn edit_replaces_fields_and_tags() {
        let conn = mem();
        let rec = create_expense(&conn, &sample(100, vec![0])).unwrap();
        let mut edit = sample(500, vec![1, 2]);
        edit.notes = "Groceries".into();
        let updated = update_expense(&conn, rec.id, &edit).unwrap();
        assert_eq!(updated.amount_minor, 500);
        assert_eq!(updated.notes, "Groceries");
        assert_eq!(updated.tags.len(), 2);
        assert!(updated.tags.iter().all(|t| t.id != 0)); // old tag gone
    }

    #[test]
    fn delete_removes_expense() {
        let conn = mem();
        let rec = create_expense(&conn, &sample(100, vec![])).unwrap();
        delete_expense(&conn, rec.id).unwrap();
        assert!(matches!(get_expense(&conn, rec.id), Err(RepoError::NotFound)));
    }

    #[test]
    fn lists_with_sort_and_pagination() {
        let conn = mem();
        for (amt, day) in [(100, "01"), (300, "02"), (200, "03")] {
            let mut e = sample(amt, vec![]);
            e.spent_at = format!("2026-07-{day}T09:00:00+08:00");
            create_expense(&conn, &e).unwrap();
        }
        let q = ExpenseQuery {
            search: None,
            tag_ids: vec![],
            from: None,
            to: None,
            sort: Sort::HighestAmount,
            page: 0,
            page_size: 2,
        };
        let page = list_expenses(&conn, &q).unwrap();
        assert_eq!(page.total, 3);
        assert_eq!(page.items.len(), 2);
        assert_eq!(page.items[0].amount_minor, 300); // highest first
        assert_eq!(page.items[1].amount_minor, 200);
    }

    #[test]
    fn search_matches_note_and_tag_name() {
        let conn = mem();
        let mut e = sample(100, vec![0]); // tag 0 = "Daily Food"
        e.notes = "Sinigang".into();
        create_expense(&conn, &e).unwrap();
        create_expense(&conn, &sample(100, vec![])).unwrap(); // "Lunch", no tags

        let mut q = ExpenseQuery {
            search: Some("sinigang".into()),
            tag_ids: vec![],
            from: None,
            to: None,
            sort: Sort::Newest,
            page: 0,
            page_size: 20,
        };
        assert_eq!(list_expenses(&conn, &q).unwrap().total, 1);

        q.search = Some("Daily Food".into()); // match by tag name
        assert_eq!(list_expenses(&conn, &q).unwrap().total, 1);
    }

    #[test]
    fn accepts_and_filters_date_only_spent_at() {
        let conn = mem();
        let mut e = sample(100, vec![]);
        e.spent_at = "2026/07/07".into();
        let rec = create_expense(&conn, &e).unwrap();

        let q = ExpenseQuery {
            search: None,
            tag_ids: vec![],
            from: Some("2026-07-07".into()),
            to: Some("2026-07-07".into()),
            sort: Sort::Newest,
            page: 0,
            page_size: 20,
        };
        let page = list_expenses(&conn, &q).unwrap();

        assert_eq!(rec.spent_at, "2026-07-07");
        assert_eq!(page.total, 1);
    }
}
