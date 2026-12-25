#![allow(clippy::unwrap_used, clippy::expect_used)]

//! Behavior of the v8 triggers and indexes on a database migrated by the current `db.rs` (never
//! the committed fixture, whose schema is frozen at generation time).

mod support;

use rusqlite::Connection;
use support::{count, mem, sign_up, DEVICE_A};

fn dirty(conn: &Connection, kind: &str) -> i64 {
    count(conn, &format!("SELECT COUNT(*) FROM sync_dirty WHERE kind = '{kind}'"))
}

fn raw(conn: &Connection, sql: &str) {
    conn.execute_batch(sql).unwrap();
}

fn signed_in() -> Connection {
    let mut conn = mem();
    sign_up(&mut conn, DEVICE_A);
    conn
}

const EXPENSE: &str =
    "INSERT INTO expenses (id, amount_minor, notes, spent_at, created_at, updated_at, main_amount_minor)
    VALUES (900, 5, 'raw', '2026-07-07', 't', 't', 5);";
const RATE: &str = "INSERT INTO exchange_rates (from_code, to_code, rate_date, rate, source, fetched_at)
    VALUES ('USD', 'PHP', '2026-07-07', '56', 'manual', 't');";

#[test]
fn entity_ids_are_unique() {
    let conn = mem();
    raw(&conn, "INSERT INTO expenses (amount_minor, spent_at, created_at, updated_at, uuid) VALUES (1, 'd', 't', 't', 'same');");
    let duplicate = conn.execute(
        "INSERT INTO expenses (amount_minor, spent_at, created_at, updated_at, uuid) VALUES (2, 'd', 't', 't', 'same')",
        [],
    );
    assert!(duplicate.is_err(), "expenses.uuid is unique");
    raw(&conn, "INSERT INTO tags (id, name, created_at, updated_at, uuid) VALUES (900, 'A', 't', 't', 'tag');");
    let duplicate = conn
        .execute("INSERT INTO tags (id, name, created_at, updated_at, uuid) VALUES (901, 'B', 't', 't', 'tag')", []);
    assert!(duplicate.is_err(), "tags.uuid is unique");
}

#[test]
fn nothing_is_recorded_before_sign_up() {
    let conn = mem();
    raw(&conn, EXPENSE);
    raw(&conn, "INSERT INTO expenses (amount_minor, spent_at, created_at, updated_at, uuid) VALUES (1, 'd', 't', 't', 'given');");
    raw(&conn, "INSERT INTO expense_tags (expense_id, tag_id) VALUES (900, 0);");
    raw(&conn, "UPDATE tags SET color = '#000000' WHERE id = 0;");
    raw(&conn, "INSERT INTO app_state (key, version, value, updated_at) VALUES ('k', 1, 'v', 't');");
    raw(&conn, RATE);
    assert_eq!(count(&conn, "SELECT COUNT(*) FROM sync_dirty"), 0);
}

#[test]
fn every_change_of_a_synced_row_is_recorded_once_while_signed_in() {
    let conn = signed_in();
    raw(&conn, EXPENSE);
    assert_eq!(dirty(&conn, "expense"), 1);
    raw(&conn, "DELETE FROM sync_dirty; INSERT INTO expense_tags (expense_id, tag_id) VALUES (900, 0);");
    assert_eq!(dirty(&conn, "expense"), 1, "link insert");
    raw(&conn, "DELETE FROM sync_dirty; UPDATE expense_tags SET tag_id = 1 WHERE expense_id = 900;");
    assert_eq!(dirty(&conn, "expense"), 1, "link update");
    raw(&conn, "DELETE FROM sync_dirty; DELETE FROM expense_tags WHERE expense_id = 900;");
    assert_eq!(dirty(&conn, "expense"), 1, "link delete");
    raw(&conn, "DELETE FROM sync_dirty; UPDATE expenses SET notes = 'x' WHERE id = 900;");
    assert_eq!(dirty(&conn, "expense"), 1, "expense update");
    raw(&conn, "DELETE FROM sync_dirty; DELETE FROM expenses WHERE id = 900;");
    assert_eq!(dirty(&conn, "expense"), 1, "expense delete");

    raw(
        &conn,
        "DELETE FROM sync_dirty; INSERT INTO tags (id, name, created_at, updated_at) VALUES (900, 'Raw', 't', 't');",
    );
    assert_eq!(dirty(&conn, "tag"), 1, "tag insert");
    raw(&conn, "DELETE FROM sync_dirty; UPDATE tags SET name = 'Raw2' WHERE id = 900;");
    assert_eq!(dirty(&conn, "tag"), 1, "tag update");
    raw(&conn, "DELETE FROM sync_dirty; DELETE FROM tags WHERE id = 900;");
    assert_eq!(dirty(&conn, "tag"), 1, "tag delete");

    raw(
        &conn,
        "DELETE FROM sync_dirty; INSERT INTO app_state (key, version, value, updated_at) VALUES ('k', 1, 'v', 't');",
    );
    assert_eq!(dirty(&conn, "setting"), 1, "setting insert");
    raw(&conn, "DELETE FROM sync_dirty; UPDATE app_state SET value = 'w' WHERE key = 'k';");
    assert_eq!(dirty(&conn, "setting"), 1, "setting update");
    raw(&conn, "DELETE FROM sync_dirty; DELETE FROM app_state WHERE key = 'k';");
    assert_eq!(dirty(&conn, "setting"), 1, "setting delete");

    raw(&conn, "DELETE FROM sync_dirty;");
    raw(&conn, RATE);
    assert_eq!(dirty(&conn, "rate"), 1, "rate insert");
    raw(&conn, "DELETE FROM sync_dirty; UPDATE exchange_rates SET rate = '57';");
    assert_eq!(dirty(&conn, "rate"), 1, "rate update");
    raw(&conn, "DELETE FROM sync_dirty; DELETE FROM exchange_rates;");
    assert_eq!(dirty(&conn, "rate"), 1, "rate delete");
}

#[test]
fn a_row_touched_twice_in_one_write_is_recorded_once_without_an_error() {
    let conn = signed_in();
    raw(&conn, RATE);
    raw(&conn, "DELETE FROM exchange_rates;");
    raw(&conn, RATE);
    raw(&conn, &RATE.replace(");", ") ON CONFLICT(from_code, to_code, rate_date) DO UPDATE SET rate = '58';"));
    assert_eq!(dirty(&conn, "rate"), 1);
    let same_uuid = EXPENSE.replace("main_amount_minor)", "main_amount_minor, uuid)").replace("5);", "5, 'fixed');");
    raw(&conn, &same_uuid);
    raw(&conn, "DELETE FROM expenses WHERE id = 900;");
    raw(&conn, &same_uuid);
    raw(
        &conn,
        "INSERT INTO app_state (key, version, value, updated_at) VALUES ('k', 1, 'v', 't');
         INSERT INTO app_state (key, version, value, updated_at) VALUES ('k', 1, 'w', 't')
         ON CONFLICT(key) DO UPDATE SET value = excluded.value;",
    );
    assert_eq!((dirty(&conn, "expense"), dirty(&conn, "setting")), (1, 1));
}

#[test]
fn a_deleted_setting_is_captured_as_a_tombstone() {
    let mut conn = signed_in();
    store::write::app_state::put(&mut conn, "akon-money:theme-mode:v1", "dark", support::now()).unwrap();
    raw(&conn, "DELETE FROM app_state WHERE key = 'akon-money:theme-mode:v1';");
    store::write::app_state::put(&mut conn, "akon-money:week-start:v1", "monday", support::later(1)).unwrap();
    let tombstones =
        count(&conn, "SELECT COUNT(*) FROM sync_outbox WHERE kind = 'setting' AND payload LIKE '%\"deleted\":true%'");
    assert_eq!(tombstones, 1);
}
