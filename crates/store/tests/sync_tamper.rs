#![allow(clippy::unwrap_used, clippy::expect_used)]

mod support;

use rusqlite::Connection;
use store::error::StoreError;
use store::models::NewExpense;
use store::sync::apply::IncomingOp;
use support::sim::{logical_state, register_rows, zone, Device, Server, Stored, SyncFailure};
use support::{later, mem, now, ACCOUNT, DEVICE_A, DEVICE_B};
use sync::envelope::{OpHeader, PlaintextTestSealer, Sealer};
use sync::error::{SyncError, TamperCheck};
use sync::Uuid;

const OTHER_ACCOUNT: Uuid = Uuid::from_u128(0x7777_0000_0000_4000_8000_0000_0000_0001);
const TABLET_AGAIN: Uuid = Uuid::from_u128(0x0000_0000_0000_4000_8000_0000_0000_001b);

fn expense(amount_minor: u64) -> NewExpense {
    NewExpense { amount_minor, spent_at: "2026-07-07T12:00:00+08:00".into(), ..Default::default() }
}

/// A phone that wrote three expenses (device_seq 1..3, server seq 1..3) and a tablet that has
/// pulled nothing yet.
fn setup() -> (Server, Device, Device) {
    let mut server = Server::default();
    let mut phone = Device::sign_up(&mut server, mem(), DEVICE_A, now());
    let tablet = Device::join(&server, DEVICE_B, now());
    for amount in [100, 200, 300] {
        store::write::expenses::create(&mut phone.conn, &expense(amount), later(1)).unwrap();
    }
    phone.sync(&mut server, later(1)).unwrap();
    assert_eq!(server.log.len(), 3);
    (server, phone, tablet)
}

type RegisterRow = (String, String, String, i64, String);

fn snapshot_of(conn: &Connection) -> (Vec<String>, Vec<RegisterRow>, u64) {
    let pulled = store::sync::account::load(conn).unwrap().unwrap().pulled_seq;
    (logical_state(conn), register_rows(conn), pulled)
}

fn reseal(op: &Stored, change: impl FnOnce(&mut OpHeader)) -> Stored {
    let (mut header, body) = PlaintextTestSealer.open(&op.envelope).unwrap();
    change(&mut header);
    Stored { envelope: PlaintextTestSealer.seal(&header, &body).unwrap(), ..op.clone() }
}

fn renumbered(ops: Vec<Stored>) -> Vec<Stored> {
    ops.into_iter().enumerate().map(|(index, op)| Stored { seq: index as u64 + 1, ..op }).collect()
}

fn refused(tablet: &mut Device, ops: &[Stored]) -> SyncError {
    let before = snapshot_of(&tablet.conn);
    let failure = tablet.apply(ops, true, later(2)).unwrap_err();
    assert_eq!(snapshot_of(&tablet.conn), before, "a refused page changes nothing");
    match failure {
        SyncFailure::Store(StoreError::Sync(error)) => error,
        other => panic!("{other:?}"),
    }
}

fn tamper(check: TamperCheck) -> SyncError {
    SyncError::TamperSuspected { check }
}

#[test]
fn a_dropped_op_is_a_seq_gap() {
    let (server, _, mut tablet) = setup();
    let ops = vec![server.log[0].clone(), server.log[2].clone()];
    assert_eq!(refused(&mut tablet, &ops), tamper(TamperCheck::SeqGap));
}

#[test]
fn a_dropped_and_renumbered_device_op_fails_the_device_seq_check() {
    let (server, _, mut tablet) = setup();
    let ops = renumbered(vec![server.log[0].clone(), server.log[2].clone()]);
    assert_eq!(refused(&mut tablet, &ops), tamper(TamperCheck::DeviceSeq));
}

#[test]
fn two_reordered_device_ops_fail_the_device_seq_check() {
    let (server, _, mut tablet) = setup();
    let ops = renumbered(vec![server.log[1].clone(), server.log[0].clone(), server.log[2].clone()]);
    assert_eq!(refused(&mut tablet, &ops), tamper(TamperCheck::DeviceSeq));
}

#[test]
fn an_old_op_replayed_under_a_new_seq_fails_the_device_seq_check() {
    let (server, _, mut tablet) = setup();
    tablet.apply(&server.log, true, later(2)).unwrap();
    let replay = Stored { seq: 4, ..server.log[0].clone() };
    assert_eq!(refused(&mut tablet, &[replay]), tamper(TamperCheck::DeviceSeq));
}

#[test]
fn an_op_of_another_account_fails_the_header_check() {
    let (server, _, mut tablet) = setup();
    let moved = reseal(&server.log[0], |header| header.account_id = OTHER_ACCOUNT);
    assert_eq!(refused(&mut tablet, &[moved]), tamper(TamperCheck::Header));
}

#[test]
fn an_older_epoch_is_a_rollback_and_a_newer_one_re_joins_without_reading_the_body() {
    let (server, _, mut tablet) = setup();
    let older = reseal(&server.log[0], |header| header.key_epoch = 0);
    assert_eq!(refused(&mut tablet, &[older]), tamper(TamperCheck::Rollback));
    let (header, _) = PlaintextTestSealer.open(&server.log[0].envelope).unwrap();
    let newer = OpHeader { key_epoch: 2, ..header };
    let garbage =
        Stored { envelope: PlaintextTestSealer.seal(&newer, b"not a padded body").unwrap(), ..server.log[0].clone() };
    assert_eq!(refused(&mut tablet, &[garbage]), SyncError::KeyEpochChanged);
    assert_eq!(support::count(&tablet.conn, "SELECT COUNT(*) FROM sync_rejected"), 0);
}

fn incoming(ops: &[Stored]) -> Vec<IncomingOp> {
    ops.iter()
        .map(|op| {
            let (header, padded_body) = PlaintextTestSealer.open(&op.envelope).unwrap();
            IncomingOp { seq: op.seq, header, padded_body }
        })
        .collect()
}

/// A tablet that went offline and must re-join from the sign-up snapshot plus the phone's tail.
fn staged() -> (Server, Device) {
    let (server, _, tablet) = setup();
    let mut tablet = tablet;
    store::sync::rejoin::begin(&mut tablet.conn, ACCOUNT, TABLET_AGAIN).unwrap();
    let (snapshot_id, snapshot) = server.snapshot.clone().unwrap();
    store::sync::rejoin::stage_snapshot(&mut tablet.conn, &snapshot, &snapshot_id).unwrap();
    (server, tablet)
}

fn stage_refused(tablet: &mut Device, ops: &[Stored]) -> SyncError {
    let stage = |conn: &Connection| {
        (
            support::count(conn, "SELECT COUNT(*) FROM sync_rejoin_stage"),
            store::sync::rejoin::staged_seq(conn).unwrap(),
            support::count(conn, "SELECT COUNT(*) FROM sync_rejoin_stage_device_seq"),
        )
    };
    let before = (stage(&tablet.conn), snapshot_of(&tablet.conn));
    let failure = store::sync::rejoin::stage_ops(&mut tablet.conn, &incoming(ops)).unwrap_err();
    assert_eq!((stage(&tablet.conn), snapshot_of(&tablet.conn)), before, "a refused stage page changes nothing");
    match failure {
        StoreError::Sync(error) => error,
        other => panic!("{other:?}"),
    }
}

#[test]
fn the_re_join_download_runs_the_seq_gap_header_and_device_seq_checks() {
    let (server, mut tablet) = staged();
    assert_eq!(
        stage_refused(&mut tablet, &[server.log[0].clone(), server.log[2].clone()]),
        tamper(TamperCheck::SeqGap)
    );
    let moved = reseal(&server.log[0], |header| header.account_id = OTHER_ACCOUNT);
    assert_eq!(stage_refused(&mut tablet, &[moved]), tamper(TamperCheck::Header));
    let skipped = renumbered(vec![server.log[1].clone()]);
    assert_eq!(stage_refused(&mut tablet, &skipped), tamper(TamperCheck::DeviceSeq));
    store::sync::rejoin::stage_ops(&mut tablet.conn, &incoming(&server.log)).unwrap();
    let replay = Stored { seq: 4, ..server.log[0].clone() };
    assert_eq!(stage_refused(&mut tablet, &[replay]), tamper(TamperCheck::DeviceSeq));
}

#[test]
fn the_re_join_download_reports_an_older_epoch_as_a_rollback() {
    let (server, mut tablet) = staged();
    let older = reseal(&server.log[0], |header| header.key_epoch = 0);
    assert_eq!(stage_refused(&mut tablet, &[older]), tamper(TamperCheck::Rollback));
    let newer = reseal(&server.log[0], |header| header.key_epoch = 2);
    assert_eq!(stage_refused(&mut tablet, &[newer]), SyncError::KeyEpochChanged);
}

#[test]
fn the_re_join_download_checks_ops_under_this_devices_current_id() {
    let (mut server, phone, mut tablet) = setup();
    store::write::expenses::create(&mut tablet.conn, &expense(400), later(3)).unwrap();
    tablet.sync(&mut server, later(3)).unwrap();
    let own = server.log.last().unwrap().clone();
    store::sync::rejoin::begin(&mut tablet.conn, ACCOUNT, TABLET_AGAIN).unwrap();
    let (snapshot_id, snapshot) = server.snapshot.clone().unwrap();
    store::sync::rejoin::stage_snapshot(&mut tablet.conn, &snapshot, &snapshot_id).unwrap();
    store::sync::rejoin::stage_ops(&mut tablet.conn, &incoming(&server.log[..3])).unwrap();
    let forged = reseal(&own, |header| header.op_id = Uuid::from_u128(0xf0));
    assert_eq!(stage_refused(&mut tablet, &[forged]), tamper(TamperCheck::OwnOps));
    store::sync::rejoin::stage_ops(&mut tablet.conn, &incoming(&[own])).unwrap();
    let _ = (phone, zone());
}
