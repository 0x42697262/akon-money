//! Tag queries: list / per-expense / most-used / by id.

use std::collections::HashMap;

use rusqlite::{params, params_from_iter, Connection, OptionalExtension};

use crate::error::StoreError;
use crate::models::{Tag, TagUsage};

pub fn list(conn: &Connection) -> Result<Vec<Tag>, StoreError> {
    let mut stmt =
        conn.prepare("SELECT id, name, color, category, is_transfer FROM tags ORDER BY name")?;
    let rows = stmt.query_map([], row_to_tag)?;
    Ok(rows.collect::<rusqlite::Result<Vec<_>>>()?)
}

/// The tags attached to one expense.
pub fn for_expense(conn: &Connection, expense_id: i64) -> Result<Vec<Tag>, StoreError> {
    let mut stmt = conn.prepare(
        "SELECT t.id, t.name, t.color, t.category, t.is_transfer
         FROM tags t JOIN expense_tags et ON et.tag_id = t.id
         WHERE et.expense_id = ?1 ORDER BY et.rowid",
    )?;
    let rows = stmt.query_map(params![expense_id], row_to_tag)?;
    Ok(rows.collect::<rusqlite::Result<Vec<_>>>()?)
}

const LINKED_TAG_SQL: &str = "SELECT t.id, t.name, t.color, t.category, t.is_transfer, et.expense_id
     FROM expense_tags et JOIN tags t ON t.id = et.tag_id";

/// The tags of the given expenses keyed by expense id, each list in link order, in one query.
pub fn for_expenses(conn: &Connection, expense_ids: &[i64]) -> Result<HashMap<i64, Vec<Tag>>, StoreError> {
    if expense_ids.is_empty() {
        return Ok(HashMap::new());
    }
    let placeholders = vec!["?"; expense_ids.len()].join(",");
    let mut stmt =
        conn.prepare(&format!("{LINKED_TAG_SQL} WHERE et.expense_id IN ({placeholders}) ORDER BY et.rowid"))?;
    let rows = stmt.query_map(params_from_iter(expense_ids), linked_tag)?;
    group_by_expense(rows)
}

/// The tags of every expense keyed by expense id, each list in link order, in one query.
pub fn by_expense(conn: &Connection) -> Result<HashMap<i64, Vec<Tag>>, StoreError> {
    let mut stmt = conn.prepare(&format!("{LINKED_TAG_SQL} ORDER BY et.rowid"))?;
    let rows = stmt.query_map([], linked_tag)?;
    group_by_expense(rows)
}

fn linked_tag(row: &rusqlite::Row) -> rusqlite::Result<(i64, Tag)> {
    Ok((row.get(5)?, row_to_tag(row)?))
}

fn group_by_expense(
    rows: impl Iterator<Item = rusqlite::Result<(i64, Tag)>>,
) -> Result<HashMap<i64, Vec<Tag>>, StoreError> {
    let mut grouped: HashMap<i64, Vec<Tag>> = HashMap::new();
    for row in rows {
        let (expense_id, tag) = row?;
        grouped.entry(expense_id).or_default().push(tag);
    }
    Ok(grouped)
}

/// Tags ordered by how often they appear on expenses (most-used first).
pub fn most_used(conn: &Connection, limit: u32) -> Result<Vec<Tag>, StoreError> {
    let mut stmt = conn.prepare(
        "SELECT t.id, t.name, t.color, t.category, t.is_transfer, COUNT(et.expense_id) AS uses
         FROM tags t JOIN expense_tags et ON et.tag_id = t.id
         GROUP BY t.id ORDER BY uses DESC, t.name LIMIT ?1",
    )?;
    let rows = stmt.query_map(params![limit], row_to_tag)?;
    Ok(rows.collect::<rusqlite::Result<Vec<_>>>()?)
}

/// How many expenses carry each tag, for every tag (unused tags count 0).
pub fn usage(conn: &Connection) -> Result<Vec<TagUsage>, StoreError> {
    let mut stmt = conn.prepare(
        "SELECT t.id, COUNT(et.expense_id) FROM tags t LEFT JOIN expense_tags et ON et.tag_id = t.id
         GROUP BY t.id ORDER BY t.id",
    )?;
    let rows = stmt.query_map([], |row| {
        Ok(TagUsage { tag_id: row.get(0)?, uses: row.get::<_, i64>(1)?.max(0) as u64 })
    })?;
    Ok(rows.collect::<rusqlite::Result<Vec<_>>>()?)
}

pub fn get(conn: &Connection, id: i64) -> Result<Tag, StoreError> {
    conn.query_row(
        "SELECT id, name, color, category, is_transfer FROM tags WHERE id = ?1",
        params![id],
        row_to_tag,
    )
    .optional()?
    .ok_or(StoreError::NotFound)
}

fn row_to_tag(row: &rusqlite::Row) -> rusqlite::Result<Tag> {
    Ok(Tag {
        id: row.get(0)?,
        name: row.get(1)?,
        color: row.get(2)?,
        category: row.get(3)?,
        is_transfer: row.get(4)?,
    })
}

#[cfg(test)]
mod tests {
    use crate::test_clock::fixed_now;
    use super::*;
    use crate::models::NewExpense;
    use crate::write;

    fn mem() -> Connection {
        let conn = Connection::open_in_memory().unwrap();
        conn.execute_batch("PRAGMA foreign_keys=ON;").unwrap();
        crate::db::migrate(&conn, fixed_now()).unwrap();
        conn
    }

    #[test]
    fn lists_seeded_tags_with_categories() {
        let conn = mem();
        let tags = list(&conn).unwrap();
        let food = tags.iter().find(|t| t.name == "Daily Food").unwrap();
        assert_eq!(food.category, "Food");
    }

    #[test]
    fn most_used_orders_by_frequency() {
        let mut conn = mem();
        let mk = |tag_ids: Vec<i64>| NewExpense {
            amount_minor: 100,
            notes: String::new(),
            spent_at: "2026-07-07T12:00:00+08:00".into(),
            tag_ids,
            ..Default::default()
        };
        write::expenses::create(&mut conn, &mk(vec![0, 1]), fixed_now()).unwrap();
        write::expenses::create(&mut conn, &mk(vec![0]), fixed_now()).unwrap();
        let top = most_used(&conn, 5).unwrap();
        assert_eq!(top.first().unwrap().id, 0); // tag 0 used twice
    }

    #[test]
    fn usage_counts_every_tag_including_unused_ones() {
        let mut conn = mem();
        let mk = |tag_ids: Vec<i64>| NewExpense {
            amount_minor: 100,
            notes: String::new(),
            spent_at: "2026-07-07T12:00:00+08:00".into(),
            tag_ids,
            ..Default::default()
        };
        write::expenses::create(&mut conn, &mk(vec![0, 3]), fixed_now()).unwrap();
        write::expenses::create(&mut conn, &mk(vec![0]), fixed_now()).unwrap();
        let usage = usage(&conn).unwrap();
        assert_eq!(usage.len(), list(&conn).unwrap().len());
        let uses = |id: i64| usage.iter().find(|u| u.tag_id == id).unwrap().uses;
        assert_eq!((uses(0), uses(3), uses(1)), (2, 1, 0));
    }
}
