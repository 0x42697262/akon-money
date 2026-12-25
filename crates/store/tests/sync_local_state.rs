//! Phase 5: what the sync facade reads from the local state: whether a join would replace data
//! (§14.3) and how many edits wait in the outbox (sign-out's warning, §8).
#![allow(clippy::unwrap_used, clippy::expect_used)]

mod support;

use store::models::NewExpense;
use store::sync::account::holds_data;
use store::sync::outbox::pending_count;
use support::{mem, now, sign_up, DEVICE_A};

fn expense() -> NewExpense {
    NewExpense { amount_minor: 1250, spent_at: "2026-07-07T12:00:00+08:00".into(), ..Default::default() }
}

#[test]
fn a_fresh_install_with_only_its_seeded_tags_holds_no_data_a_join_would_replace() {
    let conn = mem();
    assert!(!holds_data(&conn).unwrap());
}

#[test]
fn an_expense_or_a_synced_setting_is_data_a_join_would_replace_but_a_device_only_setting_is_not() {
    let mut conn = mem();
    store::write::app_state::put(&mut conn, "akon-money:home-last-page:v1", "2", now()).unwrap();
    assert!(!holds_data(&conn).unwrap());
    store::write::app_state::put(&mut conn, "akon-money:theme:v1", "dark", now()).unwrap();
    assert!(holds_data(&conn).unwrap());

    let mut conn = mem();
    store::write::expenses::create(&mut conn, &expense(), now()).unwrap();
    assert!(holds_data(&conn).unwrap());
}

#[test]
fn the_outbox_count_is_every_captured_edit_not_yet_acknowledged() {
    let mut conn = mem();
    assert_eq!(pending_count(&conn).unwrap(), 0);
    sign_up(&mut conn, DEVICE_A);
    store::write::expenses::create(&mut conn, &expense(), now()).unwrap();
    store::write::expenses::create(&mut conn, &expense(), now()).unwrap();
    assert_eq!(pending_count(&conn).unwrap(), 2);
}

#[test]
fn a_custom_tag_or_a_renamed_or_deleted_seed_tag_is_data_a_join_would_replace() {
    let mut conn = mem();
    let tag = store::models::NewTag {
        id: None,
        name: "Board Games".into(),
        color: "#123456".into(),
        category: "Fun".into(),
        is_transfer: false,
    };
    store::write::tags::create(&mut conn, &tag, now()).unwrap();
    assert!(holds_data(&conn).unwrap(), "a custom tag");

    let conn = mem();
    conn.execute("UPDATE tags SET name = 'Kittens' WHERE id = 4", []).unwrap();
    assert!(holds_data(&conn).unwrap(), "a renamed seed tag");

    let conn = mem();
    conn.execute("DELETE FROM tags WHERE id = 4", []).unwrap();
    assert!(holds_data(&conn).unwrap(), "a deleted seed tag");
}
