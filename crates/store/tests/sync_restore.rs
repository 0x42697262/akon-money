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
