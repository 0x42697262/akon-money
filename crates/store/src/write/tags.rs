//! Tag commands: create / update / delete.
//!
//! One [`NewTag`] payload covers all shapes: create with an auto or explicit
//! id, edit in place, or renumber to a new id (expense links follow).

use chrono::{DateTime, Utc};
use rusqlite::{params, Connection, TransactionBehavior};

use crate::error::StoreError;
use crate::models::{NewTag, Tag, DEFAULT_TAG_CATEGORY};
use crate::read;

pub fn create(conn: &mut Connection, new: &NewTag, now: DateTime<Utc>) -> Result<Tag, StoreError> {
    create_in(conn, new, now)
}

/// [`create`] on a borrowed connection, so it can run inside a caller's
/// transaction.
pub fn create_in(conn: &Connection, new: &NewTag, now: DateTime<Utc>) -> Result<Tag, StoreError> {
    let (name, category) = validate(new)?;
    let now = now.to_rfc3339();
    match new.id {
        Some(id) => {
            validate_id(id)?;
            conn.execute(
                "INSERT INTO tags (id, name, color, category, is_transfer, created_at, updated_at)
                 VALUES (?1, ?2, ?3, ?4, ?5, ?6, ?6)",
                params![id, name, new.color, category, new.is_transfer, now],
            )
            .map_err(|e| duplicate_or(e, "a tag with that ID or name already exists"))?;
            read::tags::get(conn, id)
        }
        None => {
            conn.execute(
                "INSERT INTO tags (name, color, category, is_transfer, created_at, updated_at)
                 VALUES (?1, ?2, ?3, ?4, ?5, ?5)",
                params![name, new.color, category, new.is_transfer, now],
            )
            .map_err(|e| duplicate_or(e, "a tag with that name already exists"))?;
            read::tags::get(conn, conn.last_insert_rowid())
        }
    }
}

/// Update tag `id`. When `new.id` is `Some(other)`, the tag is renumbered and
/// every expense link is remapped in the same transaction.
pub fn update(conn: &mut Connection, id: i64, new: &NewTag, now: DateTime<Utc>) -> Result<Tag, StoreError> {
    let (name, category) = validate(new)?;
    let now = now.to_rfc3339();
    let new_id = new.id.unwrap_or(id);

    if new_id == id {
        let n = conn
            .execute(
                "UPDATE tags SET name = ?2, color = ?3, category = ?4, is_transfer = ?5, updated_at = ?6 WHERE id = ?1",
                params![id, name, new.color, category, new.is_transfer, now],
            )
            .map_err(|e| duplicate_or(e, "a tag with that name already exists"))?;
        if n == 0 {
            return Err(StoreError::NotFound);
        }
        return read::tags::get(conn, id);
    }

    validate_id(new_id)?;
    let tx = conn.transaction_with_behavior(TransactionBehavior::Immediate)?;
    // Deferred FKs let the tag id change before its expense links are remapped.
    tx.execute_batch("PRAGMA defer_foreign_keys = ON;")?;
    let n = tx
        .execute(
            "UPDATE tags SET id = ?2, name = ?3, color = ?4, category = ?5, is_transfer = ?6, updated_at = ?7 WHERE id = ?1",
            params![id, new_id, name, new.color, category, new.is_transfer, now],
        )
        .map_err(|e| duplicate_or(e, "a tag with that ID or name already exists"))?;
    if n == 0 {
        return Err(StoreError::NotFound);
    }
    tx.execute(
        "UPDATE expense_tags SET tag_id = ?2 WHERE tag_id = ?1",
        params![id, new_id],
    )?;
    tx.commit()?;
    read::tags::get(conn, new_id)
}

pub fn delete(conn: &mut Connection, id: i64) -> Result<(), StoreError> {
    // expense_tags rows cascade via the FK.
    let n = conn.execute("DELETE FROM tags WHERE id = ?1", params![id])?;
    if n == 0 {
        return Err(StoreError::NotFound);
    }
    Ok(())
}

pub fn rename_category(conn: &mut Connection, from: &str, to: &str, now: DateTime<Utc>) -> Result<usize, StoreError> {
    let target = to.trim();
    if target.is_empty() {
        return Err(StoreError::Validation("category name is required".into()));
    }
    let now = now.to_rfc3339();
    let tx = conn.transaction()?;
    let n = tx.execute(
        "UPDATE tags SET category = ?2, updated_at = ?3 WHERE category = ?1",
        params![from, target, now],
    )?;
    tx.commit()?;
    Ok(n)
}

// ── internals ──────────────────────────────────────────────────────────────

/// Shared input rules: non-empty trimmed name; blank category falls back to
/// "Custom" so a tag is never left ungrouped.
fn validate(new: &NewTag) -> Result<(String, String), StoreError> {
    let name = new.name.trim();
    if name.is_empty() {
        return Err(StoreError::Validation("tag name is required".into()));
    }
    let category = new.category.trim();
    let category = if category.is_empty() { DEFAULT_TAG_CATEGORY } else { category };
    Ok((name.to_string(), category.to_string()))
}

fn validate_id(id: i64) -> Result<(), StoreError> {
    if id < 0 {
        Err(StoreError::Validation(
            "tag ID must be a non-negative integer".into(),
        ))
    } else {
        Ok(())
    }
}

/// Map a UNIQUE-constraint violation to a friendly validation error.
fn duplicate_or(e: rusqlite::Error, msg: &str) -> StoreError {
    if let rusqlite::Error::SqliteFailure(err, _) = &e {
        if err.code == rusqlite::ErrorCode::ConstraintViolation {
            return StoreError::Validation(msg.to_string());
        }
    }
    StoreError::Db(e)
}

#[cfg(test)]
mod tests {
    use crate::test_clock::fixed_now;
    use super::*;
    use crate::models::NewExpense;
    use crate::read;

    fn mem() -> Connection {
        let conn = Connection::open_in_memory().unwrap();
        conn.execute_batch("PRAGMA foreign_keys=ON;").unwrap();
        crate::db::migrate(&conn, fixed_now()).unwrap();
        conn
    }

    fn tag(id: Option<i64>, name: &str, color: &str, category: &str, is_transfer: bool) -> NewTag {
        NewTag {
            id,
            name: name.into(),
            color: color.into(),
            category: category.into(),
            is_transfer,
        }
    }

    #[test]
    fn creates_tag_with_chosen_category_and_edits_it() {
        let mut conn = mem();
        let t = create(&mut conn, &tag(None, "  Travel  ", "#FF2D55", "Shopping", false), fixed_now()).unwrap();
        assert_eq!(t.name, "Travel"); // trimmed
        assert_eq!(t.category, "Shopping");
        assert!(!t.is_transfer);
        assert!(t.id > 101);

        // editing can move the tag to another category / recolor it
        let edited = update(&mut conn, t.id, &tag(None, "Travel", "#000000", "Food", false), fixed_now()).unwrap();
        assert_eq!(edited.category, "Food");
        assert_eq!(edited.color, "#000000");

        delete(&mut conn, t.id).unwrap();
        assert!(matches!(delete(&mut conn, t.id), Err(StoreError::NotFound)));
    }

    #[test]
    fn creates_tag_with_custom_id() {
        let mut conn = mem();
        let t = create(&mut conn, &tag(Some(250), "Travel", "#FF2D55", "Shopping", false), fixed_now()).unwrap();

        assert_eq!(t.id, 250);
        assert_eq!(t.name, "Travel");
        assert!(matches!(
            create(&mut conn, &tag(Some(250), "Other", "#000000", "Custom", false), fixed_now()),
            Err(StoreError::Validation(_))
        ));
    }

    #[test]
    fn updates_tag_id_and_keeps_expense_links() {
        let mut conn = mem();
        create(&mut conn, &tag(Some(250), "Travel", "#FF2D55", "Shopping", false), fixed_now()).unwrap();
        let expense = crate::write::expenses::create(
            &mut conn,
            &NewExpense {
                amount_minor: 100,
                notes: String::new(),
                spent_at: "2026-07-07T12:00:00+08:00".into(),
                tag_ids: vec![250],
                ..Default::default()
            },
            fixed_now(),
        )
        .unwrap();

        let edited = update(&mut conn, 250, &tag(Some(251), "Travel", "#000000", "Food", false), fixed_now()).unwrap();
        let expense_tags = read::tags::for_expense(&conn, expense.id).unwrap();

        assert_eq!(edited.id, 251);
        assert_eq!(expense_tags[0].id, 251);
        assert!(matches!(
            read::tags::get(&conn, 250),
            Err(StoreError::NotFound)
        ));
    }

    #[test]
    fn update_with_same_explicit_id_edits_in_place() {
        let mut conn = mem();
        // The frontend often sends the payload with `id` set to the CURRENT id
        // (e.g. `{ ...tag, category }` spreads) — that must take the in-place
        // path, not the renumber path.
        let t = create(&mut conn, &tag(Some(250), "Travel", "#FF2D55", "Shopping", false), fixed_now()).unwrap();
        let edited = update(&mut conn, t.id, &tag(Some(250), "Travel", "#000000", "Food", true), fixed_now()).unwrap();

        assert_eq!(edited.id, 250);
        assert_eq!(edited.category, "Food");
        assert_eq!(edited.color, "#000000");
        assert!(edited.is_transfer);
    }

    #[test]
    fn blank_category_falls_back_to_custom() {
        let mut conn = mem();
        let t = create(&mut conn, &tag(None, "Loose", "#000000", "  ", false), fixed_now()).unwrap();
        assert_eq!(t.category, "Custom");
    }

    #[test]
    fn rejects_duplicate_tag_name() {
        let mut conn = mem();
        create(&mut conn, &tag(None, "Coffee", "#000000", "Custom", false), fixed_now()).unwrap();
        assert!(matches!(
            create(&mut conn, &tag(None, "Coffee", "#111111", "Custom", false), fixed_now()),
            Err(StoreError::Validation(_))
        ));
    }

    #[test]
    fn rejects_negative_tag_id() {
        let mut conn = mem();
        assert!(matches!(
            create(&mut conn, &tag(Some(-1), "Bad", "#000000", "Custom", false), fixed_now()),
            Err(StoreError::Validation(_))
        ));
    }

    fn categories(conn: &Connection) -> Vec<(String, String)> {
        let mut rows: Vec<(String, String)> =
            read::tags::list(conn).unwrap().into_iter().map(|t| (t.name, t.category)).collect();
        rows.sort();
        rows
    }

    #[test]
    fn rename_category_moves_every_tag_in_it() {
        let mut conn = mem();
        create(&mut conn, &tag(None, "Ramen", "#000000", "Noodles", false), fixed_now()).unwrap();
        create(&mut conn, &tag(None, "Pho", "#000000", "Noodles", false), fixed_now()).unwrap();
        let food_before = categories(&conn).iter().filter(|(_, c)| c == "Food").count();

        assert_eq!(rename_category(&mut conn, "Noodles", "  Soup ", fixed_now()).unwrap(), 2);

        let after = categories(&conn);
        assert!(after.contains(&("Pho".into(), "Soup".into())));
        assert!(after.contains(&("Ramen".into(), "Soup".into())));
        assert!(!after.iter().any(|(_, c)| c == "Noodles"));
        assert_eq!(after.iter().filter(|(_, c)| c == "Food").count(), food_before);
    }

    #[test]
    fn rename_category_merges_into_an_existing_one_and_rejects_blank_names() {
        let mut conn = mem();
        create(&mut conn, &tag(None, "Ramen", "#000000", "Noodles", false), fixed_now()).unwrap();
        assert!(matches!(rename_category(&mut conn, "Noodles", "  ", fixed_now()), Err(StoreError::Validation(_))));
        assert_eq!(rename_category(&mut conn, "Noodles", "Custom", fixed_now()).unwrap(), 1);
        assert!(categories(&conn).contains(&("Ramen".into(), "Custom".into())));
        assert_eq!(rename_category(&mut conn, "Nothing here", "Custom", fixed_now()).unwrap(), 0);
    }

    #[test]
    fn transfer_flag_round_trips_and_seeds_savings() {
        let mut conn = mem();
        // A seeded transfer tag (Savings) is backfilled to is_transfer = 1.
        let tags = read::tags::list(&conn).unwrap();
        assert!(tags.iter().find(|t| t.name == "Savings").unwrap().is_transfer);
        assert!(!tags.iter().find(|t| t.name == "Daily Food").unwrap().is_transfer);

        // Round-trips through create + update.
        let t = create(&mut conn, &tag(None, "Emergency Fund", "#5856D6", "Banking", true), fixed_now()).unwrap();
        assert!(t.is_transfer);
        let off = update(&mut conn, t.id, &tag(None, "Emergency Fund", "#5856D6", "Banking", false), fixed_now()).unwrap();
        assert!(!off.is_transfer);
    }
}
