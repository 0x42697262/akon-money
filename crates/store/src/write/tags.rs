//! Tag commands: create / update / delete.
//!
//! One [`NewTag`] payload covers all shapes: create with an auto or explicit
//! id, edit in place, or renumber to a new id (expense links follow).

use chrono::{DateTime, Utc};
use rusqlite::{params, Connection, TransactionBehavior};

use crate::error::{ErrorCode, StoreError};
use crate::models::{NewTag, Tag, DEFAULT_TAG_CATEGORY};
use crate::read;
use crate::write::saved_scenarios;

pub fn create(conn: &mut Connection, new: &NewTag, now: DateTime<Utc>) -> Result<Tag, StoreError> {
    let tx = conn.transaction()?;
    let tag = create_in(&tx, new, now)?;
    crate::sync::capture::flush(&tx, now)?;
    tx.commit()?;
    Ok(tag)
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
            .map_err(|error| duplicate_or(error, ErrorCode::TagIdOrNameTaken))?;
            read::tags::get(conn, id)
        }
        None => {
            conn.execute(
                "INSERT INTO tags (name, color, category, is_transfer, created_at, updated_at)
                 VALUES (?1, ?2, ?3, ?4, ?5, ?5)",
                params![name, new.color, category, new.is_transfer, now],
            )
            .map_err(|error| duplicate_or(error, ErrorCode::TagNameTaken))?;
            read::tags::get(conn, conn.last_insert_rowid())
        }
    }
}

/// Update tag `id`. When `new.id` is `Some(other)`, the tag is renumbered and
/// every expense link is remapped in the same transaction. A new name is also written into the
/// saved what-ifs, which name their tags, in that transaction.
pub fn update(conn: &mut Connection, id: i64, new: &NewTag, now: DateTime<Utc>) -> Result<Tag, StoreError> {
    let (name, category) = validate(new)?;
    let stamp = now.to_rfc3339();
    let new_id = new.id.unwrap_or(id);
    if new_id != id {
        validate_id(new_id)?;
    }
    let tx = conn.transaction_with_behavior(TransactionBehavior::Immediate)?;
    let old_name = read::tags::get(&tx, id)?.name;
    if new_id == id {
        tx.execute(
            "UPDATE tags SET name = ?2, color = ?3, category = ?4, is_transfer = ?5, updated_at = ?6 WHERE id = ?1",
            params![id, name, new.color, category, new.is_transfer, stamp],
        )
        .map_err(|error| duplicate_or(error, ErrorCode::TagNameTaken))?;
    } else {
        tx.execute_batch("PRAGMA defer_foreign_keys = ON;")?;
        tx.execute(
            "UPDATE tags SET id = ?2, name = ?3, color = ?4, category = ?5, is_transfer = ?6, updated_at = ?7 WHERE id = ?1",
            params![id, new_id, name, new.color, category, new.is_transfer, stamp],
        )
        .map_err(|error| duplicate_or(error, ErrorCode::TagIdOrNameTaken))?;
        tx.execute("UPDATE expense_tags SET tag_id = ?2 WHERE tag_id = ?1", params![id, new_id])?;
    }
    saved_scenarios::rename_tag_in(&tx, &old_name, &name, now)?;
    crate::sync::capture::flush(&tx, now)?;
    tx.commit()?;
    read::tags::get(conn, new_id)
}

pub fn delete(conn: &mut Connection, id: i64, now: DateTime<Utc>) -> Result<(), StoreError> {
    let tx = conn.transaction()?;
    let changed = tx.execute("DELETE FROM tags WHERE id = ?1", params![id])?;
    if changed == 0 {
        return Err(StoreError::NotFound);
    }
    crate::sync::capture::flush(&tx, now)?;
    tx.commit()?;
    Ok(())
}

pub fn rename_category(conn: &mut Connection, from: &str, to: &str, now: DateTime<Utc>) -> Result<usize, StoreError> {
    let target = to.trim();
    if target.is_empty() {
        return Err(StoreError::Validation(ErrorCode::CategoryNameRequired));
    }
    let tx = conn.transaction()?;
    let changed = tx.execute(
        "UPDATE tags SET category = ?2, updated_at = ?3 WHERE category = ?1",
        params![from, target, now.to_rfc3339()],
    )?;
    crate::sync::capture::flush(&tx, now)?;
    tx.commit()?;
    Ok(changed)
}

fn validate(new: &NewTag) -> Result<(String, String), StoreError> {
    let name = new.name.trim();
    if name.is_empty() {
        return Err(StoreError::Validation(ErrorCode::TagNameRequired));
    }
    let category = new.category.trim();
    let category = if category.is_empty() { DEFAULT_TAG_CATEGORY } else { category };
    Ok((name.to_string(), category.to_string()))
}

fn validate_id(id: i64) -> Result<(), StoreError> {
    if id < 0 {
        Err(StoreError::Validation(ErrorCode::TagIdNegative))
    } else {
        Ok(())
    }
}

fn duplicate_or(error: rusqlite::Error, code: ErrorCode) -> StoreError {
    let is_constraint = matches!(
        &error,
        rusqlite::Error::SqliteFailure(failure, _) if failure.code == rusqlite::ErrorCode::ConstraintViolation
    );
    if is_constraint {
        StoreError::Validation(code)
    } else {
        StoreError::Db(error)
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::models::NewExpense;
    use crate::read;
    use crate::test_clock::{fixed_now, FIXED_NOW};

    fn mem() -> Connection {
        let conn = Connection::open_in_memory().unwrap();
        conn.execute_batch("PRAGMA foreign_keys=ON;").unwrap();
        crate::db::migrate(&conn, fixed_now()).unwrap();
        conn
    }

    fn stamps(conn: &Connection, id: i64) -> (String, String) {
        conn.query_row("SELECT created_at, updated_at FROM tags WHERE id = ?1", [id], |row| {
            Ok((row.get(0)?, row.get(1)?))
        })
        .unwrap()
    }

    #[test]
    fn tag_writes_stamp_the_clock_they_are_given() {
        let mut conn = mem();
        let edited_at = fixed_now() + chrono::Duration::hours(1);
        let renumbered_at = edited_at + chrono::Duration::hours(1);
        let renamed_at = renumbered_at + chrono::Duration::hours(1);

        let tag = create(&mut conn, &new_tag(None, "Travel", "#FF2D55", "Shopping", false), fixed_now()).unwrap();
        assert_eq!(stamps(&conn, tag.id), (FIXED_NOW.to_string(), FIXED_NOW.to_string()));

        update(&mut conn, tag.id, &new_tag(None, "Travel", "#000000", "Trips", false), edited_at).unwrap();
        assert_eq!(stamps(&conn, tag.id), (FIXED_NOW.to_string(), edited_at.to_rfc3339()));

        update(&mut conn, tag.id, &new_tag(Some(260), "Travel", "#000000", "Trips", false), renumbered_at).unwrap();
        assert_eq!(stamps(&conn, 260), (FIXED_NOW.to_string(), renumbered_at.to_rfc3339()));

        rename_category(&mut conn, "Trips", "Journeys", renamed_at).unwrap();
        assert_eq!(stamps(&conn, 260), (FIXED_NOW.to_string(), renamed_at.to_rfc3339()));
    }

    fn new_tag(id: Option<i64>, name: &str, color: &str, category: &str, is_transfer: bool) -> NewTag {
        NewTag { id, name: name.into(), color: color.into(), category: category.into(), is_transfer }
    }

    #[test]
    fn creates_tag_with_chosen_category_and_edits_it() {
        let mut conn = mem();
        let tag = create(&mut conn, &new_tag(None, "  Travel  ", "#FF2D55", "Shopping", false), fixed_now()).unwrap();
        assert_eq!(tag.name, "Travel");
        assert_eq!(tag.category, "Shopping");
        assert!(!tag.is_transfer);
        assert!(tag.id > 101);

        let edited =
            update(&mut conn, tag.id, &new_tag(None, "Travel", "#000000", "Food", false), fixed_now()).unwrap();
        assert_eq!(edited.category, "Food");
        assert_eq!(edited.color, "#000000");

        delete(&mut conn, tag.id, fixed_now()).unwrap();
        assert!(matches!(delete(&mut conn, tag.id, fixed_now()), Err(StoreError::NotFound)));
    }

    #[test]
    fn creates_tag_with_custom_id() {
        let mut conn = mem();
        let tag = create(&mut conn, &new_tag(Some(250), "Travel", "#FF2D55", "Shopping", false), fixed_now()).unwrap();

        assert_eq!(tag.id, 250);
        assert_eq!(tag.name, "Travel");
        assert!(matches!(
            create(&mut conn, &new_tag(Some(250), "Other", "#000000", "Custom", false), fixed_now()),
            Err(StoreError::Validation(_))
        ));
    }

    #[test]
    fn updates_tag_id_and_keeps_expense_links() {
        let mut conn = mem();
        create(&mut conn, &new_tag(Some(250), "Travel", "#FF2D55", "Shopping", false), fixed_now()).unwrap();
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

        let edited =
            update(&mut conn, 250, &new_tag(Some(251), "Travel", "#000000", "Food", false), fixed_now()).unwrap();
        let expense_tags = read::tags::for_expense(&conn, expense.id).unwrap();

        assert_eq!(edited.id, 251);
        assert_eq!(expense_tags[0].id, 251);
        assert!(matches!(read::tags::get(&conn, 250), Err(StoreError::NotFound)));
    }

    #[test]
    fn update_with_same_explicit_id_edits_in_place() {
        let mut conn = mem();
        let tag = create(&mut conn, &new_tag(Some(250), "Travel", "#FF2D55", "Shopping", false), fixed_now()).unwrap();
        let edited =
            update(&mut conn, tag.id, &new_tag(Some(250), "Travel", "#000000", "Food", true), fixed_now()).unwrap();

        assert_eq!(edited.id, 250);
        assert_eq!(edited.category, "Food");
        assert_eq!(edited.color, "#000000");
        assert!(edited.is_transfer);
    }

    #[test]
    fn blank_category_falls_back_to_custom() {
        let mut conn = mem();
        let tag = create(&mut conn, &new_tag(None, "Loose", "#000000", "  ", false), fixed_now()).unwrap();
        assert_eq!(tag.category, "Custom");
    }

    #[test]
    fn rejects_duplicate_tag_name() {
        let mut conn = mem();
        create(&mut conn, &new_tag(None, "Coffee", "#000000", "Custom", false), fixed_now()).unwrap();
        assert!(matches!(
            create(&mut conn, &new_tag(None, "Coffee", "#111111", "Custom", false), fixed_now()),
            Err(StoreError::Validation(_))
        ));
    }

    const SAVED_KEY: &str = "akon-money:metrics:saved-scenarios:v1";
    const SAVED: &str = concat!(
        r#"[{"name":"Less eating out","rules":[{"category":"Eating Out","type":"multiplier","value":0.5}]},"#,
        r#"{"name":"Old","rules":[{"category":"Eating Out","type":"multiplier","value":0.30000000000000004},"#,
        r#"{"category":"Eating Out","type":"cap-monthly","value":1234.5},"#,
        r#"{"category":"Eating Outside","type":"zero-months","value":2}]}]"#
    );

    fn saved(conn: &Connection) -> String {
        read::app_state::get(conn, SAVED_KEY).unwrap().value
    }

    fn with_saved(value: &str) -> (Connection, i64) {
        let mut conn = mem();
        let id = read::tags::list(&conn).unwrap().into_iter().find(|tag| tag.name == "Eating Out").unwrap().id;
        crate::write::app_state::put(&mut conn, SAVED_KEY, value, fixed_now()).unwrap();
        (conn, id)
    }

    #[test]
    fn a_rename_rewrites_only_the_tag_names_in_the_saved_what_ifs() {
        let (mut conn, id) = with_saved(SAVED);
        update(&mut conn, id, &new_tag(None, "Dining \"out\"", "#000000", "Food", false), fixed_now()).unwrap();
        let expected = SAVED.replace(r#""category":"Eating Out""#, r#""category":"Dining \"out\"""#);
        assert_eq!(saved(&conn), expected);
        assert!(saved(&conn).contains(r#""category":"Eating Outside""#));
    }

    #[test]
    fn a_renumber_with_a_new_name_rewrites_them_too_and_a_same_name_edit_leaves_them() {
        let (mut conn, id) = with_saved(SAVED);
        update(&mut conn, id, &new_tag(None, "Eating Out", "#FFFFFF", "Treats", false), fixed_now()).unwrap();
        assert_eq!(saved(&conn), SAVED);
        update(&mut conn, id, &new_tag(Some(400), "Takeout", "#FFFFFF", "Treats", false), fixed_now()).unwrap();
        assert_eq!(saved(&conn), SAVED.replace(r#""category":"Eating Out""#, r#""category":"Takeout""#));
    }

    #[test]
    fn an_unreadable_value_is_left_as_it_is_and_the_rename_still_lands() {
        let odd = r#"[ {"name":"A","rules":[{"category":"Eating Out","type":"multiplier","value":0.50}]}]"#;
        let (mut conn, id) = with_saved(odd);
        update(&mut conn, id, &new_tag(None, "Takeout", "#000000", "Food", false), fixed_now()).unwrap();
        assert_eq!(saved(&conn), odd);
        assert_eq!(read::tags::get(&conn, id).unwrap().name, "Takeout");
    }

    #[test]
    fn a_failing_rewrite_rolls_the_whole_rename_back_in_place_and_on_a_renumber() {
        let (mut conn, id) = with_saved(SAVED);
        conn.execute_batch(
            "CREATE TRIGGER refuse_saved BEFORE UPDATE ON app_state BEGIN SELECT RAISE(ABORT, 'refused'); END;",
        )
        .unwrap();
        let in_place = update(&mut conn, id, &new_tag(None, "Takeout", "#000000", "Food", false), fixed_now());
        assert!(in_place.is_err());
        assert_eq!(read::tags::get(&conn, id).unwrap().name, "Eating Out");
        let renumbered = update(&mut conn, id, &new_tag(Some(777), "Takeout", "#000000", "Food", false), fixed_now());
        assert!(renumbered.is_err());
        assert!(read::tags::get(&conn, 777).is_err());
        assert_eq!(read::tags::get(&conn, id).unwrap().name, "Eating Out");
        assert_eq!(saved(&conn), SAVED);
    }

    #[test]
    fn a_refused_rename_leaves_the_saved_what_ifs_unchanged() {
        let (mut conn, id) = with_saved(SAVED);
        create(&mut conn, &new_tag(None, "Takeout", "#000000", "Food", false), fixed_now()).unwrap();
        let refused = update(&mut conn, id, &new_tag(None, "Takeout", "#000000", "Food", false), fixed_now());
        assert!(matches!(refused, Err(StoreError::Validation(ErrorCode::TagNameTaken))));
        let renumbered = update(&mut conn, id, &new_tag(Some(900), "Takeout", "#000000", "Food", false), fixed_now());
        assert!(matches!(renumbered, Err(StoreError::Validation(ErrorCode::TagIdOrNameTaken))));
        assert_eq!(saved(&conn), SAVED);
    }

    #[test]
    fn rejects_negative_tag_id() {
        let mut conn = mem();
        assert!(matches!(
            create(&mut conn, &new_tag(Some(-1), "Bad", "#000000", "Custom", false), fixed_now()),
            Err(StoreError::Validation(_))
        ));
    }

    fn categories(conn: &Connection) -> Vec<(String, String)> {
        let mut rows: Vec<(String, String)> =
            read::tags::list(conn).unwrap().into_iter().map(|tag| (tag.name, tag.category)).collect();
        rows.sort();
        rows
    }

    #[test]
    fn rename_category_moves_every_tag_in_it() {
        let mut conn = mem();
        create(&mut conn, &new_tag(None, "Ramen", "#000000", "Noodles", false), fixed_now()).unwrap();
        create(&mut conn, &new_tag(None, "Pho", "#000000", "Noodles", false), fixed_now()).unwrap();
        let food_before = categories(&conn).iter().filter(|(_, category)| category == "Food").count();

        assert_eq!(rename_category(&mut conn, "Noodles", "  Soup ", fixed_now()).unwrap(), 2);

        let after = categories(&conn);
        assert!(after.contains(&("Pho".into(), "Soup".into())));
        assert!(after.contains(&("Ramen".into(), "Soup".into())));
        assert!(!after.iter().any(|(_, category)| category == "Noodles"));
        assert_eq!(after.iter().filter(|(_, category)| category == "Food").count(), food_before);
    }

    #[test]
    fn rename_category_merges_into_an_existing_one_and_rejects_blank_names() {
        let mut conn = mem();
        create(&mut conn, &new_tag(None, "Ramen", "#000000", "Noodles", false), fixed_now()).unwrap();
        assert!(matches!(rename_category(&mut conn, "Noodles", "  ", fixed_now()), Err(StoreError::Validation(_))));
        assert_eq!(rename_category(&mut conn, "Noodles", "Custom", fixed_now()).unwrap(), 1);
        assert!(categories(&conn).contains(&("Ramen".into(), "Custom".into())));
        assert_eq!(rename_category(&mut conn, "Nothing here", "Custom", fixed_now()).unwrap(), 0);
    }

    #[test]
    fn transfer_flag_round_trips_and_seeds_savings() {
        let mut conn = mem();
        let tags = read::tags::list(&conn).unwrap();
        assert!(tags.iter().find(|tag| tag.name == "Savings").unwrap().is_transfer);
        assert!(!tags.iter().find(|tag| tag.name == "Daily Food").unwrap().is_transfer);

        let tag = create(&mut conn, &new_tag(None, "Emergency Fund", "#5856D6", "Banking", true), fixed_now()).unwrap();
        assert!(tag.is_transfer);
        let off = update(&mut conn, tag.id, &new_tag(None, "Emergency Fund", "#5856D6", "Banking", false), fixed_now())
            .unwrap();
        assert!(!off.is_transfer);
    }
}
