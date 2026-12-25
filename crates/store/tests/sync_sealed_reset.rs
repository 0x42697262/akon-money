//! Round 2 of phase 3 (gate B H1, M1, M2, L3): the head mark across epochs, an honest server reset
//! that every device continues after, a rollback right after a push, and the sealed join.
#![allow(clippy::unwrap_used, clippy::expect_used, clippy::indexing_slicing)]

mod sealed_support;
mod support;

use sealed_support::{place, Keyring, SealedDevice};
use store::error::StoreError;
use store::models::NewExpense;
use store::sync::apply::{apply_sealed_page, PullContext, SealedOp, SealedPage};
use store::sync::identity::{check_on_open, Identity, IdentityStatus};
use store::sync::identity_file::{commit_flow, IdentityStore};
use support::sim::{logical_state, zone, Server};
use support::{count, later, mem, now, scratch_dir, ACCOUNT, DEVICE_A, DEVICE_B};
use sync::crypto::SecretKey;
use sync::envelope::AeadSealer;
use sync::error::{SyncError, TamperCheck};
use sync::identity::{DeviceToken, IdentityFile, TestKeystoreSealer};
use sync::marks::Marks;
use sync::snapshot_crypto::seal_snapshot;
use sync::Uuid;

const PHONE_AFTER_RESET: Uuid = Uuid::from_u128(0x0000_0000_0000_4000_8000_0000_0000_00a2);
const TABLET_AFTER_RESET: Uuid = Uuid::from_u128(0x0000_0000_0000_4000_8000_0000_0000_00b2);

fn expense(amount_minor: u64) -> NewExpense {
    NewExpense { amount_minor, spent_at: "2026-07-07T12:00:00+08:00".into(), ..Default::default() }
}

fn rollback() -> SyncError {
    SyncError::TamperSuspected { check: TamperCheck::Rollback }
}

fn head_mark(device: &SealedDevice) -> i64 {
    count(&device.conn, "SELECT head_high_water FROM sync_account")
}

/// A phone and a tablet at head 3 of epoch 1, and a copy of the server taken at head 1 (what a
/// point-in-time restore brings back).
fn two_devices_and_a_restore_point() -> (Server, Server, Keyring, SealedDevice, SealedDevice) {
    let mut server = Server::default();
    let mut keyring = Keyring::default();
    let mut phone = SealedDevice::sign_up(&mut server, mem(), DEVICE_A, &mut keyring, now());
    let mut tablet = SealedDevice::join(&server, DEVICE_B, &keyring, now());
    store::write::expenses::create(&mut phone.conn, &expense(100), later(1)).unwrap();
    phone.sync(&mut server, &keyring, later(1)).unwrap();
    let restore_point = server.clone();
    for amount in [200, 300] {
        store::write::expenses::create(&mut phone.conn, &expense(amount), later(2)).unwrap();
    }
    phone.sync(&mut server, &keyring, later(2)).unwrap();
    tablet.sync(&mut server, &keyring, later(3)).unwrap();
    assert_eq!((phone.marks.head_seq, tablet.marks.head_seq), (3, 3));
    (server, restore_point, keyring, phone, tablet)
}

#[test]
fn a_fresh_device_joins_from_an_encrypted_snapshot_and_starts_its_marks() {
    let mut server = Server::default();
    let mut keyring = Keyring::default();
    let mut phone = SealedDevice::sign_up(&mut server, mem(), DEVICE_A, &mut keyring, now());
    store::write::expenses::create(&mut phone.conn, &expense(100), later(1)).unwrap();
    phone.sync(&mut server, &keyring, later(1)).unwrap();
    let tablet = SealedDevice::join(&server, DEVICE_B, &keyring, later(2));
    assert_eq!(logical_state(&tablet.conn), logical_state(&phone.conn));
    assert_eq!((tablet.marks.key_epoch, tablet.marks.head_seq), (1, 1));
    let (place, snapshot) = place(&server);
    let other = Keyring(std::iter::once((1, [9u8; 32])).collect());
    let chunks = seal_snapshot(&other.keys(1), &place, &snapshot).unwrap();
    let mut fresh = mem();
    let zone = zone();
    let context = PullContext { zone: &zone, revoked: Vec::new(), at_head: false };
    let refused = store::sync::snapshot::join_sealed(
        &mut fresh,
        ACCOUNT,
        DEVICE_B,
        &chunks,
        &place,
        &keyring.keys(1),
        &Marks::default(),
        &context,
        later(2),
    );
    assert!(matches!(refused, Err(StoreError::Sync(SyncError::TamperSuspected { check: TamperCheck::Aead }))));
    assert_eq!(count(&fresh, "SELECT COUNT(*) FROM sync_account"), 0, "a refused join changes nothing");
}

#[test]
fn after_an_honest_server_reset_every_device_continues_without_a_rollback() {
    let (_, restore_point, mut keyring, mut phone, mut tablet) = two_devices_and_a_restore_point();
    let mut server = restore_point;
    let failure = phone.pull(&server, &keyring, later(4)).unwrap_err();
    assert_eq!(failure.sync_error(), Some(rollback()), "the restored server is detected");
    phone.reset(&mut server, PHONE_AFTER_RESET, &[DEVICE_A, DEVICE_B], &mut keyring, later(5)).unwrap();
    phone.pull(&server, &keyring, later(6)).expect("the resetting device pulls at the new epoch");
    store::write::expenses::create(&mut phone.conn, &expense(400), later(6)).unwrap();
    phone.sync(&mut server, &keyring, later(6)).expect("and pushes after it");
    let failure = tablet.pull(&server, &keyring, later(7)).unwrap_err();
    assert!(
        matches!(failure, sealed_support::Failure::Server(_))
            || failure.sync_error() == Some(SyncError::KeyEpochChanged)
    );
    tablet.rejoin(&server, TABLET_AFTER_RESET, &keyring, later(8)).unwrap();
    tablet.sync(&mut server, &keyring, later(9)).expect("the re-joined device pulls and pushes at the new epoch");
    phone.sync(&mut server, &keyring, later(10)).unwrap();
    tablet.sync(&mut server, &keyring, later(11)).unwrap();
    assert_eq!(logical_state(&tablet.conn), logical_state(&phone.conn));
    assert_eq!(count(&phone.conn, "SELECT COUNT(*) FROM expenses"), 4);
    assert_eq!(phone.marks.key_epoch, 2);
    assert_eq!(tablet.marks.key_epoch, 2);
}

#[test]
fn every_change_of_epoch_restarts_the_database_head_mark_at_that_epochs_head() {
    let (_, restore_point, mut keyring, mut phone, mut tablet) = two_devices_and_a_restore_point();
    assert_eq!(head_mark(&phone), 3);
    let mut server = restore_point;
    phone.reset(&mut server, PHONE_AFTER_RESET, &[DEVICE_A, DEVICE_B], &mut keyring, later(5)).unwrap();
    assert_eq!(head_mark(&phone), 1, "the reset's epoch starts at the server's head");
    tablet.rejoin(&server, TABLET_AFTER_RESET, &keyring, later(6)).unwrap();
    assert_eq!(head_mark(&tablet), 1, "a re-join into a new epoch starts at the staged head");
    phone.rotate(&mut server, &[PHONE_AFTER_RESET, TABLET_AFTER_RESET], &mut keyring, later(7)).unwrap();
    assert_eq!(
        head_mark(&phone),
        i64::try_from(server.head()).unwrap(),
        "a rotation starts at the head it was based on"
    );
}

#[test]
fn a_rollback_right_after_a_push_is_detected() {
    let mut server = Server::default();
    let mut keyring = Keyring::default();
    let mut phone = SealedDevice::sign_up(&mut server, mem(), DEVICE_A, &mut keyring, now());
    for amount in [100, 200, 300] {
        store::write::expenses::create(&mut phone.conn, &expense(amount), later(1)).unwrap();
    }
    phone.push(&mut server, &keyring, later(1)).unwrap();
    assert_eq!(phone.pulled_seq(), 3, "the acknowledgments moved the cursor");
    assert_eq!(head_mark(&phone), 3, "and the head mark");
    let zone = zone();
    let context = PullContext { zone: &zone, revoked: Vec::new(), at_head: true };
    let sealer = AeadSealer::new(keyring.keys(1));
    let empty = SealedPage { ops: &[], head_seq: 0 };
    let refused = apply_sealed_page(&mut phone.conn, &empty, &sealer, &Marks::default(), &context, later(2));
    assert!(
        matches!(refused, Err(StoreError::Sync(error)) if error == rollback()),
        "the server lost the acknowledged ops"
    );
    let ops: Vec<SealedOp> =
        server.log.iter().map(|op| SealedOp { seq: op.seq, envelope: op.envelope.clone() }).collect();
    let mut before_push = server.clone();
    before_push.log.clear();
    let mut tablet = SealedDevice::join(&before_push, DEVICE_B, &keyring, later(2));
    let above = SealedPage { ops: &ops, head_seq: 2 };
    let refused = apply_sealed_page(&mut tablet.conn, &above, &sealer, &Marks::default(), &context, later(3));
    assert!(matches!(refused, Err(StoreError::Sync(error)) if error == rollback()), "an op above the claimed head");
}

#[test]
fn a_newer_epoch_snapshot_is_a_re_join_not_a_tamper() {
    let (mut server, _, mut keyring, mut phone, mut tablet) = two_devices_and_a_restore_point();
    phone.rotate(&mut server, &[DEVICE_A, DEVICE_B], &mut keyring, later(5)).unwrap();
    let (place, snapshot) = place(&server);
    let chunks = seal_snapshot(&keyring.keys(2), &place, &snapshot).unwrap();
    let zone = zone();
    let context = PullContext { zone: &zone, revoked: Vec::new(), at_head: false };
    let answer = store::sync::snapshot::load_sealed(
        &mut tablet.conn,
        &chunks,
        &place,
        &keyring.keys(1),
        &tablet.marks,
        &context,
        later(6),
    );
    assert!(matches!(answer, Err(StoreError::Sync(SyncError::KeyEpochChanged))));
}

#[test]
fn the_re_join_download_also_checks_the_database_marks_when_they_lead_the_file() {
    let (server, _, keyring, _, mut tablet) = two_devices_and_a_restore_point();
    let mut lagging = server.clone();
    lagging.log.truncate(1);
    store::sync::rejoin::begin(&mut tablet.conn, ACCOUNT, TABLET_AFTER_RESET).unwrap();
    let (place, snapshot) = place(&lagging);
    let chunks = seal_snapshot(&keyring.keys(1), &place, &snapshot).unwrap();
    store::sync::rejoin::stage_sealed_snapshot(&mut tablet.conn, &chunks, &place, &keyring.keys(1), &Marks::default())
        .unwrap();
    let ops: Vec<SealedOp> =
        lagging.log.iter().map(|op| SealedOp { seq: op.seq, envelope: op.envelope.clone() }).collect();
    let page = SealedPage { ops: &ops, head_seq: lagging.head() };
    let refused = store::sync::rejoin::stage_sealed_ops(
        &mut tablet.conn,
        &page,
        &AeadSealer::new(keyring.keys(1)),
        &Marks::default(),
    );
    assert!(matches!(refused, Err(StoreError::Sync(error)) if error == rollback()), "the database head mark is 3");
}

#[test]
fn a_reset_through_the_write_order_reaches_match_and_keeps_later_edits() {
    let dir = scratch_dir("reset_match");
    let keystore = TestKeystoreSealer { device_key: SecretKey::from_bytes([0x41; 32]) };
    let files = IdentityStore::new(&dir, &keystore);
    let mut conn = mem();
    let identity = |device_id| IdentityFile {
        account_id: ACCOUNT,
        device_id,
        key_epoch: 1,
        device_token: DeviceToken::from_bytes([0x42; 32]),
        data_key: SecretKey::from_bytes([0x43; 32]),
    };
    commit_flow(&mut conn, &files, &identity(DEVICE_A), |conn| {
        store::sync::account::sign_up(conn, ACCOUNT, DEVICE_A, now())
    })
    .unwrap();
    commit_flow(&mut conn, &files, &identity(PHONE_AFTER_RESET), |conn| {
        store::sync::rotation::reset(conn, PHONE_AFTER_RESET)
    })
    .unwrap();
    assert_eq!(count(&conn, "SELECT COUNT(*) FROM sync_pending_identity"), 0, "the reset's transaction ends the flow");
    let named = files.read().0;
    assert_eq!(named, Identity::Known { account_id: ACCOUNT, device_id: PHONE_AFTER_RESET });
    assert_eq!(check_on_open(&mut conn, &named).unwrap(), IdentityStatus::Match);
    store::write::expenses::create(&mut conn, &expense(500), later(1)).unwrap();
    assert_eq!(check_on_open(&mut conn, &named).unwrap(), IdentityStatus::Match);
    assert_eq!(support::outbox_len(&conn), 1, "an edit after the reset stays in the outbox");
}

#[test]
fn the_marks_survive_a_re_join_and_only_rise() {
    let (mut server, _, mut keyring, mut phone, mut tablet) = two_devices_and_a_restore_point();
    let dir = scratch_dir("marks_rejoin");
    let keystore = TestKeystoreSealer { device_key: SecretKey::from_bytes([0x44; 32]) };
    let files = IdentityStore::new(&dir, &keystore);
    let before = Marks { wrap_p: (1, 2), passphrase_generation: 2, ..tablet.marks };
    files.raise_marks(ACCOUNT, &before).unwrap();
    phone.rotate(&mut server, &[DEVICE_A, DEVICE_B], &mut keyring, later(5)).unwrap();
    tablet.rejoin(&server, TABLET_AFTER_RESET, &keyring, later(6)).unwrap();
    let after = files.raise_marks(ACCOUNT, &tablet.marks).unwrap();
    assert_eq!(after.key_epoch, 2, "the re-join raised the epoch mark");
    assert_eq!((after.wrap_p, after.passphrase_generation), ((1, 2), 2), "and kept the W_p pair and the generation");
    assert_eq!(files.read_marks().file().marks(ACCOUNT), after);
}

/// A tablet joined from the sign-up snapshot (head mark 0) and a server whose log holds the phone's
/// three ops; the tablet starts a re-join download.
fn staged_tablet_against_three_ops() -> (Server, Keyring, SealedDevice, Vec<SealedOp>) {
    let mut server = Server::default();
    let mut keyring = Keyring::default();
    let mut phone = SealedDevice::sign_up(&mut server, mem(), DEVICE_A, &mut keyring, now());
    let before_ops = server.clone();
    for amount in [100, 200, 300] {
        store::write::expenses::create(&mut phone.conn, &expense(amount), later(1)).unwrap();
    }
    phone.push(&mut server, &keyring, later(1)).unwrap();
    let mut tablet = SealedDevice::join(&before_ops, DEVICE_B, &keyring, later(2));
    assert_eq!(head_mark(&tablet), 0);
    store::sync::rejoin::begin(&mut tablet.conn, ACCOUNT, TABLET_AFTER_RESET).unwrap();
    let (place, snapshot) = place(&server);
    let chunks = seal_snapshot(&keyring.keys(1), &place, &snapshot).unwrap();
    store::sync::rejoin::stage_sealed_snapshot(&mut tablet.conn, &chunks, &place, &keyring.keys(1), &Marks::default())
        .unwrap();
    let ops: Vec<SealedOp> =
        server.log.iter().map(|op| SealedOp { seq: op.seq, envelope: op.envelope.clone() }).collect();
    (server, keyring, tablet, ops)
}

#[test]
fn the_re_join_download_refuses_an_op_above_the_claimed_head() {
    let (_, keyring, mut tablet, ops) = staged_tablet_against_three_ops();
    let page = SealedPage { ops: &ops, head_seq: 2 };
    let refused = store::sync::rejoin::stage_sealed_ops(
        &mut tablet.conn,
        &page,
        &AeadSealer::new(keyring.keys(1)),
        &Marks::default(),
    );
    assert!(matches!(refused, Err(StoreError::Sync(error)) if error == rollback()), "{refused:?}");
    assert_eq!(store::sync::rejoin::staged_seq(&tablet.conn).unwrap(), 0, "nothing was staged");
}

#[test]
fn the_re_join_download_refuses_a_head_below_its_staged_cursor() {
    let (_, keyring, mut tablet, ops) = staged_tablet_against_three_ops();
    let sealer = AeadSealer::new(keyring.keys(1));
    let page = SealedPage { ops: &ops, head_seq: 3 };
    store::sync::rejoin::stage_sealed_ops(&mut tablet.conn, &page, &sealer, &Marks::default()).unwrap();
    assert_eq!(store::sync::rejoin::staged_seq(&tablet.conn).unwrap(), 3);
    let lower = SealedPage { ops: &[], head_seq: 2 };
    let refused = store::sync::rejoin::stage_sealed_ops(&mut tablet.conn, &lower, &sealer, &Marks::default());
    assert!(matches!(refused, Err(StoreError::Sync(error)) if error == rollback()), "{refused:?}");
}

#[test]
fn a_join_after_sign_out_refuses_a_snapshot_below_the_kept_snapshot_mark() {
    let mut server = Server::default();
    let mut keyring = Keyring::default();
    SealedDevice::sign_up(&mut server, mem(), DEVICE_A, &mut keyring, now());
    let (place, snapshot) = place(&server);
    let chunks = seal_snapshot(&keyring.keys(1), &place, &snapshot).unwrap();
    let kept = Marks { key_epoch: 1, snapshot_base_seq: place.base_seq + 5, ..Marks::default() };
    let mut signed_out = mem();
    let zone = zone();
    let context = PullContext { zone: &zone, revoked: Vec::new(), at_head: false };
    let refused = store::sync::snapshot::join_sealed(
        &mut signed_out,
        ACCOUNT,
        DEVICE_B,
        &chunks,
        &place,
        &keyring.keys(1),
        &kept,
        &context,
        later(1),
    );
    assert!(matches!(refused, Err(StoreError::Sync(error)) if error == rollback()), "{refused:?}");
    assert_eq!(count(&signed_out, "SELECT COUNT(*) FROM sync_account"), 0, "nothing was joined");
}
