//! Tag repository: list / create / edit / delete, plus category + most-used lookups.

use chrono::Utc;
use rusqlite::{params, Connection, OptionalExtension};

use crate::error::RepoError;
use crate::models::Tag;

pub fn list_tags(conn: &Connection) -> Result<Vec<Tag>, RepoError> {
    let mut stmt =
        conn.prepare("SELECT id, name, color, category, is_transfer FROM tags ORDER BY name")?;
    let rows = stmt.query_map([], row_to_tag)?;
    Ok(rows.collect::<rusqlite::Result<Vec<_>>>()?)
}

pub fn create_tag(
    conn: &Connection,
    name: &str,
    color: &str,
    category: &str,
    is_transfer: bool,
) -> Result<Tag, RepoError> {
    let name = name.trim();
    if name.is_empty() {
        return Err(RepoError::Validation("tag name is required".into()));
    }
    let category = normalize_category(category);
    let now = Utc::now().to_rfc3339();
    conn.execute(
        "INSERT INTO tags (name, color, category, is_transfer, created_at, updated_at)
         VALUES (?1, ?2, ?3, ?4, ?5, ?5)",
        params![name, color, category, is_transfer, now],
    )
    .map_err(|e| duplicate_or(e, "a tag with that name already exists"))?;
    get_by_id(conn, conn.last_insert_rowid())
}

pub fn create_tag_with_id(
    conn: &Connection,
    id: i64,
    name: &str,
    color: &str,
    category: &str,
    is_transfer: bool,
) -> Result<Tag, RepoError> {
    validate_tag_id(id)?;
    let name = name.trim();
    if name.is_empty() {
        return Err(RepoError::Validation("tag name is required".into()));
    }
    let category = normalize_category(category);
    let now = Utc::now().to_rfc3339();
    conn.execute(
        "INSERT INTO tags (id, name, color, category, is_transfer, created_at, updated_at)
         VALUES (?1, ?2, ?3, ?4, ?5, ?6, ?6)",
        params![id, name, color, category, is_transfer, now],
    )
    .map_err(|e| duplicate_or(e, "a tag with that ID or name already exists"))?;
    get_by_id(conn, id)
}

pub fn update_tag(
    conn: &Connection,
    id: i64,
    name: &str,
    color: &str,
    category: &str,
    is_transfer: bool,
) -> Result<Tag, RepoError> {
    let name = name.trim();
    if name.is_empty() {
        return Err(RepoError::Validation("tag name is required".into()));
    }
    let category = normalize_category(category);
    let now = Utc::now().to_rfc3339();
    let n = conn
        .execute(
            "UPDATE tags SET name = ?2, color = ?3, category = ?4, is_transfer = ?5, updated_at = ?6 WHERE id = ?1",
            params![id, name, color, category, is_transfer, now],
        )
        .map_err(|e| duplicate_or(e, "a tag with that name already exists"))?;
    if n == 0 {
        return Err(RepoError::NotFound);
    }
    get_by_id(conn, id)
}

pub fn update_tag_with_id(
    conn: &Connection,
    id: i64,
    new_id: i64,
    name: &str,
    color: &str,
    category: &str,
    is_transfer: bool,
) -> Result<Tag, RepoError> {
    validate_tag_id(new_id)?;
    if id == new_id {
        return update_tag(conn, id, name, color, category, is_transfer);
    }

    let name = name.trim();
    if name.is_empty() {
        return Err(RepoError::Validation("tag name is required".into()));
    }
    let category = normalize_category(category);
    let now = Utc::now().to_rfc3339();

    conn.execute_batch("BEGIN IMMEDIATE; PRAGMA defer_foreign_keys = ON;")?;
    let result = (|| -> Result<(), RepoError> {
        let n = conn
            .execute(
                "UPDATE tags SET id = ?2, name = ?3, color = ?4, category = ?5, is_transfer = ?6, updated_at = ?7 WHERE id = ?1",
                params![id, new_id, name, color, category, is_transfer, now],
            )
            .map_err(|e| duplicate_or(e, "a tag with that ID or name already exists"))?;
        if n == 0 {
            return Err(RepoError::NotFound);
        }
        conn.execute(
            "UPDATE expense_tags SET tag_id = ?2 WHERE tag_id = ?1",
            params![id, new_id],
        )?;
        Ok(())
    })();

    match result {
        Ok(()) => {
            if let Err(e) = conn.execute_batch("COMMIT") {
                let _ = conn.execute_batch("ROLLBACK");
                return Err(RepoError::Db(e));
            }
            get_by_id(conn, new_id)
        }
        Err(e) => {
            let _ = conn.execute_batch("ROLLBACK");
            Err(e)
        }
    }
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

fn validate_tag_id(id: i64) -> Result<(), RepoError> {
    if id < 0 {
        Err(RepoError::Validation(
            "tag ID must be a non-negative integer".into(),
        ))
    } else {
        Ok(())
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
        "SELECT t.id, t.name, t.color, t.category, t.is_transfer
         FROM tags t JOIN expense_tags et ON et.tag_id = t.id
         WHERE et.expense_id = ?1 ORDER BY et.rowid",
    )?;
    let rows = stmt.query_map(params![expense_id], row_to_tag)?;
    Ok(rows.collect::<rusqlite::Result<Vec<_>>>()?)
}

/// Tags ordered by how often they appear on expenses (most-used first).
pub fn most_used(conn: &Connection, limit: u32) -> Result<Vec<Tag>, RepoError> {
    let mut stmt = conn.prepare(
        "SELECT t.id, t.name, t.color, t.category, t.is_transfer, COUNT(et.expense_id) AS uses
         FROM tags t JOIN expense_tags et ON et.tag_id = t.id
         GROUP BY t.id ORDER BY uses DESC, t.name LIMIT ?1",
    )?;
    let rows = stmt.query_map(params![limit], row_to_tag)?;
    Ok(rows.collect::<rusqlite::Result<Vec<_>>>()?)
}

fn get_by_id(conn: &Connection, id: i64) -> Result<Tag, RepoError> {
    conn.query_row(
        "SELECT id, name, color, category, is_transfer FROM tags WHERE id = ?1",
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
        is_transfer: row.get(4)?,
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
        let tag = create_tag(&conn, "  Travel  ", "#FF2D55", "Shopping", false).unwrap();
        assert_eq!(tag.name, "Travel"); // trimmed
        assert_eq!(tag.category, "Shopping");
        assert!(!tag.is_transfer);
        assert!(tag.id > 101);

        // editing can move the tag to another category / recolor it
        let edited = update_tag(&conn, tag.id, "Travel", "#000000", "Food", false).unwrap();
        assert_eq!(edited.category, "Food");
        assert_eq!(edited.color, "#000000");

        delete_tag(&conn, tag.id).unwrap();
        assert!(matches!(
            delete_tag(&conn, tag.id),
            Err(RepoError::NotFound)
        ));
    }

    #[test]
    fn creates_tag_with_custom_id() {
        let conn = mem();
        let tag = create_tag_with_id(&conn, 250, "Travel", "#FF2D55", "Shopping", false).unwrap();

        assert_eq!(tag.id, 250);
        assert_eq!(tag.name, "Travel");
        assert!(matches!(
            create_tag_with_id(&conn, 250, "Other", "#000000", "Custom", false),
            Err(RepoError::Validation(_))
        ));
    }

    #[test]
    fn updates_tag_id_and_keeps_expense_links() {
        let conn = mem();
        create_tag_with_id(&conn, 250, "Travel", "#FF2D55", "Shopping", false).unwrap();
        let expense = crate::expenses::create_expense(
            &conn,
            &crate::models::NewExpense {
                amount_minor: 100,
                notes: String::new(),
                spent_at: "2026-07-07T12:00:00+08:00".into(),
                tag_ids: vec![250],
            },
        )
        .unwrap();

        let edited = update_tag_with_id(&conn, 250, 251, "Travel", "#000000", "Food", false).unwrap();
        let expense_tags = tags_for_expense(&conn, expense.id).unwrap();

        assert_eq!(edited.id, 251);
        assert_eq!(expense_tags[0].id, 251);
        assert!(matches!(get_by_id(&conn, 250), Err(RepoError::NotFound)));
    }

    #[test]
    fn blank_category_falls_back_to_custom() {
        let conn = mem();
        let tag = create_tag(&conn, "Loose", "#000000", "  ", false).unwrap();
        assert_eq!(tag.category, "Custom");
    }

    #[test]
    fn rejects_duplicate_tag_name() {
        let conn = mem();
        create_tag(&conn, "Coffee", "#000000", "Custom", false).unwrap();
        assert!(matches!(
            create_tag(&conn, "Coffee", "#111111", "Custom", false),
            Err(RepoError::Validation(_))
        ));
    }

    #[test]
    fn transfer_flag_round_trips_and_seeds_savings() {
        let conn = mem();
        // A seeded transfer tag (Savings) is backfilled to is_transfer = 1.
        let tags = list_tags(&conn).unwrap();
        assert!(tags.iter().find(|t| t.name == "Savings").unwrap().is_transfer);
        assert!(!tags.iter().find(|t| t.name == "Daily Food").unwrap().is_transfer);

        // Round-trips through create + update.
        let t = create_tag(&conn, "Emergency Fund", "#5856D6", "Banking", true).unwrap();
        assert!(t.is_transfer);
        let off = update_tag(&conn, t.id, "Emergency Fund", "#5856D6", "Banking", false).unwrap();
        assert!(!off.is_transfer);
    }

    #[test]
    fn most_used_orders_by_frequency() {
        let conn = mem();
        let mk = |tag_ids: Vec<i64>| crate::models::NewExpense {
            amount_minor: 100,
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
