//! Expense queries: get / list / all.

use std::collections::{BTreeMap, HashMap, HashSet};

use rusqlite::functions::FunctionFlags;
use rusqlite::{params, params_from_iter, types::Value, Connection, OptionalExtension};
use zone::DeviceZone;

use crate::constants::{MAX_PAGE_SIZE, MIN_PAGE_SIZE};
use crate::error::StoreError;
use crate::models::{DaySummary, ExpenseQuery, ExpenseRecord, Page, Sort, Tag, CURRENCY_SYMBOL};
use crate::read::recurring::{self, Charge};
use crate::read::tags;
use crate::spent_at::{self, needs_date, NEEDS_DATE_FUNCTION};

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

const LOCAL_DATE_FUNCTION: &str = "device_local_date";
const LOCAL_DATE_SQL: &str = "device_local_date(spent_at)";

fn filter_sql(conn: &Connection, query: &ExpenseQuery, zone: &DeviceZone) -> Result<(String, Vec<Value>), StoreError> {
    let bound = zone.clone();
    conn.create_scalar_function(
        LOCAL_DATE_FUNCTION,
        1,
        FunctionFlags::SQLITE_UTF8 | FunctionFlags::SQLITE_DETERMINISTIC,
        move |context| Ok(context.get_raw(0).as_str().ok().and_then(|spent_at| bound.local_date_key(spent_at))),
    )?;
    spent_at::register(conn, zone)?;
    Ok(filter_clauses(query))
}

fn filter_clauses(query: &ExpenseQuery) -> (String, Vec<Value>) {
    let mut clauses: Vec<String> = vec![format!("NOT {NEEDS_DATE_FUNCTION}(spent_at)")];
    let mut args: Vec<Value> = Vec::new();

    if let Some(term) = query.search.as_deref().map(str::trim).filter(|term| !term.is_empty()) {
        let like = format!("%{term}%");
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
    if let Some(from) = &query.from {
        clauses.push(format!("{LOCAL_DATE_SQL} >= date(?)"));
        args.push(Value::Text(from.clone()));
    }
    if let Some(to) = &query.to {
        clauses.push(format!("{LOCAL_DATE_SQL} <= date(?)"));
        args.push(Value::Text(to.clone()));
    }
    if let Some(min) = query.min_amount_minor {
        clauses.push("main_amount_minor >= ?".into());
        args.push(Value::Integer(min.min(i64::MAX as u64) as i64));
    }
    if let Some(max) = query.max_amount_minor {
        clauses.push("main_amount_minor <= ?".into());
        args.push(Value::Integer(max.min(i64::MAX as u64) as i64));
    }
    if !query.tag_ids.is_empty() {
        let ph = query.tag_ids.iter().map(|_| "?").collect::<Vec<_>>().join(",");
        clauses.push(format!(
            "EXISTS (SELECT 1 FROM expense_tags et WHERE et.expense_id = expenses.id AND et.tag_id IN ({ph}))"
        ));
        for id in &query.tag_ids {
            args.push(Value::Integer(*id));
        }
    }
    if !query.exclude_tag_ids.is_empty() {
        let ph = query
            .exclude_tag_ids
            .iter()
            .map(|_| "?")
            .collect::<Vec<_>>()
            .join(",");
        clauses.push(format!(
            "NOT EXISTS (SELECT 1 FROM expense_tags et WHERE et.expense_id = expenses.id AND et.tag_id IN ({ph}))"
        ));
        for id in &query.exclude_tag_ids {
            args.push(Value::Integer(*id));
        }
    }
    if !query.weekdays.is_empty() {
        let ph = query.weekdays.iter().map(|_| "?").collect::<Vec<_>>().join(",");
        clauses.push(format!("((CAST(strftime('%w', {LOCAL_DATE_SQL}) AS INTEGER) + 6) % 7 + 1) IN ({ph})"));
        for day in &query.weekdays {
            args.push(Value::Integer(i64::from(*day)));
        }
    }
    (format!("WHERE {}", clauses.join(" AND ")), args)
}

pub fn list(conn: &Connection, query: &ExpenseQuery, zone: &DeviceZone) -> Result<Page<ExpenseRecord>, StoreError> {
    let (where_sql, args) = filter_sql(conn, query, zone)?;

    let total: i64 = conn.query_row(
        &format!("SELECT COUNT(*) FROM expenses {where_sql}"),
        params_from_iter(args.iter()),
        |row| row.get(0),
    )?;

    let order = match query.sort {
        Sort::Newest => "datetime(spent_at) DESC, id DESC",
        Sort::Oldest => "datetime(spent_at) ASC, id DESC",
        Sort::HighestAmount => "main_amount_minor DESC, id DESC",
        Sort::LowestAmount => "main_amount_minor ASC, id DESC",
    };
    let page_size = query.page_size.clamp(MIN_PAGE_SIZE, MAX_PAGE_SIZE);
    let offset = query.page.saturating_mul(page_size);
    let sql = format!(
        "SELECT {COLS} FROM expenses {where_sql} ORDER BY {order} LIMIT {page_size} OFFSET {offset}"
    );

    let mut stmt = conn.prepare(&sql)?;
    let mut items: Vec<ExpenseRecord> = stmt
        .query_map(params_from_iter(args.iter()), map_row)?
        .collect::<rusqlite::Result<Vec<_>>>()?;
    let ids: Vec<i64> = items.iter().map(|item| item.id).collect();
    attach_tags(&mut items, tags::for_expenses(conn, &ids)?);

    Ok(Page {
        items,
        total: total as u32,
        page: query.page,
        page_size,
    })
}

/// Spending per local day (newest first) for the rows `q` matches, ignoring its sort and paging.
pub fn day_summaries(conn: &Connection, query: &ExpenseQuery, zone: &DeviceZone) -> Result<Vec<DaySummary>, StoreError> {
    let (where_sql, args) = filter_sql(conn, query, zone)?;
    let mut stmt = conn.prepare(&format!(
        "SELECT id, spent_at, main_amount_minor, {IS_TRANSFER_SQL} FROM expenses {where_sql}"
    ))?;
    let rows = stmt
        .query_map(params_from_iter(args.iter()), |row| {
            Ok((
                row.get::<_, i64>(0)?,
                row.get::<_, String>(1)?,
                row.get::<_, i64>(2)?,
                row.get::<_, bool>(3)?,
            ))
        })?
        .collect::<rusqlite::Result<Vec<_>>>()?;
    let recurring = recurring_among(conn, &rows, zone)?;
    let mut days: BTreeMap<String, DaySummary> = BTreeMap::new();
    for (id, spent_at, amount, is_transfer) in rows {
        let date = zone.local_date_key(&spent_at)
            .ok_or(StoreError::UnreadableDate { expense_id: id })?;
        let amount = amount.max(0) as u64;
        let day = days.entry(date.clone()).or_insert_with(|| DaySummary {
            date,
            spent_minor: 0,
            count: 0,
            transfer_count: 0,
            transfer_minor: 0,
            recurring_minor: 0,
        });
        if is_transfer {
            day.transfer_count = day.transfer_count.saturating_add(1);
            day.transfer_minor = day.transfer_minor.saturating_add(amount);
        } else {
            day.spent_minor = day.spent_minor.saturating_add(amount);
            day.count = day.count.saturating_add(1);
            if recurring.contains(&id) {
                day.recurring_minor = day.recurring_minor.saturating_add(amount);
            }
        }
    }
    Ok(days.into_values().rev().collect())
}

/// Ids of every row `q` matches, ignoring its sort and paging.
pub fn ids(conn: &Connection, query: &ExpenseQuery, zone: &DeviceZone) -> Result<HashSet<i64>, StoreError> {
    let (where_sql, args) = filter_sql(conn, query, zone)?;
    let mut stmt = conn.prepare(&format!("SELECT id FROM expenses {where_sql}"))?;
    let ids = stmt
        .query_map(params_from_iter(args.iter()), |row| row.get::<_, i64>(0))?
        .collect::<rusqlite::Result<HashSet<_>>>()?;
    Ok(ids)
}

const IS_TRANSFER_SQL: &str = "EXISTS (SELECT 1 FROM expense_tags et JOIN tags t ON t.id = et.tag_id \
     WHERE et.expense_id = expenses.id AND t.is_transfer = 1)";

fn recurring_among(
    conn: &Connection,
    rows: &[(i64, String, i64, bool)],
    zone: &DeviceZone,
) -> Result<HashSet<i64>, StoreError> {
    let wanted: HashSet<i64> = rows.iter().filter(|row| !row.3).map(|row| row.0).collect();
    if wanted.is_empty() {
        return Ok(HashSet::new());
    }
    let history = spending_charges(conn, zone)?;
    let candidates: Vec<Charge> = history.iter().filter(|charge| wanted.contains(&charge.id)).cloned().collect();
    Ok(recurring::recurring_ids(&history, &candidates))
}

fn spending_charges(conn: &Connection, zone: &DeviceZone) -> Result<Vec<Charge>, StoreError> {
    let mut stmt = conn.prepare(&format!(
        "SELECT expenses.id, spent_at, main_amount_minor, group_concat(link.tag_id) FROM expenses \
         JOIN expense_tags link ON link.expense_id = expenses.id \
         WHERE NOT {IS_TRANSFER_SQL} GROUP BY expenses.id"
    ))?;
    let rows = stmt.query_map([], |row| {
        Ok((row.get::<_, i64>(0)?, row.get::<_, String>(1)?, row.get::<_, i64>(2)?, row.get::<_, String>(3)?))
    })?;
    let mut charges = Vec::new();
    for row in rows {
        let (id, spent_at, amount, tags) = row?;
        if needs_date(&spent_at, zone) {
            continue;
        }
        let date = zone.local_date(&spent_at).ok_or(StoreError::UnreadableDate { expense_id: id })?;
        let tag_ids = tags.split(',').filter_map(|tag| tag.parse().ok()).collect();
        charges.push(Charge { id, date, amount_minor: amount.max(0) as u64, tag_ids });
    }
    Ok(charges)
}

/// Every expense (no pagination), newest first, including rows that need a date — used for CSV export.
pub fn all(conn: &Connection) -> Result<Vec<ExpenseRecord>, StoreError> {
    let mut stmt = conn.prepare(&format!(
        "SELECT {COLS} FROM expenses ORDER BY datetime(spent_at) DESC, id DESC"
    ))?;
    let mut items: Vec<ExpenseRecord> = stmt
        .query_map([], map_row)?
        .collect::<rusqlite::Result<Vec<_>>>()?;
    attach_tags(&mut items, tags::by_expense(conn)?);
    Ok(items)
}

/// [`all`] without the rows that need a date (see [`crate::spent_at`]) — used for reports.
pub fn dated(conn: &Connection, zone: &DeviceZone) -> Result<Vec<ExpenseRecord>, StoreError> {
    let mut rows = all(conn)?;
    rows.retain(|row| !needs_date(&row.spent_at, zone));
    Ok(rows)
}

/// The rows that need a date, oldest id first, with their stored `spent_at` text.
pub fn needing_date(
    conn: &Connection,
    zone: &DeviceZone,
) -> Result<Vec<ExpenseRecord>, StoreError> {
    let mut rows = all(conn)?;
    rows.retain(|row| needs_date(&row.spent_at, zone));
    rows.sort_by_key(|row| row.id);
    Ok(rows)
}

fn attach_tags(items: &mut [ExpenseRecord], mut tags_by_expense: HashMap<i64, Vec<Tag>>) {
    for item in items {
        item.tags = tags_by_expense.remove(&item.id).unwrap_or_default();
    }
}

fn symbol_of(code: &str) -> &'static str {
    crate::currency::lookup(code).map_or(CURRENCY_SYMBOL, |currency| currency.symbol)
}

fn exponent_of(code: &str) -> u32 {
    crate::currency::lookup(code).map_or(crate::models::CURRENCY_EXPONENT, |currency| currency.exponent)
}

fn map_row(row: &rusqlite::Row) -> rusqlite::Result<ExpenseRecord> {
    let amount_minor = row.get::<_, i64>("amount_minor")?;
    let exponent = row.get::<_, i64>("currency_exponent")? as u32;
    let currency_code: String = row.get("currency_code")?;
    let main_amount_minor = row.get::<_, i64>("main_amount_minor")?;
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
    use crate::test_clock::fixed_now;
    use crate::models::NewExpense;
    use crate::write;
    use rusqlite::trace::{TraceEvent, TraceEventCodes};

    const MANILA: &str = "Asia/Manila";
    const NEW_YORK: &str = "America/New_York";
    const BERLIN: &str = "Europe/Berlin";
    const BOGOTA: &str = "America/Bogota";
    const MONDAY: u8 = 1;
    const TUESDAY: u8 = 2;
    const WEDNESDAY: u8 = 3;
    const THURSDAY: u8 = 4;
    const FRIDAY: u8 = 5;
    const SATURDAY: u8 = 6;
    const SUNDAY: u8 = 7;

    fn zone(id: &str) -> DeviceZone {
        DeviceZone::parse(id).unwrap()
    }

    fn manila() -> DeviceZone {
        DeviceZone::parse(MANILA).unwrap()
    }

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

    #[test]
    fn lists_with_sort_and_pagination() {
        let mut conn = mem();
        for (amt, day) in [(100, "01"), (300, "02"), (200, "03")] {
            let mut expense = sample(amt, vec![]);
            expense.spent_at = format!("2026-07-{day}T09:00:00+08:00");
            write::expenses::create(&mut conn, &expense, fixed_now()).unwrap();
        }
        let filter = ExpenseQuery {
            search: None,
            tag_ids: vec![],
            exclude_tag_ids: vec![],
            from: None,
            to: None,
            min_amount_minor: None,
            max_amount_minor: None,
            weekdays: vec![],
            sort: Sort::HighestAmount,
            page: 0,
            page_size: 2,
        };
        let page = list(&conn, &filter, &manila()).unwrap();
        assert_eq!(page.total, 3);
        assert_eq!(page.items.len(), 2);
        assert_eq!(page.items[0].amount_minor, 300);
        assert_eq!(page.items[1].amount_minor, 200);
    }

    #[test]
    fn newest_sort_orders_same_day_rows_by_time() {
        let mut conn = mem();
        for (amt, hm) in [(100, "08:00"), (300, "20:00"), (200, "13:00")] {
            let mut expense = sample(amt, vec![]);
            expense.spent_at = format!("2026-07-07T{hm}:00+08:00");
            write::expenses::create(&mut conn, &expense, fixed_now()).unwrap();
        }
        let filter = ExpenseQuery {
            search: None,
            tag_ids: vec![],
            exclude_tag_ids: vec![],
            from: None,
            to: None,
            min_amount_minor: None,
            max_amount_minor: None,
            weekdays: vec![],
            sort: Sort::Newest,
            page: 0,
            page_size: 20,
        };
        let page = list(&conn, &filter, &manila()).unwrap();
        assert_eq!(
            page.items.iter().map(|expense| expense.amount_minor).collect::<Vec<_>>(),
            vec![300, 200, 100]
        );
    }

    #[test]
    fn exclude_tag_ids_drops_rows_with_that_tag() {
        let mut conn = mem();
        write::expenses::create(&mut conn, &sample(100, vec![0]), fixed_now()).unwrap();
        write::expenses::create(&mut conn, &sample(200, vec![]), fixed_now()).unwrap();
        let filter = ExpenseQuery {
            search: None,
            tag_ids: vec![],
            exclude_tag_ids: vec![0],
            from: None,
            to: None,
            min_amount_minor: None,
            max_amount_minor: None,
            weekdays: vec![],
            sort: Sort::Newest,
            page: 0,
            page_size: 20,
        };
        let page = list(&conn, &filter, &manila()).unwrap();
        assert_eq!(page.total, 1);
        assert_eq!(page.items[0].amount_minor, 200);
    }

    #[test]
    fn search_matches_note_and_tag_name() {
        let mut conn = mem();
        let mut expense = sample(100, vec![0]);
        expense.notes = "Sinigang".into();
        write::expenses::create(&mut conn, &expense, fixed_now()).unwrap();
        write::expenses::create(&mut conn, &sample(100, vec![]), fixed_now()).unwrap();

        let mut filter = ExpenseQuery {
            search: Some("sinigang".into()),
            tag_ids: vec![],
            exclude_tag_ids: vec![],
            from: None,
            to: None,
            min_amount_minor: None,
            max_amount_minor: None,
            weekdays: vec![],
            sort: Sort::Newest,
            page: 0,
            page_size: 20,
        };
        assert_eq!(list(&conn, &filter, &manila()).unwrap().total, 1);

        filter.search = Some("Daily Food".into());
        assert_eq!(list(&conn, &filter, &manila()).unwrap().total, 1);
    }

    #[test]
    fn filters_date_only_spent_at() {
        let mut conn = mem();
        let mut expense = sample(100, vec![]);
        expense.spent_at = "2026/07/07".into();
        write::expenses::create(&mut conn, &expense, fixed_now()).unwrap();

        let filter = ExpenseQuery {
            search: None,
            tag_ids: vec![],
            exclude_tag_ids: vec![],
            from: Some("2026-07-07".into()),
            to: Some("2026-07-07".into()),
            min_amount_minor: None,
            max_amount_minor: None,
            weekdays: vec![],
            sort: Sort::Newest,
            page: 0,
            page_size: 20,
        };
        assert_eq!(list(&conn, &filter, &manila()).unwrap().total, 1);
    }

    #[test]
    fn weekdays_filter_by_the_local_wall_date() {
        let mut conn = mem();
        for (amount, at) in [
            (100, "2026-07-06T23:30:00+08:00"),
            (200, "2026-07-07T00:30:00+08:00"),
            (300, "2026-07-12T09:00:00+08:00"),
        ] {
            let mut expense = sample(amount, vec![]);
            expense.spent_at = at.into();
            write::expenses::create(&mut conn, &expense, fixed_now()).unwrap();
        }
        let mut filter = query();
        filter.weekdays = vec![2];
        assert_eq!(amounts(&conn, &filter), vec![200]);
        filter.weekdays = vec![1, 7];
        assert_eq!(amounts(&conn, &filter), vec![100, 300]);
        assert_eq!(day_summaries(&conn, &filter, &manila()).unwrap().len(), 2);
    }

    thread_local! {
        static STATEMENTS: std::cell::Cell<usize> = const { std::cell::Cell::new(0) };
    }

    fn count_statement(_: TraceEvent<'_>) {
        STATEMENTS.with(|count| count.set(count.get() + 1));
    }

    fn statements_during(conn: &mut Connection, work: impl FnOnce(&Connection)) -> usize {
        STATEMENTS.with(|count| count.set(0));
        conn.trace_v2(TraceEventCodes::SQLITE_TRACE_STMT, Some(count_statement)).unwrap();
        work(conn);
        conn.trace_v2(TraceEventCodes::empty(), None::<fn(TraceEvent<'_>)>).unwrap();
        STATEMENTS.with(std::cell::Cell::get)
    }

    fn add_tagged_rows(conn: &mut Connection, rows: usize) {
        for index in 0..rows {
            let tags = if index % 2 == 0 { vec![3, 0] } else { vec![14] };
            create_at(conn, 100 + index as u64, tags, "2026-07-07T09:00:00+08:00");
        }
    }

    fn statements_for_list_and_all(conn: &mut Connection) -> (usize, usize) {
        let mut filter = query();
        filter.page_size = 200;
        let listed = statements_during(conn, |conn| {
            list(conn, &filter, &manila()).unwrap();
        });
        let everything = statements_during(conn, |conn| {
            all(conn).unwrap();
        });
        (listed, everything)
    }

    #[test]
    fn list_and_all_load_tags_with_a_constant_number_of_statements() {
        let mut conn = mem();
        add_tagged_rows(&mut conn, 3);
        let few = statements_for_list_and_all(&mut conn);
        add_tagged_rows(&mut conn, 30);
        let many = statements_for_list_and_all(&mut conn);
        assert_eq!(few, many);
    }

    #[test]
    fn list_and_all_keep_each_rows_tags_in_link_order() {
        let mut conn = mem();
        add_tagged_rows(&mut conn, 4);
        create_at(&mut conn, 999, vec![], "2026-07-08T09:00:00+08:00");
        let mut filter = query();
        filter.sort = Sort::Newest;
        let expected: Vec<(i64, Vec<i64>)> = all(&conn)
            .unwrap()
            .iter()
            .map(|row| (row.id, get(&conn, row.id).unwrap().tags.iter().map(|tag| tag.id).collect()))
            .collect();
        let listed: Vec<(i64, Vec<i64>)> =
            list(&conn, &filter, &manila()).unwrap().items.iter().map(|row| (row.id, row.tags.iter().map(|tag| tag.id).collect())).collect();
        let everything: Vec<(i64, Vec<i64>)> =
            all(&conn).unwrap().iter().map(|row| (row.id, row.tags.iter().map(|tag| tag.id).collect())).collect();
        assert_eq!(listed, expected);
        assert_eq!(everything, expected);
        assert_eq!(expected[0], (5, vec![]));
        assert_eq!(expected[1].1, vec![14]);
        assert_eq!(expected[2].1, vec![3, 0]);
    }

    fn november(conn: &Connection, zone: &DeviceZone) -> Vec<i64> {
        let mut filter = query();
        filter.from = Some("2026-11-01".into());
        filter.to = Some("2026-11-30".into());
        list(conn, &filter, zone).unwrap().items.iter().map(|expense| expense.main_amount_minor).collect()
    }

    #[test]
    fn the_date_range_compares_the_stored_local_wall_date_at_plus_eight() {
        let mut conn = mem();
        create_at(&mut conn, 100, vec![], "2026-10-31T23:30:00+08:00");
        create_at(&mut conn, 200, vec![], "2026-11-01T00:30:00+08:00");
        create_at(&mut conn, 300, vec![], "2026-11-30T23:30:00+08:00");
        create_at(&mut conn, 400, vec![], "2026-12-01T00:30:00+08:00");
        assert_eq!(november(&conn, &manila()), vec![200, 300]);
    }

    #[test]
    fn the_date_range_compares_the_stored_local_wall_date_at_minus_five() {
        let mut conn = mem();
        create_at(&mut conn, 100, vec![], "2026-10-31T23:30:00-05:00");
        create_at(&mut conn, 200, vec![], "2026-11-01T00:30:00-05:00");
        create_at(&mut conn, 300, vec![], "2026-11-30T23:30:00-05:00");
        create_at(&mut conn, 400, vec![], "2026-12-01T00:30:00-05:00");
        create_at(&mut conn, 500, vec![], "2026-11-15");
        assert_eq!(november(&conn, &zone(BOGOTA)), vec![200, 300, 500]);
    }

    fn query() -> ExpenseQuery {
        ExpenseQuery {
            search: None,
            tag_ids: vec![],
            exclude_tag_ids: vec![],
            from: None,
            to: None,
            min_amount_minor: None,
            max_amount_minor: None,
            weekdays: vec![],
            sort: Sort::LowestAmount,
            page: 0,
            page_size: 20,
        }
    }

    fn amounts(conn: &Connection, filter: &ExpenseQuery) -> Vec<i64> {
        list(conn, filter, &manila()).unwrap().items.iter().map(|expense| expense.main_amount_minor).collect()
    }

    fn seed_amounts(conn: &mut Connection) {
        for (amount, tags, note) in [
            (5_000, vec![0], "Lunch"),
            (10_000, vec![0], "Dinner"),
            (15_000, vec![], "Dinner"),
            (20_000, vec![0], "Lunch"),
        ] {
            let mut expense = sample(amount, tags);
            expense.notes = note.into();
            write::expenses::create(conn, &expense, fixed_now()).unwrap();
        }
    }

    #[test]
    fn amount_bounds_are_inclusive() {
        let mut conn = mem();
        seed_amounts(&mut conn);
        let mut filter = query();
        filter.min_amount_minor = Some(10_000);
        filter.max_amount_minor = Some(15_000);
        assert_eq!(amounts(&conn, &filter), vec![10_000, 15_000]);
        assert_eq!(list(&conn, &filter, &manila()).unwrap().total, 2);
    }

    #[test]
    fn amount_bounds_work_alone() {
        let mut conn = mem();
        seed_amounts(&mut conn);
        let mut filter = query();
        filter.min_amount_minor = Some(15_000);
        assert_eq!(amounts(&conn, &filter), vec![15_000, 20_000]);
        filter.min_amount_minor = None;
        filter.max_amount_minor = Some(5_000);
        assert_eq!(amounts(&conn, &filter), vec![5_000]);
    }

    #[test]
    fn absent_amount_bounds_change_nothing() {
        let mut conn = mem();
        seed_amounts(&mut conn);
        assert_eq!(amounts(&conn, &query()), vec![5_000, 10_000, 15_000, 20_000]);
    }

    #[test]
    fn amount_bounds_combine_with_tags_and_search() {
        let mut conn = mem();
        seed_amounts(&mut conn);
        let mut filter = query();
        filter.min_amount_minor = Some(6_000);
        filter.tag_ids = vec![0];
        assert_eq!(amounts(&conn, &filter), vec![10_000, 20_000]);
        filter.search = Some("dinner".into());
        assert_eq!(amounts(&conn, &filter), vec![10_000]);
        filter.tag_ids = vec![];
        filter.exclude_tag_ids = vec![0];
        assert_eq!(amounts(&conn, &filter), vec![15_000]);
    }

    #[test]
    fn amount_bounds_compare_the_main_currency_amount() {
        let mut conn = mem();
        let mut foreign = sample(1_000, vec![]);
        foreign.currency_code = Some("USD".into());
        foreign.rate = Some(crate::models::RateInput {
            rate: "60".into(),
            source: crate::models::RateSource::Manual,
            date: "2026-07-07".into(),
        });
        write::expenses::create(&mut conn, &foreign, fixed_now()).unwrap();
        write::expenses::create(&mut conn, &sample(5_000, vec![]), fixed_now()).unwrap();
        let mut filter = query();
        filter.min_amount_minor = Some(50_000);
        let page = list(&conn, &filter, &manila()).unwrap();
        assert_eq!(page.total, 1);
        assert_eq!(page.items[0].amount_minor, 1_000);
        assert_eq!(page.items[0].main_amount_minor, 60_000);
    }

    #[test]
    fn amount_sorts_use_the_main_currency_amount() {
        let mut conn = mem();
        let mut foreign = sample(1_000, vec![]);
        foreign.currency_code = Some("USD".into());
        foreign.rate = Some(crate::models::RateInput {
            rate: "60".into(),
            source: crate::models::RateSource::Manual,
            date: "2026-07-07".into(),
        });
        write::expenses::create(&mut conn, &foreign, fixed_now()).unwrap();
        write::expenses::create(&mut conn, &sample(5_000, vec![]), fixed_now()).unwrap();
        let mut filter = query();
        filter.sort = Sort::HighestAmount;
        assert_eq!(amounts(&conn, &filter), vec![60_000, 5_000]);
    }

    fn transfer_tag(conn: &Connection) -> i64 {
        conn.query_row("SELECT id FROM tags WHERE is_transfer = 1 ORDER BY id LIMIT 1", [], |row| row.get(0))
            .unwrap()
    }

    #[test]
    fn day_summaries_group_by_local_day_and_leave_transfers_out() {
        let mut conn = mem();
        let transfer = transfer_tag(&conn);
        for (amount, tags, at) in [
            (18_900, vec![0], "2026-11-14T12:20:00+08:00"),
            (24_500, vec![], "2026-11-14T08:05:00+08:00"),
            (500_000, vec![transfer], "2026-11-14T09:00:00+08:00"),
            (9_500, vec![0], "2026-11-13T23:30:00+00:00"),
            (1_000, vec![0], "2026-11-12"),
        ] {
            let mut expense = sample(amount, tags);
            expense.spent_at = at.into();
            write::expenses::create(&mut conn, &expense, fixed_now()).unwrap();
        }
        let summaries = day_summaries(&conn, &query(), &manila()).unwrap();
        assert_eq!(
            summaries,
            vec![
                DaySummary {
                    date: "2026-11-14".into(),
                    spent_minor: 52_900,
                    count: 3,
                    transfer_count: 1,
                    transfer_minor: 500_000,
                    recurring_minor: 0,
                },
                DaySummary {
                    date: "2026-11-12".into(),
                    spent_minor: 1_000,
                    count: 1,
                    transfer_count: 0,
                    transfer_minor: 0,
                    recurring_minor: 0,
                },
            ]
        );
    }

    #[test]
    fn negative_and_zero_stored_amounts_render_signed() {
        let conn = mem();
        for (amount, display) in [
            (-1_i64, "−₱0.01"),
            (0, "₱0.00"),
            (i64::MIN, "−₱92,233,720,368,547,758.08"),
        ] {
            conn.execute(
                "INSERT INTO expenses (amount_minor, notes, spent_at, created_at, updated_at, main_amount_minor)
                 VALUES (?1, '', '2026-07-07', '2026-07-07', '2026-07-07', ?1)",
                [amount],
            )
            .unwrap();
            let record = get(&conn, conn.last_insert_rowid()).unwrap();
            assert_eq!(
                (
                    record.amount_minor.to_string(),
                    record.amount_display.as_str(),
                    record.main_amount_minor.to_string(),
                    record.main_amount_display.as_str(),
                ),
                (amount.to_string(), display, amount.to_string(), display),
                "{amount}"
            );
        }
    }

    #[test]
    fn day_summaries_saturate_a_day_whose_total_passes_u64() {
        let mut conn = mem();
        let transfer = transfer_tag(&conn);
        let largest = i64::MAX as u64;
        for tags in [vec![], vec![], vec![], vec![transfer], vec![transfer], vec![transfer]] {
            create_at(&mut conn, largest, tags, "2026-11-14T12:00:00+08:00");
        }
        let summaries = day_summaries(&conn, &query(), &manila()).unwrap();
        assert_eq!(
            summaries,
            vec![DaySummary {
                date: "2026-11-14".into(),
                spent_minor: u64::MAX,
                count: 3,
                transfer_count: 3,
                transfer_minor: u64::MAX,
                recurring_minor: 0,
            }]
        );
    }

    fn insert_raw(conn: &Connection, spent_at: &str) -> i64 {
        conn.execute(
            "INSERT INTO expenses (amount_minor, notes, spent_at, created_at, updated_at, main_amount_minor)
             VALUES (700, 'raw', ?1, ?1, ?1, 700)",
            [spent_at],
        )
        .unwrap();
        conn.last_insert_rowid()
    }

    const NEEDS_A_DATE: [&str; 8] = [
        "+12026-07-08",
        "+10000-01-01",
        "-0001-01-01",
        "9999-12-31T23:00:00-05:00",
        "0000-01-01T00:00:00+08:00",
        "sometime in November",
        "2026/11/14",
        "",
    ];
    const ZONES: [&str; 4] = [MANILA, NEW_YORK, BERLIN, "Pacific/Kiritimati"];

    fn with_rows_that_need_a_date() -> (Connection, i64, Vec<i64>) {
        let mut conn = mem();
        create_at(&mut conn, 100, vec![0], "2026-11-14T12:00:00+08:00");
        let dated = conn.last_insert_rowid();
        let undated = NEEDS_A_DATE
            .iter()
            .map(|spent_at| {
                let id = insert_raw(&conn, spent_at);
                conn.execute(
                    "INSERT INTO expense_tags (expense_id, tag_id) VALUES (?1, 0)",
                    [id],
                )
                .unwrap();
                id
            })
            .collect();
        (conn, dated, undated)
    }

    #[test]
    fn day_summaries_leave_out_a_row_that_needs_a_date_instead_of_failing() {
        let (conn, _, _) = with_rows_that_need_a_date();
        for id in ZONES {
            let summaries = day_summaries(&conn, &query(), &zone(id)).unwrap();
            assert_eq!(
                summaries
                    .iter()
                    .map(|day| (day.count, day.spent_minor))
                    .collect::<Vec<_>>(),
                [(1, 100)],
                "{id}"
            );
        }
    }

    #[test]
    fn day_summaries_leave_a_row_that_needs_a_date_out_of_the_recurring_history_too() {
        let (conn, _, _) = with_rows_that_need_a_date();
        let mut filter = query();
        filter.from = Some("2026-11-01".into());
        filter.to = Some("2026-11-30".into());

        let summaries = day_summaries(&conn, &filter, &manila()).unwrap();

        assert_eq!(
            summaries
                .iter()
                .map(|day| (day.date.as_str(), day.recurring_minor))
                .collect::<Vec<_>>(),
            [("2026-11-14", 0)]
        );
    }

    #[test]
    fn list_leaves_out_rows_that_need_a_date_in_every_sort_and_zone() {
        let (conn, dated, _) = with_rows_that_need_a_date();
        for sort in [
            Sort::Newest,
            Sort::Oldest,
            Sort::HighestAmount,
            Sort::LowestAmount,
        ] {
            for id in ZONES {
                let page = list(&conn, &ExpenseQuery { sort, ..query() }, &zone(id)).unwrap();
                assert_eq!(
                    (
                        page.total,
                        page.items.iter().map(|item| item.id).collect::<Vec<_>>()
                    ),
                    (1, vec![dated]),
                    "{id}"
                );
            }
        }
        let mut search = query();
        search.search = Some("raw".into());
        assert_eq!(list(&conn, &search, &manila()).unwrap().total, 0);
    }

    #[test]
    fn ids_leave_out_rows_that_need_a_date() {
        let (conn, dated, _) = with_rows_that_need_a_date();
        for id in ZONES {
            assert_eq!(
                ids(&conn, &query(), &zone(id)).unwrap(),
                HashSet::from([dated]),
                "{id}"
            );
        }
    }

    #[test]
    fn dated_and_needing_date_split_every_row_by_its_stored_text() {
        let (conn, dated_id, undated) = with_rows_that_need_a_date();

        assert_eq!(
            dated(&conn, &manila())
                .unwrap()
                .iter()
                .map(|row| row.id)
                .collect::<Vec<_>>(),
            [dated_id]
        );
        let needing = needing_date(&conn, &manila()).unwrap();
        assert_eq!(
            needing.iter().map(|row| row.id).collect::<Vec<_>>(),
            undated
        );
        assert_eq!(
            needing
                .iter()
                .map(|row| row.spent_at.as_str())
                .collect::<Vec<_>>(),
            NEEDS_A_DATE
        );
        assert!(needing
            .iter()
            .all(|row| row.tags.iter().map(|tag| tag.id).eq([0])));
        assert_eq!(all(&conn).unwrap().len(), NEEDS_A_DATE.len() + 1);
    }

    #[test]
    fn every_shape_a_read_can_place_on_a_day_stays_dated() {
        let conn = mem();
        for spent_at in [
            "2026-07-07T04:00:00.000Z",
            "2026-07-07T12:00:00+08:00",
            "2026-07-07",
            "0026-07-07",
            "+2026-07-08",
            "+02026-07-08",
            "-0000-01-01",
            "0000-01-01",
            "9999-12-31",
            "9999-12-31T23:00:00+08:00",
            "2026-07-07 12:00:00+08:00",
            "2026-12-31T23:59:60Z",
            "2026-11-14T23:30:00",
            " 2026-07-07 ",
            "2026-1-4",
            "2026-07-07 notes",
        ] {
            insert_raw(&conn, spent_at);
        }
        assert!(needing_date(&conn, &manila()).unwrap().is_empty());
        assert_eq!(list(&conn, &query(), &manila()).unwrap().total, 16);
        insert_raw(&conn, "0000-01-01T00:00:00Z");
        insert_raw(&conn, "9999-12-31T23:59:59Z");
        let utc = zone("Z");
        assert!(needing_date(&conn, &utc).unwrap().is_empty());
        assert_eq!(list(&conn, &query(), &utc).unwrap().total, 18);
    }

    #[test]
    fn day_summaries_follow_the_query_filters() {
        let mut conn = mem();
        seed_amounts(&mut conn);
        let mut filter = query();
        filter.min_amount_minor = Some(10_000);
        filter.tag_ids = vec![0];
        let summaries = day_summaries(&conn, &filter, &manila()).unwrap();
        assert_eq!(summaries.len(), 1);
        assert_eq!(summaries[0].spent_minor, 30_000);
        assert_eq!(summaries[0].count, 2);
    }

    #[test]
    fn ids_follow_the_query_filters_without_paging() {
        let mut conn = mem();
        seed_amounts(&mut conn);
        let mut filter = query();
        filter.page_size = 1;
        assert_eq!(ids(&conn, &filter, &manila()).unwrap().len(), list(&conn, &filter, &manila()).unwrap().total as usize);
        filter.min_amount_minor = Some(10_000);
        filter.tag_ids = vec![0];
        let page = list(&conn, &ExpenseQuery { page_size: 200, ..filter.clone() }, &manila()).unwrap();
        let expected: HashSet<i64> = page.items.iter().map(|item| item.id).collect();
        assert_eq!(expected.len(), 2);
        assert_eq!(ids(&conn, &filter, &manila()).unwrap(), expected);
    }

    fn create_at(conn: &mut Connection, amount: u64, tags: Vec<i64>, at: &str) {
        let mut expense = sample(amount, tags);
        expense.spent_at = at.into();
        write::expenses::create(conn, &expense, fixed_now()).unwrap();
    }

    #[test]
    fn day_summaries_split_out_recurring_bills_from_the_whole_history() {
        let mut conn = mem();
        for month in ["08", "09", "10"] {
            create_at(&mut conn, 1_500_000, vec![10], &format!("2026-{month}-01T09:00:00+08:00"));
        }
        create_at(&mut conn, 1_480_000, vec![10], "2026-11-02T09:00:00+08:00");
        create_at(&mut conn, 25_000, vec![0], "2026-11-02T12:00:00+08:00");
        create_at(&mut conn, 25_000, vec![0], "2026-11-03T12:00:00+08:00");
        let mut filter = query();
        filter.from = Some("2026-11-01".into());
        let summaries = day_summaries(&conn, &filter, &manila()).unwrap();
        assert_eq!(
            summaries
                .iter()
                .map(|day| (day.date.as_str(), day.spent_minor, day.recurring_minor))
                .collect::<Vec<_>>(),
            vec![("2026-11-03", 25_000, 0), ("2026-11-02", 1_505_000, 1_480_000)]
        );
    }

    #[test]
    fn day_summaries_saturate_a_recurring_total_that_passes_u64() {
        let mut conn = mem();
        let largest = i64::MAX as u64;
        for month in ["08", "09", "10"] {
            create_at(
                &mut conn,
                largest,
                vec![10],
                &format!("2026-{month}-01T09:00:00+08:00"),
            );
        }
        for _ in 0..3 {
            create_at(&mut conn, largest, vec![10], "2026-11-01T09:00:00+08:00");
        }
        let mut filter = query();
        filter.from = Some("2026-11-01".into());
        let summaries = day_summaries(&conn, &filter, &manila()).unwrap();
        assert_eq!(
            summaries,
            vec![DaySummary {
                date: "2026-11-01".into(),
                spent_minor: u64::MAX,
                count: 3,
                transfer_count: 0,
                transfer_minor: 0,
                recurring_minor: u64::MAX,
            }]
        );
    }

    #[test]
    fn day_summaries_never_mark_transfers_as_recurring() {
        let mut conn = mem();
        let transfer = transfer_tag(&conn);
        for month in ["08", "09", "10", "11"] {
            create_at(&mut conn, 200_000, vec![transfer], &format!("2026-{month}-15T09:00:00+08:00"));
        }
        let summaries = day_summaries(&conn, &query(), &manila()).unwrap();
        assert_eq!(summaries[0].date, "2026-11-15");
        assert_eq!(summaries[0].transfer_minor, 200_000);
        assert_eq!(summaries[0].recurring_minor, 0);
        assert_eq!(summaries[0].spent_minor, 0);
    }

    fn on_day(day: &str) -> ExpenseQuery {
        ExpenseQuery { from: Some(day.into()), to: Some(day.into()), ..query() }
    }

    fn amounts_in(conn: &Connection, filter: &ExpenseQuery, id: &str) -> Vec<i64> {
        list(conn, filter, &zone(id)).unwrap().items.iter().map(|expense| expense.main_amount_minor).collect()
    }

    fn day_dates(conn: &Connection, filter: &ExpenseQuery, id: &str) -> Vec<String> {
        day_summaries(conn, filter, &zone(id)).unwrap().into_iter().map(|day| day.date).collect()
    }

    #[test]
    fn the_range_filter_puts_a_utc_row_on_its_device_zone_date() {
        let mut conn = mem();
        create_at(&mut conn, 100, vec![], "2026-11-01T17:30:00Z");

        assert_eq!(amounts_in(&conn, &on_day("2026-11-02"), MANILA), vec![100]);
        assert_eq!(amounts_in(&conn, &on_day("2026-11-01"), MANILA), Vec::<i64>::new());
        assert_eq!(amounts_in(&conn, &on_day("2026-11-01"), NEW_YORK), vec![100]);
        assert_eq!(amounts_in(&conn, &on_day("2026-11-02"), NEW_YORK), Vec::<i64>::new());
        assert_eq!(day_dates(&conn, &on_day("2026-11-02"), MANILA), vec!["2026-11-02"]);
        assert_eq!(ids(&conn, &on_day("2026-11-02"), &manila()).unwrap().len(), 1);
    }

    #[test]
    fn the_range_filter_converts_offset_rows_through_their_instant() {
        let mut conn = mem();
        create_at(&mut conn, 100, vec![], "2026-11-01T00:30:00+08:00");
        create_at(&mut conn, 200, vec![], "2026-10-31T20:30:00-04:00");

        assert_eq!(november(&conn, &manila()), vec![100, 200]);
        assert_eq!(november(&conn, &zone(NEW_YORK)), Vec::<i64>::new());
        assert_eq!(amounts_in(&conn, &on_day("2026-10-31"), NEW_YORK), vec![100, 200]);
    }

    #[test]
    fn the_range_filter_uses_each_instants_own_offset_across_daylight_saving_time() {
        let mut conn = mem();
        create_at(&mut conn, 100, vec![], "2026-03-28T23:30:00Z");
        create_at(&mut conn, 200, vec![], "2026-03-29T22:30:00Z");

        assert_eq!(amounts_in(&conn, &on_day("2026-03-29"), BERLIN), vec![100]);
        assert_eq!(amounts_in(&conn, &on_day("2026-03-30"), BERLIN), vec![200]);
        assert_eq!(day_dates(&conn, &query(), BERLIN), vec!["2026-03-30", "2026-03-29"]);
    }

    #[test]
    fn the_range_filter_keeps_bare_dates_on_their_calendar_date_in_every_zone() {
        let mut conn = mem();
        create_at(&mut conn, 100, vec![], "2026-11-15");

        for id in [MANILA, NEW_YORK, "Pacific/Kiritimati", "Pacific/Pago_Pago"] {
            assert_eq!(amounts_in(&conn, &on_day("2026-11-15"), id), vec![100], "{id}");
            assert_eq!(day_dates(&conn, &on_day("2026-11-15"), id), vec!["2026-11-15"], "{id}");
        }
    }

    #[test]
    fn the_range_filter_leaves_out_an_unreadable_row_instead_of_failing() {
        let mut conn = mem();
        create_at(&mut conn, 100, vec![], "2026-11-15T09:00:00+08:00");
        insert_raw(&conn, "sometime in November");

        assert_eq!(november(&conn, &manila()), vec![100]);
    }

    #[test]
    fn the_weekday_filter_agrees_with_the_range_filter_in_the_device_zone() {
        let mut conn = mem();
        for (amount, at) in [
            (100, "2026-11-01T17:30:00Z"),
            (200, "2026-11-01T03:30:00Z"),
            (300, "2026-10-31T23:30:00-05:00"),
            (400, "2026-11-02"),
            (500, "2026-11-02T23:59:00+08:00"),
            (600, "2026-11-03T04:59:00Z"),
        ] {
            create_at(&mut conn, amount, vec![], at);
        }
        let mut monday = query();
        monday.weekdays = vec![MONDAY];
        let mut sunday = query();
        sunday.weekdays = vec![SUNDAY];
        assert!(amounts_in(&conn, &monday, MANILA).contains(&100));
        assert!(amounts_in(&conn, &sunday, NEW_YORK).contains(&100));

        let window = [
            ("2026-10-29", THURSDAY),
            ("2026-10-30", FRIDAY),
            ("2026-10-31", SATURDAY),
            ("2026-11-01", SUNDAY),
            ("2026-11-02", MONDAY),
            ("2026-11-03", TUESDAY),
            ("2026-11-04", WEDNESDAY),
        ];
        for id in [MANILA, NEW_YORK, BERLIN, "Pacific/Kiritimati"] {
            for (day, weekday) in window {
                let mut by_weekday = query();
                by_weekday.weekdays = vec![weekday];
                assert_eq!(amounts_in(&conn, &by_weekday, id), amounts_in(&conn, &on_day(day), id), "{id} {day}");
            }
        }
    }

    #[test]
    fn a_device_zone_range_pages_and_counts_like_any_other_filter() {
        let mut conn = mem();
        for (amount, at) in [
            (100, "2026-11-01T16:00:00Z"),
            (200, "2026-11-01T17:00:00Z"),
            (300, "2026-11-01T18:00:00Z"),
            (400, "2026-11-01T19:00:00Z"),
            (500, "2026-11-01T20:00:00Z"),
            (600, "2026-11-01T15:00:00Z"),
            (700, "2026-11-02T16:00:00Z"),
        ] {
            create_at(&mut conn, amount, vec![], at);
        }
        let mut filter = on_day("2026-11-02");
        filter.sort = Sort::Newest;
        filter.page_size = 2;
        let mut seen = Vec::new();
        for page in 0..3 {
            filter.page = page;
            let result = list(&conn, &filter, &manila()).unwrap();
            assert_eq!(result.total, 5);
            seen.extend(result.items.iter().map(|expense| expense.amount_minor));
        }
        assert_eq!(seen, vec![500, 400, 300, 200, 100]);
    }

    #[test]
    fn an_offset_less_timestamp_from_an_old_app_keeps_its_wall_date_in_filters_and_days() {
        let conn = mem();
        insert_raw(&conn, "2026-11-14T23:30:00");

        for id in [MANILA, NEW_YORK, "Pacific/Kiritimati"] {
            assert_eq!(amounts_in(&conn, &on_day("2026-11-14"), id), vec![700], "{id}");
            assert_eq!(day_dates(&conn, &query(), id), vec!["2026-11-14"], "{id}");
        }
    }

    #[test]
    fn the_range_filter_leaves_out_a_row_whose_spent_at_is_not_text_instead_of_failing() {
        let mut conn = mem();
        create_at(&mut conn, 100, vec![], "2026-11-15T09:00:00+08:00");
        let blob = insert_raw(&conn, "placeholder");
        conn.execute("UPDATE expenses SET spent_at = X'00FF' WHERE id = ?1", [blob]).unwrap();

        assert_eq!(november(&conn, &manila()), vec![100]);
        let mut monday = query();
        monday.weekdays = vec![MONDAY];
        assert_eq!(list(&conn, &monday, &manila()).unwrap().total, 0);
    }

    #[test]
    fn day_summaries_read_an_instant_at_the_end_of_year_9999() {
        let mut conn = mem();
        create_at(&mut conn, 100, vec![], "2026-11-14T09:00:00+08:00");
        create_at(&mut conn, 200, vec![], "9999-12-31T00:00:00Z");

        assert_eq!(day_dates(&conn, &query(), MANILA), vec!["9999-12-31", "2026-11-14"]);
        assert_eq!(amounts_in(&conn, &on_day("9999-12-31"), MANILA), vec![200]);
    }

    #[test]
    fn every_read_and_the_needing_date_list_agree_on_the_device_zone_year_edges() {
        let mut conn = mem();
        create_at(&mut conn, 100, vec![0], "2026-11-14T12:00:00+08:00");
        let normal = conn.last_insert_rowid();
        let year_zero = insert_raw(&conn, "0000-01-01T00:00:00Z");
        let year_end = insert_raw(&conn, "9999-12-31T23:59:59Z");
        for (id, undated) in [
            ("Z", vec![]),
            ("Asia/Manila", vec![year_zero, year_end]),
            ("Europe/Berlin", vec![year_end]),
            ("Pacific/Kiritimati", vec![year_zero, year_end]),
            (NEW_YORK, vec![year_zero]),
        ] {
            let zone = zone(id);
            let mut expected: Vec<i64> = [normal, year_zero, year_end]
                .into_iter()
                .filter(|row| !undated.contains(row))
                .collect();
            expected.sort_unstable();
            let mut listed: Vec<i64> = list(
                &conn,
                &ExpenseQuery {
                    page_size: 200,
                    ..query()
                },
                &zone,
            )
            .unwrap()
            .items
            .iter()
            .map(|row| row.id)
            .collect();
            listed.sort_unstable();
            assert_eq!(listed, expected, "list in {id}");
            assert_eq!(
                ids(&conn, &query(), &zone).unwrap(),
                expected.iter().copied().collect::<HashSet<_>>(),
                "ids in {id}"
            );
            let counted: u32 = day_summaries(&conn, &query(), &zone)
                .unwrap()
                .iter()
                .map(|day| day.count)
                .sum();
            assert_eq!(counted as usize, expected.len(), "day_summaries in {id}");
            assert!(
                day_summaries(&conn, &query(), &zone)
                    .unwrap()
                    .iter()
                    .all(|day| day.date.len() == 10 && !day.date.starts_with(['+', '-'])),
                "day keys in {id}"
            );
            assert_eq!(
                dated(&conn, &zone)
                    .unwrap()
                    .iter()
                    .map(|row| row.id)
                    .collect::<Vec<_>>()
                    .len(),
                expected.len(),
                "dated in {id}"
            );
            assert_eq!(
                needing_date(&conn, &zone)
                    .unwrap()
                    .iter()
                    .map(|row| row.id)
                    .collect::<Vec<_>>(),
                undated,
                "needing_date in {id}"
            );
        }
    }

    #[test]
    fn a_row_that_needs_a_date_in_the_device_zone_cannot_make_a_bill_recurring() {
        let mut conn = mem();
        for at in [
            "0000-01-01T00:00:00Z",
            "0000-01-31T12:00:00Z",
            "0000-02-29T12:00:00Z",
            "0000-03-31T12:00:00Z",
        ] {
            create_at(&mut conn, 100, vec![0], at);
        }
        let mut march = query();
        march.from = Some("0000-03-01".into());
        march.to = Some("0000-03-31".into());

        let days = day_summaries(&conn, &march, &manila()).unwrap();

        assert_eq!(
            days.iter()
                .map(|day| (day.date.as_str(), day.recurring_minor))
                .collect::<Vec<_>>(),
            [("0000-03-30", 0)]
        );
        assert_eq!(needing_date(&conn, &manila()).unwrap().len(), 1);
    }
}
