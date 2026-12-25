//! §19.3 against the Cloudflare adapter under `wrangler dev` (server/cloudflare/README.md, "Local
//! run"): the contract cases that need no server clock, driven through the same harness and the
//! app's real client code. Ignored by default, since they need the local Worker:
//!
//! `AKON_SYNC_WORKER=127.0.0.1:8787 AKON_SYNC_WORKER_KEY=<public key hex> cargo test -p sync-server --test worker -- --ignored`
//!
//! Every test signs up its own random account name, so they run against a Worker with old state.
#![allow(clippy::unwrap_used, clippy::expect_used, clippy::indexing_slicing)]

mod support;

use support::{
    append, call, call_bytes, cheap_login, cheap_login_start, cheap_reauth, cheap_sign_up, commit, envelope, head, mem,
    pull, random_uuid, upload, Device, Server, Session, PASSPHRASE,
};
use sync::opaque::ServerKey;
use sync::transport;
use sync::wire::{Accepted, CurrentSnapshotResponse, LoginIntent, WireError};
use sync_server::Uuid;

const NEEDS_WORKER: &str = "needs `wrangler dev`: AKON_SYNC_WORKER and AKON_SYNC_WORKER_KEY";
const BUCKET: usize = 1_024;

fn worker() -> Server {
    let address = std::env::var("AKON_SYNC_WORKER").expect(NEEDS_WORKER);
    let hex = std::env::var("AKON_SYNC_WORKER_KEY").expect(NEEDS_WORKER);
    let key: Vec<u8> =
        (0..hex.len()).step_by(2).map(|start| u8::from_str_radix(&hex[start..start + 2], 16).unwrap()).collect();
    Server::remote(&address, ServerKey(key.try_into().unwrap()))
}

fn name() -> String {
    format!("w{}", random_uuid().simple())
}

/// A fresh client address per device, so the per-address buckets (`REGISTER_RATE`: 5 per hour)
/// of a long-lived local Worker never fill up across runs.
fn address() -> String {
    let bytes = random_uuid().into_bytes();
    format!("10.{}.{}.{}", bytes[0], bytes[1], bytes[2])
}

fn op(session: &Session, device_seq: u64) -> (Uuid, Vec<u8>) {
    let op_id = random_uuid();
    (op_id, envelope(session, op_id, device_seq, 1, BUCKET))
}

#[test]
#[ignore = "needs `wrangler dev`"]
fn worker_appends_are_compare_and_set_and_deduplicated_and_device_seqs_are_contiguous() {
    let server = worker();
    let phone_ip = address();
    let phone = cheap_sign_up(&server, &name(), &phone_ip).unwrap();
    let (first, second) = (op(&phone, 1), op(&phone, 2));
    let stored = append(&server, &phone, 0, vec![first.1.clone(), second.1.clone()]).unwrap();
    assert_eq!(stored.head_seq, 2);
    assert_eq!(stored.accepted[0], Accepted { op_id: first.0, seq: Some(1), duplicate: false, compacted: false });
    assert_eq!(append(&server, &phone, 0, vec![op(&phone, 3).1]), Err(WireError::HeadMoved { head_seq: 2 }));
    let retried = append(&server, &phone, 0, vec![first.1.clone()]).unwrap();
    assert_eq!(retried.accepted[0], Accepted { op_id: first.0, seq: Some(1), duplicate: true, compacted: false });
    assert_eq!(append(&server, &phone, 2, vec![op(&phone, 2).1]), Err(WireError::DeviceSeqConflict { device_seq: 2 }));
    assert_eq!(append(&server, &phone, 2, vec![op(&phone, 4).1]), Err(WireError::DeviceSeqGap { expected: 3 }));
    let pulled = pull(&server, &phone, 0).unwrap();
    assert_eq!(pulled.ops.iter().map(|op| op.seq).collect::<Vec<_>>(), [1, 2]);
    assert_eq!(pulled.ops[1].envelope.0, second.1);
    assert_eq!(head(&server, &phone).unwrap().head_seq, 2);
}

#[test]
#[ignore = "needs `wrangler dev`"]
fn worker_snapshots_commit_by_compare_and_set_and_compaction_keeps_idempotency() {
    let server = worker();
    let phone_ip = address();
    let phone = cheap_sign_up(&server, &name(), &phone_ip).unwrap();
    let first = op(&phone, 1);
    append(&server, &phone, 0, vec![first.1.clone(), op(&phone, 2).1]).unwrap();
    let chunks = vec![vec![0x5a; 4_096], vec![0xa5; 1_000]];
    let staged = upload(&server, phone.auth(), &phone_ip, 1, 2, &chunks).unwrap();
    assert_eq!(commit(&server, &phone, staged, None).unwrap().base_seq, 2);
    let current: CurrentSnapshotResponse =
        call(&server, &transport::current_snapshot(phone.auth()), &phone_ip).unwrap();
    assert_eq!((current.snapshot_id, current.chunk_count, current.base_seq), (staged, 2, 2));
    let chunk = call_bytes(&server, &transport::get_chunk(phone.auth(), staged, 1), &phone_ip).unwrap();
    assert_eq!(chunk, chunks[1]);
    assert_eq!(pull(&server, &phone, 0), Err(WireError::CursorCompacted { snapshot_id: Some(staged), base_seq: 2 }));
    let stale = upload(&server, phone.auth(), &phone_ip, 1, 2, &chunks).unwrap();
    assert_eq!(
        commit(&server, &phone, stale, None),
        Err(WireError::SnapshotConflict { snapshot_id: Some(staged), base_seq: 2 })
    );
    let retried = append(&server, &phone, 2, vec![first.1]).unwrap();
    assert_eq!(retried.accepted[0], Accepted { op_id: first.0, seq: None, duplicate: true, compacted: true });
}

#[test]
#[ignore = "needs `wrangler dev`"]
fn worker_revoking_another_device_needs_a_reauth_and_the_revoked_device_is_refused() {
    let server = worker();
    let (phone_ip, tablet_ip) = (address(), address());
    let account = name();
    let phone = cheap_sign_up(&server, &account, &phone_ip).unwrap();
    let (tablet, _) = cheap_login(&server, &account, PASSPHRASE, LoginIntent::SignIn, None, &tablet_ip).unwrap();
    let revoke = transport::revoke_device(phone.auth(), tablet.device_id);
    assert_eq!(support::call_empty(&server, &revoke, &phone_ip), Err(WireError::ReauthRequired));
    let reauth = cheap_reauth(&server, &phone, PASSPHRASE).unwrap();
    let revoke = transport::revoke_device(phone.reauthed(&reauth.reauth_token.0), tablet.device_id);
    support::call_empty(&server, &revoke, &phone_ip).unwrap();
    assert_eq!(head(&server, &tablet), Err(WireError::DeviceRevoked));
    assert_eq!(head(&server, &phone).unwrap().head_seq, 0);
}

#[test]
#[ignore = "needs `wrangler dev`"]
fn worker_an_unknown_account_gets_a_dummy_record_of_the_same_shape_and_the_same_failure() {
    let server = worker();
    let phone_ip = address();
    let account = name();
    cheap_sign_up(&server, &account, &phone_ip).unwrap();
    let (_, known) = cheap_login_start(&server, &account, PASSPHRASE, LoginIntent::SignIn, None, &phone_ip).unwrap();
    let (_, unknown) = cheap_login_start(&server, &name(), PASSPHRASE, LoginIntent::SignIn, None, &phone_ip).unwrap();
    assert_eq!(unknown.credential_response.0.len(), known.credential_response.0.len());
    assert_eq!(unknown.login_id.0.len(), known.login_id.0.len());
    let failed = cheap_login(&server, &name(), PASSPHRASE, LoginIntent::SignIn, None, &phone_ip).unwrap_err();
    assert_eq!(failed, WireError::LoginFailed);
}

#[test]
#[ignore = "needs `wrangler dev`"]
fn worker_after_account_deletion_another_device_gets_account_deleted() {
    let server = worker();
    let (phone_ip, tablet_ip) = (address(), address());
    let account = name();
    let phone = cheap_sign_up(&server, &account, &phone_ip).unwrap();
    let (tablet, _) = cheap_login(&server, &account, PASSPHRASE, LoginIntent::SignIn, None, &tablet_ip).unwrap();
    let reauth = cheap_reauth(&server, &phone, PASSPHRASE).unwrap();
    let delete = transport::delete_account(phone.reauthed(&reauth.reauth_token.0));
    support::call_empty(&server, &delete, &phone_ip).unwrap();
    assert_eq!(head(&server, &tablet), Err(WireError::AccountDeleted));
}

#[test]
#[ignore = "needs `wrangler dev`"]
fn worker_two_real_devices_edit_offline_and_converge() {
    let server = worker();
    let (phone_ip, tablet_ip) = (address(), address());
    let account = name();
    let (mut phone, _) = Device::sign_up(&server, &account, mem(), &phone_ip).unwrap();
    let mut tablet = Device::join(&server, &account, PASSPHRASE, &tablet_ip).unwrap();
    for round in 0..2u64 {
        phone.spend(&server, 100 + round);
        tablet.spend(&server, 200 + round);
        tablet.sync(&server).unwrap();
        phone.sync(&server).unwrap();
    }
    phone.compact(&server).unwrap();
    tablet.sync(&server).unwrap();
    phone.sync(&server).unwrap();
    support::assert_converged(&[&phone, &tablet]);
    assert_eq!(phone.expenses(), 4);
}
