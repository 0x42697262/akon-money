#![allow(clippy::unwrap_used, clippy::expect_used)]

mod support;

use std::path::{Path, PathBuf};

use rusqlite::Connection;
use store::error::StoreError;
use store::models::NewExpense;
use support::sim::{hlc_text, logical_state, Device, Server};
use support::{
    assert_register_matches_tables, count, fixture, later, now, outbox, outbox_len, scratch_dir, sign_up, DEVICE_A,
    DEVICE_B,
};
use sync::error::SyncError;

fn copy(dir: &Path, name: &str, target: &str) -> PathBuf {
    let path = dir.join(target);
    std::fs::copy(fixture(name), &path).unwrap();
    path
}

fn signed_in_on_fixture(dir: &Path) -> Connection {
    let path = copy(dir, "synthetic-v8.db", "live.db");
    let mut conn = store::db::open(path.to_str().unwrap(), now()).unwrap();
    sign_up(&mut conn, DEVICE_A);
    conn
}

fn restore(conn: &mut Connection, candidate: &Path) -> Result<(), StoreError> {
    store::write::backup::restore_from_file(conn, candidate.to_str().unwrap(), later(100)).map(drop)
}

fn sync_tables_empty(conn: &Connection) -> bool {
    let mut statement = conn
        .prepare("SELECT name FROM sqlite_master WHERE type = 'table' AND name LIKE 'sync\\_%' ESCAPE '\\'")
        .unwrap();
    let tables: Vec<String> = statement.query_map([], |row| row.get(0)).unwrap().collect::<Result<_, _>>().unwrap();
    tables.iter().all(|table| count(conn, &format!("SELECT COUNT(*) FROM {table}")) == 0)
}

fn kinds(conn: &Connection, before: i64) -> Vec<(String, bool)> {
    outbox(conn)
        .into_iter()
        .skip(before as usize)
        .map(|(_, kind, _, payload)| (kind, payload.contains("\"deleted\":true")))
        .collect()
}

#[test]
fn a_v8_backup_from_a_signed_in_device_restored_while_not_signed_in_brings_no_sync_state() {
    let dir = scratch_dir("restore-unsigned");
    let mut source = signed_in_on_fixture(&dir);
    store::write::expenses::create(
        &mut source,
        &NewExpense { amount_minor: 1, spent_at: "2026-07-07".into(), ..Default::default() },
        now(),
    )
    .unwrap();
    let backup = dir.join("backup.db");
    store::read::backup::snapshot_to_file(&source, backup.to_str().unwrap()).unwrap();
    assert!(!sync_tables_empty(&Connection::open(&backup).unwrap()));

    let live_path = dir.join("other.db");
    let mut live = store::db::open(live_path.to_str().unwrap(), now()).unwrap();
    restore(&mut live, &backup).unwrap();

    assert!(sync_tables_empty(&live), "the candidate's sync tables are dropped before the copy");
    assert_eq!(count(&live, "SELECT COUNT(*) FROM expenses"), count(&source, "SELECT COUNT(*) FROM expenses"));
    drop((live, source));
    std::fs::remove_dir_all(&dir).unwrap();
}

#[test]
fn a_v8_database_and_older_backups_restore_while_not_signed_in() {
    let dir = scratch_dir("restore-versions");
    for name in ["synthetic-v8.db", "synthetic-v7.db", "synthetic-v6.db", "synthetic-v5.db"] {
        let live_path = dir.join(format!("live-{name}"));
        let mut live = store::db::open(live_path.to_str().unwrap(), now()).unwrap();
        let candidate = copy(&dir, name, &format!("candidate-{name}"));
        restore(&mut live, &candidate).unwrap();
        assert_eq!(count(&live, "SELECT COUNT(*) FROM expenses"), 2169, "{name}");
        assert_eq!(count(&live, "SELECT COUNT(*) FROM expenses WHERE uuid IS NULL"), 0, "{name}");
        assert!(sync_tables_empty(&live), "{name}");
    }
    std::fs::remove_dir_all(&dir).unwrap();
}

#[test]
fn a_signed_in_restore_of_unchanged_data_writes_no_ops_and_keeps_the_sync_state() {
    let dir = scratch_dir("restore-unchanged");
    let mut live = signed_in_on_fixture(&dir);
    let register_before = support::sim::register_rows(&live);
    let account_before = store::sync::account::load(&live).unwrap();
    for name in ["synthetic-v7.db", "synthetic-v8.db"] {
        let candidate = copy(&dir, name, &format!("candidate-{name}"));
        restore(&mut live, &candidate).unwrap();
        assert_eq!(outbox_len(&live), 0, "{name}");
    }
    assert_eq!(support::sim::register_rows(&live), register_before);
    assert_eq!(store::sync::account::load(&live).unwrap(), account_before);
    assert_register_matches_tables(&live);
    drop(live);
    std::fs::remove_dir_all(&dir).unwrap();
}

#[test]
fn a_signed_in_restore_writes_the_difference_upserts_first() {
    let dir = scratch_dir("restore-diff");
    let mut live = signed_in_on_fixture(&dir);
    store::write::app_state::put(&mut live, "akon-money:theme-mode:v1", "dark", now()).unwrap();
    let kept_outbox = outbox_len(&live);
    let candidate_path = copy(&dir, "synthetic-v7.db", "candidate.db");
    {
        let candidate = Connection::open(&candidate_path).unwrap();
        candidate
            .execute_batch(
                "UPDATE expenses SET amount_minor = amount_minor + 1, main_amount_minor = main_amount_minor + 1 WHERE id = 10;
                 DELETE FROM expense_tags WHERE expense_id = 11; DELETE FROM expenses WHERE id = 11;
                 INSERT INTO expenses (amount_minor, notes, spent_at, created_at, updated_at, main_amount_minor)
                     VALUES (777, 'added', '2026-07-07', '2026-07-07', '2026-07-07', 777);
                 DELETE FROM expense_tags WHERE tag_id = 102; DELETE FROM tags WHERE id = 102;
                 UPDATE app_state SET value = '0' WHERE key = 'akon-money.showTransactionIds';",
            )
            .unwrap();
    }
    let untagged: i64 = count(&live, "SELECT COUNT(DISTINCT expense_id) FROM expense_tags WHERE tag_id = 102");

    restore(&mut live, &candidate_path).unwrap();

    let ops = kinds(&live, kept_outbox);
    let first_tombstone = ops.iter().position(|(_, dead)| *dead).unwrap();
    assert!(ops[first_tombstone..].iter().all(|(_, dead)| *dead), "upserts before tombstones: {ops:?}");
    let count_of = |kind: &str, dead: bool| ops.iter().filter(|op| op.0 == kind && op.1 == dead).count() as i64;
    assert!(untagged > 0);
    assert_eq!(count_of("expense", false), 2, "a deleted tag needs no expense ops (§7.4)");
    assert_eq!(count_of("expense", true), 1);
    assert_eq!(count_of("tag", true), 1);
    assert_eq!(count_of("setting", false), 1, "showTransactionIds changed");
    assert_eq!(count_of("setting", true), 1, "the theme the candidate lacks");
    assert_eq!(
        count(&live, "SELECT COUNT(*) FROM app_state WHERE key = 'akon-money.showTransactionIds' AND value = '0'"),
        1
    );
    assert_register_matches_tables(&live);
    drop(live);
    std::fs::remove_dir_all(&dir).unwrap();
}

#[test]
fn a_v5_backup_restored_while_signed_in_tombstones_every_synced_setting() {
    let dir = scratch_dir("restore-v5");
    let mut live = signed_in_on_fixture(&dir);
    store::write::app_state::put(&mut live, "akon-money:home-last-page:v1", "2", now()).unwrap();
    let settings = count(&live, "SELECT COUNT(*) FROM app_state WHERE key <> 'akon-money:home-last-page:v1'");
    let candidate = copy(&dir, "synthetic-v5.db", "candidate.db");
    restore(&mut live, &candidate).unwrap();
    let ops = kinds(&live, 0);
    assert_eq!(ops.iter().filter(|op| op.0 == "setting" && op.1).count() as i64, settings);
    assert_eq!(ops.len() as i64, settings);
    assert_eq!(count(&live, "SELECT COUNT(*) FROM app_state"), 0, "a v5 backup has no settings at all");
    drop(live);
    std::fs::remove_dir_all(&dir).unwrap();
}

#[test]
fn device_only_keys_restore_only_locally() {
    let dir = scratch_dir("restore-device-only");
    let mut live = signed_in_on_fixture(&dir);
    let candidate_path = copy(&dir, "synthetic-v7.db", "candidate.db");
    Connection::open(&candidate_path)
        .unwrap()
        .execute("INSERT INTO app_state (key, version, value, updated_at) VALUES ('akon-money:dynamic-color:v1', 1, 'x', 't')", [])
        .unwrap();
    restore(&mut live, &candidate_path).unwrap();
    assert_eq!(count(&live, "SELECT COUNT(*) FROM app_state WHERE key = 'akon-money:dynamic-color:v1'"), 1);
    assert_eq!(outbox_len(&live), 0);
    drop(live);
    std::fs::remove_dir_all(&dir).unwrap();
}

#[test]
fn a_restore_over_a_poisoned_entity_fails_whole_and_a_far_future_winner_still_loses() {
    let dir = scratch_dir("restore-poisoned");
    let mut live = signed_in_on_fixture(&dir);
    let candidate_path = copy(&dir, "synthetic-v7.db", "candidate.db");
    Connection::open(&candidate_path)
        .unwrap()
        .execute("UPDATE expenses SET notes = 'restored' WHERE id = 10", [])
        .unwrap();
    let uuid: String = live.query_row("SELECT uuid FROM expenses WHERE id = 10", [], |row| row.get(0)).unwrap();
    let poison = |conn: &Connection, ms: u64, counter: u16| {
        let hlc = hlc_text(ms, counter, DEVICE_B);
        conn.execute(
            "UPDATE sync_entity SET hlc = ?1, payload = json_set(payload, '$.hlc', ?1) WHERE id = ?2",
            rusqlite::params![hlc, uuid],
        )
        .unwrap();
    };
    poison(&live, sync::constants::HLC_MS_LOCAL_LIMIT - 1, u16::MAX);
    let before = logical_state(&live);
    let refused = restore(&mut live, &candidate_path);
    assert!(matches!(refused, Err(StoreError::Sync(SyncError::ClockPoisoned))), "{refused:?}");
    assert_eq!(logical_state(&live), before);
    assert_eq!(outbox_len(&live), 0);

    poison(&live, sync::constants::HLC_MS_LOCAL_LIMIT / 2, 3);
    restore(&mut live, &candidate_path).unwrap();
    let notes: String = live.query_row("SELECT notes FROM expenses WHERE id = 10", [], |row| row.get(0)).unwrap();
    assert_eq!(notes, "restored");
    let (_, _, _, payload) = outbox(&live).pop().unwrap();
    assert!(payload.contains(&hlc_text(sync::constants::HLC_MS_LOCAL_LIMIT / 2, 4, DEVICE_A)), "{payload}");
    drop(live);
    std::fs::remove_dir_all(&dir).unwrap();
}

#[test]
fn a_signed_in_restore_reaches_every_device() {
    let mut server = Server::default();
    let mut phone = Device::sign_up(&mut server, support::mem(), DEVICE_A, now());
    let mut tablet = Device::join(&server, DEVICE_B, now());
    store::write::expenses::create(
        &mut phone.conn,
        &NewExpense { amount_minor: 5, spent_at: "2026-07-07".into(), ..Default::default() },
        now(),
    )
    .unwrap();
    phone.sync(&mut server, later(1)).unwrap();
    tablet.sync(&mut server, later(2)).unwrap();
    let dir = scratch_dir("restore-reaches");
    let backup = dir.join("backup.db");
    store::read::backup::snapshot_to_file(&phone.conn, backup.to_str().unwrap()).unwrap();
    store::write::expenses::create(
        &mut tablet.conn,
        &NewExpense { amount_minor: 6, spent_at: "2026-07-07".into(), ..Default::default() },
        later(3),
    )
    .unwrap();
    tablet.sync(&mut server, later(3)).unwrap();
    phone.sync(&mut server, later(4)).unwrap();
    restore(&mut phone.conn, &backup).unwrap();
    phone.sync(&mut server, later(200)).unwrap();
    tablet.sync(&mut server, later(201)).unwrap();
    assert_eq!(logical_state(&phone.conn), logical_state(&tablet.conn));
    assert_eq!(count(&tablet.conn, "SELECT COUNT(*) FROM expenses"), 1);
    std::fs::remove_dir_all(&dir).unwrap();
}

fn tag_input(name: &str, id: Option<i64>) -> store::models::NewTag {
    store::models::NewTag {
        id,
        name: name.into(),
        color: "#000000".into(),
        category: "Custom".into(),
        is_transfer: false,
    }
}

fn links_of(conn: &Connection) -> Vec<(String, String)> {
    let mut statement = conn
        .prepare(
            "SELECT e.uuid, t.uuid FROM expense_tags l JOIN expenses e ON e.id = l.expense_id
             JOIN tags t ON t.id = l.tag_id ORDER BY 1, 2",
        )
        .unwrap();
    statement.query_map([], |row| Ok((row.get(0)?, row.get(1)?))).unwrap().collect::<Result<_, _>>().unwrap()
}

fn tag_rows(conn: &Connection) -> Vec<(String, i64, String)> {
    let mut statement = conn.prepare("SELECT uuid, id, name FROM tags ORDER BY uuid").unwrap();
    statement
        .query_map([], |row| Ok((row.get(0)?, row.get(1)?, row.get(2)?)))
        .unwrap()
        .collect::<Result<_, _>>()
        .unwrap()
}

fn backup_of(conn: &Connection, dir: &Path, name: &str) -> PathBuf {
    let path = dir.join(name);
    store::read::backup::snapshot_to_file(conn, path.to_str().unwrap()).unwrap();
    path
}

#[test]
fn a_restore_brings_back_a_tag_whose_name_another_tag_took() {
    let dir = scratch_dir("restore-taken-name");
    let mut live = signed_in_on_fixture(&dir);
    let food = store::write::tags::create(&mut live, &tag_input("ZFood", Some(500)), now()).unwrap();
    let coffee = store::write::tags::create(&mut live, &tag_input("ZCoffee", Some(501)), now()).unwrap();
    let spent = |tag: i64| NewExpense {
        amount_minor: 7,
        spent_at: "2026-07-07".into(),
        tag_ids: vec![tag],
        ..Default::default()
    };
    store::write::expenses::create(&mut live, &spent(food.id), now()).unwrap();
    store::write::expenses::create(&mut live, &spent(coffee.id), now()).unwrap();
    let backup = backup_of(&live, &dir, "backup.db");
    let (tags, links) = (tag_rows(&live), links_of(&live));
    store::write::tags::delete(&mut live, coffee.id, later(1)).unwrap();
    store::write::tags::update(&mut live, food.id, &tag_input("ZCoffee", None), later(2)).unwrap();

    restore(&mut live, &backup).unwrap();

    assert_eq!(tag_rows(&live), tags);
    assert_eq!(links_of(&live), links);
    assert_register_matches_tables(&live);
    drop(live);
    std::fs::remove_dir_all(&dir).unwrap();
}

#[test]
fn a_restore_where_a_uuid_and_a_name_point_at_one_live_tag_succeeds() {
    let dir = scratch_dir("restore-uuid-and-name");
    let mut live = signed_in_on_fixture(&dir);
    let food = store::read::tags::get(&live, 0).unwrap();
    store::write::tags::update(&mut live, 0, &tag_input("Old Food", None), now()).unwrap();
    let fresh = store::write::tags::create(&mut live, &tag_input(&food.name, None), now()).unwrap();
    let backup = backup_of(&live, &dir, "backup.db");
    let tags = tag_rows(&live);
    store::write::tags::delete(&mut live, fresh.id, later(1)).unwrap();
    store::write::tags::update(&mut live, 0, &tag_input(&food.name, None), later(2)).unwrap();

    restore(&mut live, &backup).unwrap();

    assert_eq!(tag_rows(&live), tags);
    assert_register_matches_tables(&live);
    drop(live);
    std::fs::remove_dir_all(&dir).unwrap();
}

#[test]
fn a_signed_in_restore_brings_back_every_expense_link() {
    let dir = scratch_dir("restore-links");
    let mut live = signed_in_on_fixture(&dir);
    let backup = backup_of(&live, &dir, "backup.db");
    let links = links_of(&live);
    let ids: Vec<i64> = {
        let mut statement = live.prepare("SELECT id FROM expenses ORDER BY id LIMIT 20").unwrap();
        statement.query_map([], |row| row.get(0)).unwrap().collect::<Result<_, _>>().unwrap()
    };
    store::write::expenses::retag_many(&mut live, &ids, &[4, 10], &[0, 1, 3], later(1)).unwrap();
    assert_ne!(links_of(&live), links);

    restore(&mut live, &backup).unwrap();

    assert_eq!(links_of(&live), links);
    assert_register_matches_tables(&live);
    drop(live);
    std::fs::remove_dir_all(&dir).unwrap();
}

#[test]
fn a_candidate_without_entity_ids_gets_them_on_restore() {
    let dir = scratch_dir("restore-null-uuids");
    let candidate = copy(&dir, "synthetic-v8.db", "candidate.db");
    Connection::open(&candidate)
        .unwrap()
        .execute_batch("UPDATE expenses SET uuid = NULL; UPDATE tags SET uuid = NULL;")
        .unwrap();
    let live_path = dir.join("live.db");
    let mut live = store::db::open(live_path.to_str().unwrap(), now()).unwrap();
    restore(&mut live, &candidate).unwrap();
    assert_eq!(count(&live, "SELECT COUNT(*) FROM expenses WHERE uuid IS NULL"), 0);
    assert_eq!(count(&live, "SELECT COUNT(*) FROM tags WHERE uuid IS NULL"), 0);
    assert_eq!(count(&live, "SELECT COUNT(DISTINCT uuid) FROM expenses"), 2169);
    drop(live);
    std::fs::remove_dir_all(&dir).unwrap();
}

#[test]
fn a_restore_while_the_identity_is_unknown_takes_the_diff_path() {
    let dir = scratch_dir("restore-unknown-identity");
    let mut live = signed_in_on_fixture(&dir);
    let status = store::sync::identity::check_on_open(&mut live, &store::sync::identity::Identity::Unreadable).unwrap();
    assert_eq!(status, store::sync::identity::IdentityStatus::Unknown);
    let candidate = copy(&dir, "synthetic-v7.db", "candidate.db");
    Connection::open(&candidate).unwrap().execute("UPDATE expenses SET notes = 'restored' WHERE id = 10", []).unwrap();
    let register = count(&live, "SELECT COUNT(*) FROM sync_entity");
    restore(&mut live, &candidate).unwrap();
    assert_eq!(outbox_len(&live), 1, "the difference was captured");
    assert_eq!(count(&live, "SELECT COUNT(*) FROM sync_entity"), register);
    assert_eq!(store::sync::account::load(&live).unwrap().unwrap().device_id, DEVICE_A);
    drop(live);
    std::fs::remove_dir_all(&dir).unwrap();
}

#[test]
fn a_signed_in_restore_works_over_live_tags_with_negative_numbers() {
    let dir = scratch_dir("restore-live-negative");
    let mut live = signed_in_on_fixture(&dir);
    let backup = backup_of(&live, &dir, "backup.db");
    let (tags, links) = (tag_rows(&live), links_of(&live));
    live.execute_batch(
        "PRAGMA defer_foreign_keys = ON;
         BEGIN;
         UPDATE tags SET id = -id WHERE id BETWEEN 1 AND 6;
         UPDATE expense_tags SET tag_id = -tag_id WHERE tag_id BETWEEN 1 AND 6;
         COMMIT;",
    )
    .unwrap();
    assert_eq!(count(&live, "SELECT COUNT(*) FROM tags WHERE id < 0"), 4);

    restore(&mut live, &backup).unwrap();

    assert_eq!(tag_rows(&live), tags);
    assert_eq!(links_of(&live), links);
    drop(live);
    std::fs::remove_dir_all(&dir).unwrap();
}

#[test]
fn a_candidate_with_a_negative_tag_number_is_refused_while_signed_in_and_nothing_changes() {
    let dir = scratch_dir("restore-candidate-negative");
    let mut live = signed_in_on_fixture(&dir);
    let candidate = backup_of(&live, &dir, "backup.db");
    Connection::open(&candidate)
        .unwrap()
        .execute_batch("INSERT INTO tags (id, name, created_at, updated_at) VALUES (-2, 'Minus', 't', 't');")
        .unwrap();
    let before = (logical_state(&live), outbox_len(&live));

    let refused = restore(&mut live, &candidate);

    assert!(matches!(refused, Err(StoreError::Validation(store::error::ErrorCode::TagIdNegative))), "{refused:?}");
    assert_eq!((logical_state(&live), outbox_len(&live)), before);
    drop(live);
    std::fs::remove_dir_all(&dir).unwrap();
}

fn entity_ids_are_canonical_and_unique(conn: &Connection) -> bool {
    ["expenses", "tags"].iter().all(|table| {
        let mut statement = conn.prepare(&format!("SELECT uuid FROM {table}")).unwrap();
        let ids: Vec<Option<String>> =
            statement.query_map([], |row| row.get(0)).unwrap().collect::<Result<_, _>>().unwrap();
        let canonical = ids.iter().all(|id| id.as_deref().and_then(sync::ids::parse_canonical).is_some());
        let distinct: std::collections::BTreeSet<_> = ids.iter().collect();
        canonical && distinct.len() == ids.len()
    })
}

#[test]
fn a_signed_in_restore_normalizes_entity_ids_in_other_text_forms_and_still_matches_by_them() {
    let dir = scratch_dir("restore-uuid-forms");
    let mut live = signed_in_on_fixture(&dir);
    let candidate = backup_of(&live, &dir, "backup.db");
    let (tags, links) = (tag_rows(&live), links_of(&live));
    Connection::open(&candidate)
        .unwrap()
        .execute_batch(
            "UPDATE tags SET uuid = upper(uuid) WHERE id = 0;
             UPDATE tags SET uuid = '{' || uuid || '}' WHERE id = 1;
             UPDATE expenses SET uuid = replace(uuid, '-', '') WHERE id IN (SELECT id FROM expenses LIMIT 3);",
        )
        .unwrap();
    let ops_before = outbox_len(&live);

    restore(&mut live, &candidate).unwrap();

    assert_eq!(tag_rows(&live), tags);
    assert_eq!(links_of(&live), links);
    assert_eq!(outbox_len(&live), ops_before, "matched by entity id, so nothing changed");
    assert!(entity_ids_are_canonical_and_unique(&live));
    drop(live);
    std::fs::remove_dir_all(&dir).unwrap();
}

#[test]
fn a_restore_gives_unreadable_or_colliding_entity_ids_fresh_ones() {
    for signed_in in [false, true] {
        let dir = scratch_dir(if signed_in { "restore-bad-uuids-signed-in" } else { "restore-bad-uuids" });
        let candidate = copy(&dir, "synthetic-v8.db", "candidate.db");
        Connection::open(&candidate)
            .unwrap()
            .execute_batch(
                "UPDATE tags SET uuid = 'not-a-uuid' WHERE id = 0;
                 UPDATE tags SET uuid = X'00ff' WHERE id = 1;
                 UPDATE tags SET uuid = upper((SELECT uuid FROM tags WHERE id = 3)) WHERE id = 2;
                 UPDATE expenses SET uuid = upper((SELECT uuid FROM expenses ORDER BY id DESC LIMIT 1))
                     WHERE id = (SELECT MIN(id) FROM expenses);",
            )
            .unwrap();
        let live_path = dir.join("live.db");
        let mut live = store::db::open(live_path.to_str().unwrap(), now()).unwrap();
        if signed_in {
            sign_up(&mut live, DEVICE_A);
        }

        restore(&mut live, &candidate).unwrap();

        assert!(entity_ids_are_canonical_and_unique(&live), "signed in: {signed_in}");
        assert_eq!(count(&live, "SELECT COUNT(*) FROM expenses"), 2169);
        if signed_in {
            assert_register_matches_tables(&live);
        }
        drop(live);
        std::fs::remove_dir_all(&dir).unwrap();
    }
}
