//! Pull, push, snapshot load and the re-join download over real XChaCha20-Poly1305 envelopes, with
//! the §10 tamper checks `Aead` and `Rollback` wired in (`docs/sync-protocol.md` §5, §10, §11,
//! §19.1 F). Each refusal asserts the exact code and an unchanged database.
#![allow(clippy::unwrap_used, clippy::expect_used, clippy::indexing_slicing)]

mod support;

use rusqlite::Connection;
use store::error::StoreError;
use store::models::NewExpense;
use store::sync::apply::{apply_sealed_page, PullContext, SealedOp, SealedPage};
use support::sim::{logical_state, register_rows, zone, Server};
use support::{later, mem, now, ACCOUNT, DEVICE_A, DEVICE_B};
use sync::crypto::SecretKey;
use sync::envelope::{decode_header, encode_header, AeadSealer, OpHeader, PlaintextTestSealer, Sealer, HEADER_BYTES};
use sync::error::{SyncError, TamperCheck};
use sync::keys::EpochKeys;
use sync::marks::Marks;
use sync::snapshot_crypto::{seal_snapshot, SnapshotPlace};
use sync::Uuid;

const TABLET_AGAIN: Uuid = Uuid::from_u128(0x0000_0000_0000_4000_8000_0000_0000_001b);

fn keys(epoch: u32) -> EpochKeys {
    EpochKeys::derive(epoch, &SecretKey::from_bytes([0x66; 32])).unwrap()
}

fn sealer() -> AeadSealer {
    AeadSealer::new(keys(1))
}

fn expense(amount_minor: u64) -> NewExpense {
    NewExpense { amount_minor, spent_at: "2026-07-07T12:00:00+08:00".into(), ..Default::default() }
}

fn pulled(conn: &Connection) -> u64 {
    store::sync::account::load(conn).unwrap().unwrap().pulled_seq
}

fn push(conn: &mut Connection, server: &mut Server) {
    let envelopes = store::sync::outbox::sealed_pending(conn, 500, &sealer()).unwrap();
    let acks = server.append(pulled(conn), &envelopes).unwrap();
    store::sync::outbox::acknowledge(conn, &acks).unwrap();
}

fn sealed(server: &Server) -> Vec<SealedOp> {
    server.log.iter().map(|op| SealedOp { seq: op.seq, envelope: op.envelope.clone() }).collect()
}

/// A phone that signed up and pushed three sealed expenses, and a tablet that joined from the
/// sign-up snapshot and pulled nothing yet.
fn setup() -> (Server, Connection, Connection) {
    let mut server = Server::default();
    let mut phone = mem();
    store::sync::account::sign_up(&mut phone, ACCOUNT, DEVICE_A, now()).unwrap();
    let snapshot = store::sync::snapshot::build(&phone, false).unwrap();
    let snapshot_id = server.commit_snapshot(None, snapshot.clone()).unwrap();
    store::sync::snapshot::committed(&mut phone, &snapshot_id, &snapshot).unwrap();
    let mut tablet = mem();
    let zone = zone();
    let context = PullContext { zone: &zone, revoked: Vec::new(), at_head: false };
    store::sync::snapshot::join(&mut tablet, ACCOUNT, DEVICE_B, &snapshot, &snapshot_id, &context, now()).unwrap();
    for amount in [100, 200, 300] {
        store::write::expenses::create(&mut phone, &expense(amount), later(1)).unwrap();
    }
    push(&mut phone, &mut server);
    assert_eq!(server.log.len(), 3);
    (server, phone, tablet)
}

type State = (Vec<String>, Vec<(String, String, String, i64, String)>, u64, i64);

fn state(conn: &Connection) -> State {
    let head: i64 = conn.query_row("SELECT head_high_water FROM sync_account", [], |row| row.get(0)).unwrap();
    (logical_state(conn), register_rows(conn), pulled(conn), head)
}

fn pull(conn: &mut Connection, ops: &[SealedOp], head_seq: u64, marks: &Marks) -> Result<Marks, SyncError> {
    let zone = zone();
    let context = PullContext { zone: &zone, revoked: Vec::new(), at_head: true };
    let page = SealedPage { ops, head_seq };
    match apply_sealed_page(conn, &page, &sealer(), marks, &context, later(2)) {
        Ok((_, raised)) => Ok(raised),
        Err(StoreError::Sync(error)) => Err(error),
        Err(other) => panic!("{other:?}"),
    }
}

fn refused(tablet: &mut Connection, ops: &[SealedOp], head_seq: u64, marks: &Marks) -> SyncError {
    let before = state(tablet);
    let error = pull(tablet, ops, head_seq, marks).unwrap_err();
    assert_eq!(state(tablet), before, "a refused page changes nothing");
    error
}

fn sync_error(result: Result<Marks, StoreError>) -> SyncError {
    match result {
        Err(StoreError::Sync(error)) => error,
        other => panic!("{other:?}"),
    }
}

fn tamper(check: TamperCheck) -> SyncError {
    SyncError::TamperSuspected { check }
}

fn flipped(op: &SealedOp, index: usize) -> SealedOp {
    let mut envelope = op.envelope.clone();
    envelope[index] ^= 0x01;
    SealedOp { envelope, ..op.clone() }
}

#[test]
fn a_sealed_push_and_pull_carry_the_ops_encrypted_and_raise_the_head_mark() {
    let (server, phone, mut tablet) = setup();
    for op in &server.log {
        assert!(!op.envelope.windows(6).any(|window| window == b"\"kind\""), "the body is not plaintext JSON");
    }
    let raised = pull(&mut tablet, &sealed(&server), 3, &Marks::default()).unwrap();
    assert_eq!(logical_state(&tablet), logical_state(&phone));
    assert_eq!(raised.head_seq, 3);
    assert_eq!(raised.key_epoch, 1);
    assert_eq!(state(&tablet).3, 3, "the database head mark rises with the page");
}

#[test]
fn sealed_pending_seals_every_outbox_op_under_k_op_with_its_header() {
    let mut phone = mem();
    store::sync::account::sign_up(&mut phone, ACCOUNT, DEVICE_A, now()).unwrap();
    store::write::expenses::create(&mut phone, &expense(100), later(1)).unwrap();
    let plain = store::sync::outbox::pending(&phone, 500).unwrap();
    let envelopes = store::sync::outbox::sealed_pending(&phone, 500, &sealer()).unwrap();
    assert_eq!(envelopes.len(), plain.len());
    assert_eq!(sealer().open(&envelopes[0]), Some((plain[0].header, plain[0].padded_body.clone())));
}

#[test]
fn a_flipped_bit_in_any_authenticated_field_or_the_body_fails_the_aead_check() {
    let (server, _, mut tablet) = setup();
    let first = &sealed(&server)[0];
    let regions = [18, 34, 50, 62, 66, HEADER_BYTES, HEADER_BYTES + 100, first.envelope.len() - 1];
    for index in regions {
        assert_eq!(
            refused(&mut tablet, &[flipped(first, index)], 3, &Marks::default()),
            tamper(TamperCheck::Aead),
            "byte {index}"
        );
    }
    assert_eq!(
        refused(&mut tablet, &[flipped(first, 2)], 3, &Marks::default()),
        tamper(TamperCheck::Header),
        "account"
    );
}

#[test]
fn swapped_bodies_and_a_plaintext_body_fail_the_aead_check() {
    let (server, _, mut tablet) = setup();
    let ops = sealed(&server);
    let mut swapped = ops[0].envelope[..HEADER_BYTES].to_vec();
    swapped.extend_from_slice(&ops[1].envelope[HEADER_BYTES..]);
    let swapped = SealedOp { envelope: swapped, ..ops[0].clone() };
    assert_eq!(refused(&mut tablet, &[swapped], 3, &Marks::default()), tamper(TamperCheck::Aead));
    let (header, _, _) = decode_header(&ops[0].envelope).unwrap();
    let body = sync::padding::pad(br#"{"kind":"tag"}"#).unwrap();
    let plaintext = SealedOp { envelope: PlaintextTestSealer.seal(&header, &body).unwrap(), ..ops[0].clone() };
    assert_eq!(
        refused(&mut tablet, &[plaintext], 3, &Marks::default()),
        tamper(TamperCheck::Aead),
        "no plaintext downgrade"
    );
    let short = SealedOp { envelope: ops[0].envelope[..40].to_vec(), ..ops[0].clone() };
    assert_eq!(refused(&mut tablet, &[short], 3, &Marks::default()), tamper(TamperCheck::Aead));
}

#[test]
fn an_envelope_moved_to_another_account_fails_the_header_check_before_decryption() {
    let (server, _, mut tablet) = setup();
    let first = &sealed(&server)[0];
    let (header, padded) = sealer().open(&first.envelope).unwrap();
    let moved = OpHeader { account_id: Uuid::from_u128(0x7777), ..header };
    let resealed = SealedOp { envelope: sealer().seal(&moved, &padded).unwrap(), ..first.clone() };
    assert_eq!(refused(&mut tablet, &[resealed], 3, &Marks::default()), tamper(TamperCheck::Header));
}

#[test]
fn a_newer_epoch_re_joins_without_decrypting_and_an_older_one_is_a_rollback() {
    let (server, _, mut tablet) = setup();
    let first = &sealed(&server)[0];
    let (header, body_len, nonce) = decode_header(&first.envelope).unwrap();
    let mut newer = encode_header(&OpHeader { key_epoch: 2, ..header }, body_len, &nonce);
    newer.extend_from_slice(b"garbage that is never decrypted");
    let newer = SealedOp { envelope: newer, ..first.clone() };
    assert_eq!(refused(&mut tablet, &[newer], 3, &Marks::default()), SyncError::KeyEpochChanged);
    assert_eq!(support::count(&tablet, "SELECT COUNT(*) FROM sync_rejected"), 0);
    let mut older = encode_header(&OpHeader { key_epoch: 0, ..header }, body_len, &nonce);
    older.extend_from_slice(&first.envelope[HEADER_BYTES..]);
    let older = SealedOp { envelope: older, ..first.clone() };
    assert_eq!(refused(&mut tablet, &[older], 3, &Marks::default()), tamper(TamperCheck::Rollback));
}

#[test]
fn a_lower_head_than_the_mark_in_the_file_or_the_database_is_a_rollback() {
    let (server, _, mut tablet) = setup();
    let ops = sealed(&server);
    let raised = pull(&mut tablet, &ops, 3, &Marks::default()).unwrap();
    assert_eq!(refused(&mut tablet, &[], 2, &raised), tamper(TamperCheck::Rollback), "the file's mark");
    assert_eq!(refused(&mut tablet, &[], 2, &Marks::default()), tamper(TamperCheck::Rollback), "the database's mark");
    assert_eq!(pull(&mut tablet, &[], 3, &raised), Ok(raised), "an equal head is fine");
    let file_ahead = Marks { head_seq: 9, ..raised };
    assert_eq!(
        refused(&mut tablet, &[], 5, &file_ahead),
        tamper(TamperCheck::Rollback),
        "the file may lead the database"
    );
    let newer_epoch = Marks { key_epoch: 2, ..Marks::default() };
    assert_eq!(
        refused(&mut tablet, &[], 3, &newer_epoch),
        tamper(TamperCheck::Rollback),
        "the device's epoch is below its mark"
    );
}

fn snapshot_place(server: &Server) -> (SnapshotPlace, sync::snapshot::Snapshot) {
    let (id, snapshot) = server.snapshot.clone().unwrap();
    let place = SnapshotPlace {
        account_id: ACCOUNT,
        snapshot_id: sync::ids::parse_canonical(&id).unwrap(),
        key_epoch: snapshot.key_epoch,
        base_seq: snapshot.base_seq,
    };
    (place, snapshot)
}

fn load(conn: &mut Connection, chunks: &[Vec<u8>], place: &SnapshotPlace, marks: &Marks) -> Result<Marks, SyncError> {
    let zone = zone();
    let context = PullContext { zone: &zone, revoked: Vec::new(), at_head: false };
    match store::sync::snapshot::load_sealed(conn, chunks, place, &keys(1), marks, &context, later(3)) {
        Ok((_, raised)) => Ok(raised),
        Err(StoreError::Sync(error)) => Err(error),
        Err(other) => panic!("{other:?}"),
    }
}

#[test]
fn an_encrypted_snapshot_loads_and_an_older_one_served_again_is_a_rollback() {
    let (mut server, mut phone, mut tablet) = setup();
    let (old_place, old_snapshot) = snapshot_place(&server);
    let old_chunks = seal_snapshot(&keys(1), &old_place, &old_snapshot).unwrap();
    let newer = store::sync::snapshot::build(&phone, false).unwrap();
    let id = server.commit_snapshot(Some(&server.snapshot.clone().unwrap().0), newer.clone()).unwrap();
    store::sync::snapshot::committed(&mut phone, &id, &newer).unwrap();
    let (place, snapshot) = snapshot_place(&server);
    let chunks = seal_snapshot(&keys(1), &place, &snapshot).unwrap();
    let raised = load(&mut tablet, &chunks, &place, &Marks::default()).unwrap();
    assert_eq!(raised.snapshot_base_seq, 3);
    assert_eq!(logical_state(&tablet), logical_state(&phone));
    let before = state(&tablet);
    assert_eq!(load(&mut tablet, &old_chunks, &old_place, &raised), Err(tamper(TamperCheck::Rollback)));
    assert_eq!(state(&tablet), before);
    let mut reordered = chunks.clone();
    reordered.push(chunks[0].clone());
    assert_eq!(load(&mut tablet, &reordered, &place, &raised), Err(tamper(TamperCheck::Aead)));
    assert_eq!(state(&tablet), before);
}

#[test]
fn the_re_join_download_runs_the_aead_and_rollback_checks_on_sealed_data() {
    let (server, _, mut tablet) = setup();
    store::sync::rejoin::begin(&mut tablet, ACCOUNT, TABLET_AGAIN).unwrap();
    let (place, snapshot) = snapshot_place(&server);
    let chunks = seal_snapshot(&keys(1), &place, &snapshot).unwrap();
    let ahead = Marks { key_epoch: 1, snapshot_base_seq: place.base_seq + 1, ..Marks::default() };
    assert_eq!(
        sync_error(store::sync::rejoin::stage_sealed_snapshot(&mut tablet, &chunks, &place, &keys(1), &ahead)),
        tamper(TamperCheck::Rollback)
    );
    let marks =
        store::sync::rejoin::stage_sealed_snapshot(&mut tablet, &chunks, &place, &keys(1), &Marks::default()).unwrap();
    let ops = sealed(&server);
    let staged_before = support::count(&tablet, "SELECT COUNT(*) FROM sync_rejoin_stage");
    let page = SealedPage { ops: &[flipped(&ops[0], HEADER_BYTES + 3)], head_seq: 3 };
    assert_eq!(
        sync_error(store::sync::rejoin::stage_sealed_ops(&mut tablet, &page, &sealer(), &marks)),
        tamper(TamperCheck::Aead)
    );
    let lower = Marks { head_seq: 5, ..marks };
    let page = SealedPage { ops: &ops, head_seq: 3 };
    assert_eq!(
        sync_error(store::sync::rejoin::stage_sealed_ops(&mut tablet, &page, &sealer(), &lower)),
        tamper(TamperCheck::Rollback)
    );
    assert_eq!(support::count(&tablet, "SELECT COUNT(*) FROM sync_rejoin_stage"), staged_before);
    let raised = store::sync::rejoin::stage_sealed_ops(&mut tablet, &page, &sealer(), &marks).unwrap();
    assert_eq!(raised.head_seq, 3);
    assert_eq!(store::sync::rejoin::staged_seq(&tablet).unwrap(), 3);
}
