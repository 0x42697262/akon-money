//! Expense queries: get / list / all.

use rusqlite::{params, params_from_iter, types::Value, Connection, OptionalExtension};

use crate::error::StoreError;
use crate::models::{ExpenseQuery, ExpenseRecord, Page, Sort, CURRENCY_SYMBOL};
use crate::read::tags;

const COLS: &str = "id, amount_minor, currency_code, currency_exponent, \
    main_amount_minor, main_currency_code, exchange_rate, rate_source, rate_date, \
                    notes, spent_at, created_at, updated_at";

pub fn get(conn: &Connection, id: i64) -> Result<ExpenseRecord, StoreError> {
    let mut rec = conn
        .query_row(
            &format!("SELECT {COLS} FROM expenses WHERE id = ?1"),
            params![id],
            map_row,
        )
        .optional()?
        .ok_or(StoreError::NotFound)?;
    rec.tags = tags::for_expense(conn, id)?;
    Ok(rec)
}

pub fn list(conn: &Connection, q: &ExpenseQuery) -> Result<Page<ExpenseRecord>, StoreError> {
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
    if !q.exclude_tag_ids.is_empty() {
        let ph = q
            .exclude_tag_ids
            .iter()
            .map(|_| "?")
            .collect::<Vec<_>>()
            .join(",");
        clauses.push(format!(
            "NOT EXISTS (SELECT 1 FROM expense_tags et WHERE et.expense_id = expenses.id AND et.tag_id IN ({ph}))"
        ));
        for id in &q.exclude_tag_ids {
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

    // Newest/Oldest sort by the full local timestamp (date AND time of day), so
    // same-day rows order by when they happened; id is only a final tiebreak for
    // identical (or date-only) timestamps.
    let order = match q.sort {
        Sort::Newest => "datetime(spent_at,'localtime') DESC, id DESC",
        Sort::Oldest => "datetime(spent_at,'localtime') ASC, id DESC",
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
        rec.tags = tags::for_expense(conn, rec.id)?;
    }

    Ok(Page {
        items,
        total: total as u32,
        page: q.page,
        page_size,
    })
}

/// Every expense (no pagination), newest first — used for CSV export.
pub fn all(conn: &Connection) -> Result<Vec<ExpenseRecord>, StoreError> {
    let mut stmt = conn.prepare(&format!(
        "SELECT {COLS} FROM expenses ORDER BY datetime(spent_at,'localtime') DESC, id DESC"
    ))?;
    let mut items: Vec<ExpenseRecord> = stmt
        .query_map([], map_row)?
        .collect::<rusqlite::Result<Vec<_>>>()?;
    for rec in &mut items {
        rec.tags = tags::for_expense(conn, rec.id)?;
    }
    Ok(items)
}

fn symbol_of(code: &str) -> &'static str {
    crate::currency::lookup(code).map_or(CURRENCY_SYMBOL, |currency| currency.symbol)
}

fn exponent_of(code: &str) -> u32 {
    crate::currency::lookup(code).map_or(crate::models::CURRENCY_EXPONENT, |currency| currency.exponent)
}

fn map_row(row: &rusqlite::Row) -> rusqlite::Result<ExpenseRecord> {
    let amount_minor = row.get::<_, i64>("amount_minor")? as u64;
    let exponent = row.get::<_, i64>("currency_exponent")? as u32;
    let currency_code: String = row.get("currency_code")?;
    let main_amount_minor = row.get::<_, i64>("main_amount_minor")? as u64;
    let main_currency_code: String = row.get("main_currency_code")?;
    let main_currency_exponent = exponent_of(&main_currency_code);
    Ok(ExpenseRecord {
        id: row.get("id")?,
        amount_minor,
        amount_display: crate::money::render_with_symbol(amount_minor, exponent, symbol_of(&currency_code)),
        main_amount_display: crate::money::render_with_symbol(
            main_amount_minor,
            main_currency_exponent,
            symbol_of(&main_currency_code),
        ),
        main_amount_minor,
        main_currency_exponent,
        main_currency_code,
        exchange_rate: row.get("exchange_rate")?,
        rate_source: row.get("rate_source")?,
        rate_date: row.get("rate_date")?,
        currency_code,
        currency_exponent: exponent,
        notes: row.get("notes")?,
        spent_at: row.get("spent_at")?,
        created_at: row.get("created_at")?,
        updated_at: row.get("updated_at")?,
        tags: Vec::new(),
    })
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::models::NewExpense;
    use crate::write;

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
            ..Default::default()
        }
    }

    #[test]
    fn lists_with_sort_and_pagination() {
        let mut conn = mem();
        for (amt, day) in [(100, "01"), (300, "02"), (200, "03")] {
            let mut e = sample(amt, vec![]);
            e.spent_at = format!("2026-07-{day}T09:00:00+08:00");
            write::expenses::create(&mut conn, &e).unwrap();
        }
        let q = ExpenseQuery {
            search: None,
            tag_ids: vec![],
            exclude_tag_ids: vec![],
            from: None,
            to: None,
            sort: Sort::HighestAmount,
            page: 0,
            page_size: 2,
        };
        let page = list(&conn, &q).unwrap();
        assert_eq!(page.total, 3);
        assert_eq!(page.items.len(), 2);
        assert_eq!(page.items[0].amount_minor, 300); // highest first
        assert_eq!(page.items[1].amount_minor, 200);
    }

    #[test]
    fn newest_sort_orders_same_day_rows_by_time() {
        let mut conn = mem();
        // Same calendar day, inserted out of time order. Newest must return them
        // by time of day (latest first), not merely by insertion id.
        for (amt, hm) in [(100, "08:00"), (300, "20:00"), (200, "13:00")] {
            let mut e = sample(amt, vec![]);
            e.spent_at = format!("2026-07-07T{hm}:00+08:00");
            write::expenses::create(&mut conn, &e).unwrap();
        }
        let q = ExpenseQuery {
            search: None,
            tag_ids: vec![],
            exclude_tag_ids: vec![],
            from: None,
            to: None,
            sort: Sort::Newest,
            page: 0,
            page_size: 20,
        };
        let page = list(&conn, &q).unwrap();
        assert_eq!(
            page.items.iter().map(|e| e.amount_minor).collect::<Vec<_>>(),
            vec![300, 200, 100] // 20:00, 13:00, 08:00
        );
    }

    #[test]
    fn exclude_tag_ids_drops_rows_with_that_tag() {
        let mut conn = mem();
        write::expenses::create(&mut conn, &sample(100, vec![0])).unwrap(); // tag 0
        write::expenses::create(&mut conn, &sample(200, vec![])).unwrap(); // untagged
        let q = ExpenseQuery {
            search: None,
            tag_ids: vec![],
            exclude_tag_ids: vec![0],
            from: None,
            to: None,
            sort: Sort::Newest,
            page: 0,
            page_size: 20,
        };
        let page = list(&conn, &q).unwrap();
        assert_eq!(page.total, 1);
        assert_eq!(page.items[0].amount_minor, 200); // the tagged row is excluded
    }

    #[test]
    fn search_matches_note_and_tag_name() {
        let mut conn = mem();
        let mut e = sample(100, vec![0]); // tag 0 = "Daily Food"
        e.notes = "Sinigang".into();
        write::expenses::create(&mut conn, &e).unwrap();
        write::expenses::create(&mut conn, &sample(100, vec![])).unwrap(); // "Lunch", no tags

        let mut q = ExpenseQuery {
            search: Some("sinigang".into()),
            tag_ids: vec![],
            exclude_tag_ids: vec![],
            from: None,
            to: None,
            sort: Sort::Newest,
            page: 0,
            page_size: 20,
        };
        assert_eq!(list(&conn, &q).unwrap().total, 1);

        q.search = Some("Daily Food".into()); // match by tag name
        assert_eq!(list(&conn, &q).unwrap().total, 1);
    }

    #[test]
    fn filters_date_only_spent_at() {
        let mut conn = mem();
        let mut e = sample(100, vec![]);
        e.spent_at = "2026/07/07".into();
        write::expenses::create(&mut conn, &e).unwrap();

        let q = ExpenseQuery {
            search: None,
            tag_ids: vec![],
            exclude_tag_ids: vec![],
            from: Some("2026-07-07".into()),
            to: Some("2026-07-07".into()),
            sort: Sort::Newest,
            page: 0,
            page_size: 20,
        };
        assert_eq!(list(&conn, &q).unwrap().total, 1);
    }
}
