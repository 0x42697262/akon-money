//! Tag repository: list / create / edit / delete, plus the join lookups.

use chrono::Utc;
use rusqlite::{params, Connection};

use crate::error::RepoError;
use crate::models::Tag;

pub fn list_tags(conn: &Connection) -> Result<Vec<Tag>, RepoError> {
    let mut stmt = conn.prepare("SELECT id, name, color FROM tags ORDER BY name")?;
    let rows = stmt.query_map([], row_to_tag)?;
    Ok(rows.collect::<rusqlite::Result<Vec<_>>>()?)
}

pub fn create_tag(conn: &Connection, name: &str, color: &str) -> Result<Tag, RepoError> {
    let name = name.trim();
    if name.is_empty() {
        return Err(RepoError::Validation("tag name is required".into()));
    }
    let now = Utc::now().to_rfc3339();
    conn.execute(
        "INSERT INTO tags (name, color, created_at, updated_at) VALUES (?1, ?2, ?3, ?3)",
        params![name, color, now],
    )
    .map_err(|e| duplicate_or(e, "a tag with that name already exists"))?;
    Ok(Tag {
        id: conn.last_insert_rowid(),
        name: name.to_string(),
        color: color.to_string(),
    })
}

pub fn update_tag(conn: &Connection, id: i64, name: &str, color: &str) -> Result<Tag, RepoError> {
    let name = name.trim();
    if name.is_empty() {
        return Err(RepoError::Validation("tag name is required".into()));
    }
    let now = Utc::now().to_rfc3339();
    let n = conn
        .execute(
            "UPDATE tags SET name = ?2, color = ?3, updated_at = ?4 WHERE id = ?1",
            params![id, name, color, now],
        )
        .map_err(|e| duplicate_or(e, "a tag with that name already exists"))?;
    if n == 0 {
        return Err(RepoError::NotFound);
    }
    Ok(Tag {
        id,
        name: name.to_string(),
        color: color.to_string(),
    })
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
        "SELECT t.id, t.name, t.color
         FROM tags t JOIN expense_tags et ON et.tag_id = t.id
         WHERE et.expense_id = ?1 ORDER BY t.name",
    )?;
    let rows = stmt.query_map(params![expense_id], row_to_tag)?;
    Ok(rows.collect::<rusqlite::Result<Vec<_>>>()?)
}

fn row_to_tag(row: &rusqlite::Row) -> rusqlite::Result<Tag> {
    Ok(Tag {
        id: row.get(0)?,
        name: row.get(1)?,
        color: row.get(2)?,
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
    fn lists_seeded_tags() {
        let conn = mem();
        let tags = list_tags(&conn).unwrap();
        assert!(tags.iter().any(|t| t.name == "Daily Food"));
    }

    #[test]
    fn creates_and_deletes_custom_tag() {
        let conn = mem();
        let tag = create_tag(&conn, "  Travel  ", "#FF2D55").unwrap();
        assert_eq!(tag.name, "Travel"); // trimmed
        assert!(tag.id > 101); // above the seed range
        delete_tag(&conn, tag.id).unwrap();
        assert!(matches!(delete_tag(&conn, tag.id), Err(RepoError::NotFound)));
    }

    #[test]
    fn rejects_duplicate_tag_name() {
        let conn = mem();
        create_tag(&conn, "Coffee", "#000000").unwrap();
        assert!(matches!(
            create_tag(&conn, "Coffee", "#111111"),
            Err(RepoError::Validation(_))
        ));
    }
}
