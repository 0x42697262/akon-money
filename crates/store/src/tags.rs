//! Tag repository: list / create / edit / delete, plus category + most-used lookups.

use chrono::Utc;
use rusqlite::{params, Connection, OptionalExtension};

use crate::error::RepoError;
use crate::models::Tag;

pub fn list_tags(conn: &Connection) -> Result<Vec<Tag>, RepoError> {
    let mut stmt = conn.prepare("SELECT id, name, color, category FROM tags ORDER BY name")?;
    let rows = stmt.query_map([], row_to_tag)?;
    Ok(rows.collect::<rusqlite::Result<Vec<_>>>()?)
}

pub fn create_tag(
    conn: &Connection,
    name: &str,
    color: &str,
    category: &str,
) -> Result<Tag, RepoError> {
    let name = name.trim();
    if name.is_empty() {
        return Err(RepoError::Validation("tag name is required".into()));
    }
    let category = normalize_category(category);
    let now = Utc::now().to_rfc3339();
    conn.execute(
        "INSERT INTO tags (name, color, category, created_at, updated_at)
         VALUES (?1, ?2, ?3, ?4, ?4)",
        params![name, color, category, now],
    )
    .map_err(|e| duplicate_or(e, "a tag with that name already exists"))?;
    get_by_id(conn, conn.last_insert_rowid())
}

pub fn update_tag(
    conn: &Connection,
    id: i64,
    name: &str,
    color: &str,
    category: &str,
) -> Result<Tag, RepoError> {
    let name = name.trim();
    if name.is_empty() {
        return Err(RepoError::Validation("tag name is required".into()));
    }
    let category = normalize_category(category);
    let now = Utc::now().to_rfc3339();
    let n = conn
        .execute(
            "UPDATE tags SET name = ?2, color = ?3, category = ?4, updated_at = ?5 WHERE id = ?1",
            params![id, name, color, category, now],
        )
        .map_err(|e| duplicate_or(e, "a tag with that name already exists"))?;
    if n == 0 {
        return Err(RepoError::NotFound);
    }
    get_by_id(conn, id)
}

/// Blank category falls back to "Custom" so a tag is never left ungrouped.
fn normalize_category(category: &str) -> String {
    let c = category.trim();
    if c.is_empty() {
        "Custom".to_string()
    } else {
        c.to_string()
    }
}

pub fn delete_tag(conn: &Connection, id: i64) -> Result<(), RepoError> {
    // expense_tags rows cascade via the FK.
    let n = conn.execute("DELETE FROM tags WHERE id = ?1", params![id])?;
    if n == 0 {
        return Err(RepoError::NotFound);
    }
    Ok(())
}

/// The tags attached to one expense.
pub fn tags_for_expense(conn: &Connection, expense_id: i64) -> Result<Vec<Tag>, RepoError> {
    let mut stmt = conn.prepare(
        "SELECT t.id, t.name, t.color, t.category
         FROM tags t JOIN expense_tags et ON et.tag_id = t.id
         WHERE et.expense_id = ?1 ORDER BY et.rowid",
    )?;
    let rows = stmt.query_map(params![expense_id], row_to_tag)?;
    Ok(rows.collect::<rusqlite::Result<Vec<_>>>()?)
}

/// Tags ordered by how often they appear on expenses (most-used first).
pub fn most_used(conn: &Connection, limit: u32) -> Result<Vec<Tag>, RepoError> {
    let mut stmt = conn.prepare(
        "SELECT t.id, t.name, t.color, t.category, COUNT(et.expense_id) AS uses
         FROM tags t JOIN expense_tags et ON et.tag_id = t.id
         GROUP BY t.id ORDER BY uses DESC, t.name LIMIT ?1",
    )?;
    let rows = stmt.query_map(params![limit], row_to_tag)?;
    Ok(rows.collect::<rusqlite::Result<Vec<_>>>()?)
}

fn get_by_id(conn: &Connection, id: i64) -> Result<Tag, RepoError> {
    conn.query_row(
        "SELECT id, name, color, category FROM tags WHERE id = ?1",
        params![id],
        row_to_tag,
    )
    .optional()?
    .ok_or(RepoError::NotFound)
}

fn row_to_tag(row: &rusqlite::Row) -> rusqlite::Result<Tag> {
    Ok(Tag {
        id: row.get(0)?,
        name: row.get(1)?,
        color: row.get(2)?,
        category: row.get(3)?,
    })
}

/// Map a UNIQUE-constraint violation to a friendly validation error.
fn duplicate_or(e: rusqlite::Error, msg: &str) -> RepoError {
    if let rusqlite::Error::SqliteFailure(err, _) = &e {
        if err.code == rusqlite::ErrorCode::ConstraintViolation {
            return RepoError::Validation(msg.to_string());
        }
    }
    RepoError::Db(e)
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

    #[test]
    fn lists_seeded_tags_with_categories() {
        let conn = mem();
        let tags = list_tags(&conn).unwrap();
        let food = tags.iter().find(|t| t.name == "Daily Food").unwrap();
        assert_eq!(food.category, "Food");
    }

    #[test]
    fn creates_tag_with_chosen_category_and_edits_it() {
        let conn = mem();
        let tag = create_tag(&conn, "  Travel  ", "#FF2D55", "Shopping").unwrap();
        assert_eq!(tag.name, "Travel"); // trimmed
        assert_eq!(tag.category, "Shopping");
        assert!(tag.id > 101);

        // editing can move the tag to another category / recolor it
        let edited = update_tag(&conn, tag.id, "Travel", "#000000", "Food").unwrap();
        assert_eq!(edited.category, "Food");
        assert_eq!(edited.color, "#000000");

        delete_tag(&conn, tag.id).unwrap();
        assert!(matches!(delete_tag(&conn, tag.id), Err(RepoError::NotFound)));
    }

    #[test]
    fn blank_category_falls_back_to_custom() {
        let conn = mem();
        let tag = create_tag(&conn, "Loose", "#000000", "  ").unwrap();
        assert_eq!(tag.category, "Custom");
    }

    #[test]
    fn rejects_duplicate_tag_name() {
        let conn = mem();
        create_tag(&conn, "Coffee", "#000000", "Custom").unwrap();
        assert!(matches!(
            create_tag(&conn, "Coffee", "#111111", "Custom"),
            Err(RepoError::Validation(_))
        ));
    }

    #[test]
    fn most_used_orders_by_frequency() {
        let conn = mem();
        let mk = |tag_ids: Vec<i64>| crate::models::NewExpense {
            amount_minor: 100,
            description: "x".into(),
            notes: String::new(),
            spent_at: "2026-07-07T12:00:00+08:00".into(),
            tag_ids,
        };
        crate::expenses::create_expense(&conn, &mk(vec![0, 1])).unwrap();
        crate::expenses::create_expense(&conn, &mk(vec![0])).unwrap();
        let top = most_used(&conn, 5).unwrap();
        assert_eq!(top.first().unwrap().id, 0); // tag 0 used twice
    }
}
