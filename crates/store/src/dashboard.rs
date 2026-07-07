//! Dashboard aggregation: totals, averages, projections, and chart series.
//! All date bucketing uses SQLite's `'localtime'` so "today"/"this month" match
//! the device's calendar. Amounts stay integer minor units; the UI renders them.

use rusqlite::Connection;
use serde::Serialize;

use crate::error::RepoError;
use crate::expenses;
use crate::models::{ExpenseQuery, ExpenseRecord, Sort};

#[derive(Debug, Clone, Serialize)]
pub struct TagSpend {
    pub id: i64,
    pub name: String,
    pub color: String,
    pub total_minor: u64,
}

#[derive(Debug, Clone, Serialize)]
pub struct DayAmount {
    pub date: String,
    pub total_minor: u64,
}

#[derive(Debug, Clone, Serialize)]
pub struct DashboardMetrics {
    pub total_today: u64,
    pub total_week: u64,
    pub total_month: u64,
    pub month_to_date: u64,
    pub avg_daily: u64,
    pub avg_transaction: u64,
    pub highest_expense: u64,
    pub expense_count: u64,
    pub burn_rate: u64,      // avg/day over the last 30 days
    pub projected_month: u64, // month-to-date scaled to the full month
    pub projected_week: u64,  // burn rate × 7
    pub top_tags: Vec<TagSpend>,
    pub by_tag: Vec<TagSpend>,
    pub daily_trend: Vec<DayAmount>,
    pub recent: Vec<ExpenseRecord>,
}

pub fn metrics(conn: &Connection) -> Result<DashboardMetrics, RepoError> {
    let total_today = sum_where(conn, "date(spent_at,'localtime') = date('now','localtime')")?;
    let total_week = sum_where(
        conn,
        "date(spent_at,'localtime') >= date('now','localtime','-6 days')",
    )?;
    let total_month = sum_where(
        conn,
        "strftime('%Y-%m',spent_at,'localtime') = strftime('%Y-%m','now','localtime')",
    )?;
    let last_30 = sum_where(
        conn,
        "date(spent_at,'localtime') >= date('now','localtime','-29 days')",
    )?;

    let expense_count = scalar(conn, "SELECT COUNT(*) FROM expenses")?;
    let highest_expense = scalar(conn, "SELECT COALESCE(MAX(amount_minor),0) FROM expenses")?;
    let total_all = sum_where(conn, "1=1")?;
    let avg_transaction = if expense_count > 0 {
        total_all / expense_count
    } else {
        0
    };

    let day_of_month = scalar(conn, "SELECT CAST(strftime('%d','now','localtime') AS INTEGER)")?;
    let days_in_month = scalar(
        conn,
        "SELECT CAST(strftime('%d', date('now','localtime','start of month','+1 month','-1 day')) AS INTEGER)",
    )?;
    let avg_daily = if day_of_month > 0 {
        total_month / day_of_month
    } else {
        0
    };
    let projected_month = if day_of_month > 0 {
        total_month * days_in_month / day_of_month
    } else {
        0
    };
    let burn_rate = last_30 / 30;
    let projected_week = burn_rate * 7;

    let recent = expenses::list_expenses(
        conn,
        &ExpenseQuery {
            search: None,
            tag_ids: vec![],
            from: None,
            to: None,
            sort: Sort::Newest,
            page: 0,
            page_size: 5,
        },
    )?
    .items;

    Ok(DashboardMetrics {
        total_today,
        total_week,
        total_month,
        month_to_date: total_month,
        avg_daily,
        avg_transaction,
        highest_expense,
        expense_count,
        burn_rate,
        projected_month,
        projected_week,
        top_tags: tag_spend(conn, Some(6))?,
        by_tag: tag_spend(conn, None)?,
        daily_trend: daily_trend(conn)?,
        recent,
    })
}

fn scalar(conn: &Connection, sql: &str) -> Result<u64, RepoError> {
    let v: i64 = conn.query_row(sql, [], |r| r.get(0))?;
    Ok(v.max(0) as u64)
}

fn sum_where(conn: &Connection, where_sql: &str) -> Result<u64, RepoError> {
    scalar(
        conn,
        &format!("SELECT COALESCE(SUM(amount_minor),0) FROM expenses WHERE {where_sql}"),
    )
}

fn tag_spend(conn: &Connection, limit: Option<u32>) -> Result<Vec<TagSpend>, RepoError> {
    let lim = limit.map(|l| format!("LIMIT {l}")).unwrap_or_default();
    let sql = format!(
        "SELECT t.id, t.name, t.color, COALESCE(SUM(e.amount_minor),0) AS total
         FROM tags t
         JOIN expense_tags et ON et.tag_id = t.id
         JOIN expenses e ON e.id = et.expense_id
         GROUP BY t.id ORDER BY total DESC, t.name {lim}"
    );
    let mut stmt = conn.prepare(&sql)?;
    let rows = stmt.query_map([], |r| {
        Ok(TagSpend {
            id: r.get(0)?,
            name: r.get(1)?,
            color: r.get(2)?,
            total_minor: r.get::<_, i64>(3)?.max(0) as u64,
        })
    })?;
    Ok(rows.collect::<rusqlite::Result<Vec<_>>>()?)
}

fn daily_trend(conn: &Connection) -> Result<Vec<DayAmount>, RepoError> {
    let mut stmt = conn.prepare(
        "SELECT date(spent_at,'localtime') AS d, SUM(amount_minor) AS total
         FROM expenses
         WHERE date(spent_at,'localtime') >= date('now','localtime','-29 days')
         GROUP BY d ORDER BY d",
    )?;
    let rows = stmt.query_map([], |r| {
        Ok(DayAmount {
            date: r.get(0)?,
            total_minor: r.get::<_, i64>(1)?.max(0) as u64,
        })
    })?;
    Ok(rows.collect::<rusqlite::Result<Vec<_>>>()?)
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::models::NewExpense;

    fn mem() -> Connection {
        let conn = Connection::open_in_memory().unwrap();
        conn.execute_batch("PRAGMA foreign_keys=ON;").unwrap();
        crate::db::migrate(&conn).unwrap();
        conn
    }

    #[test]
    fn aggregates_counts_and_totals() {
        let conn = mem();
        let now = chrono::Local::now().to_rfc3339();
        for (amt, tags) in [(20000u64, vec![0]), (5000, vec![0, 3])] {
            expenses::create_expense(
                &conn,
                &NewExpense {
                    amount_minor: amt,
                    description: "x".into(),
                    merchant: None,
                    notes: String::new(),
                    recurring: false,
                    spent_at: now.clone(),
                    tag_ids: tags,
                },
            )
            .unwrap();
        }
        let m = metrics(&conn).unwrap();
        assert_eq!(m.expense_count, 2);
        assert_eq!(m.highest_expense, 20000);
        assert_eq!(m.total_today, 25000);
        assert_eq!(m.avg_transaction, 12500);
        assert_eq!(m.recent.len(), 2);
        // tag 0 ("Daily Food") appears on both → top of the tag spend
        assert_eq!(m.top_tags.first().map(|t| t.id), Some(0));
        assert_eq!(m.top_tags[0].total_minor, 25000);
    }
}
