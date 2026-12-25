//! §19.3: the op log, snapshots, epochs and quotas, driven through the HTTP request and response
//! types against the in-memory and the SQLite storage.
#![allow(clippy::unwrap_used, clippy::expect_used, clippy::indexing_slicing)]

mod support;

use support::{
    append, backends, cheap_reauth, cheap_sign_up, commit, envelope, head, pull, random_uuid, upload, Server, Session,
    PASSPHRASE, PHONE_IP, TABLET_IP,
};
use sync::keys::WrapVersion;
use sync::transport;
use sync::wire::{Accepted, Bytes, RotateRequest, RotateResponse, WireError};
use sync_server::constants::{MAX_BATCH_BYTES, MAX_BATCH_OPS, MS_PER_DAY, SERVER_MIN_FORMAT};
use sync_server::Uuid;

const BUCKET: usize = 1_024;

/// Also on the Worker under `wrangler dev` when `AKON_SYNC_WORKER` is set (clock-free cases only).
fn everywhere(test: impl Fn(&Server)) {
    for server in support::servers_everywhere() {
        test(&server);
    }
}

fn ops(session: &Session, from_seq: u64, count: u64) -> Vec<(Uuid, Vec<u8>)> {
    (from_seq..from_seq + count)
        .map(|device_seq| {
            let op_id = random_uuid();
            (op_id, envelope(session, op_id, device_seq, 1, BUCKET))
        })
        .collect()
}

fn bodies(ops: &[(Uuid, Vec<u8>)]) -> Vec<Vec<u8>> {
    ops.iter().map(|(_, envelope)| envelope.clone()).collect()
}

fn fresh(op_id: Uuid, seq: u64) -> Accepted {
    Accepted { op_id, seq: Some(seq), duplicate: false, compacted: false }
}

#[test]
fn an_append_is_a_compare_and_set_on_the_head() {
    everywhere(|server| {
        let phone = cheap_sign_up(server, "juan", PHONE_IP).unwrap();
        let tablet = support::cheap_login(server, "juan", PASSPHRASE, sync::wire::LoginIntent::SignIn, None, TABLET_IP)
            .unwrap()
            .0;
        let first = ops(&phone, 1, 2);
        let answer = append(server, &phone, 0, bodies(&first)).unwrap();
        assert_eq!(answer.accepted, vec![fresh(first[0].0, 1), fresh(first[1].0, 2)]);
        assert_eq!(answer.head_seq, 2);
        let behind = ops(&tablet, 1, 1);
        assert_eq!(append(server, &tablet, 0, bodies(&behind)), Err(WireError::HeadMoved { head_seq: 2 }));
        assert_eq!(head(server, &tablet).unwrap().head_seq, 2, "nothing stored");
        assert_eq!(append(server, &tablet, 2, bodies(&behind)).unwrap().accepted, vec![fresh(behind[0].0, 3)]);
        let page = pull(server, &tablet, 0).unwrap();
        assert_eq!(page.ops.iter().map(|op| op.seq).collect::<Vec<_>>(), vec![1, 2, 3]);
        assert_eq!(page.ops[2].envelope, Bytes(behind[0].1.clone()), "stored byte for byte");
        assert!(!page.more);
    });
}

#[test]
fn a_duplicate_op_id_keeps_its_original_seq_and_never_moves_the_head() {
    everywhere(|server| {
        let phone = cheap_sign_up(server, "juan", PHONE_IP).unwrap();
        let first = ops(&phone, 1, 2);
        append(server, &phone, 0, bodies(&first)).unwrap();
        let retried = append(server, &phone, 0, bodies(&first)).unwrap();
        let duplicate = |op_id, seq| Accepted { op_id, seq: Some(seq), duplicate: true, compacted: false };
        assert_eq!(retried.accepted, vec![duplicate(first[0].0, 1), duplicate(first[1].0, 2)]);
        assert_eq!(retried.head_seq, 2);
        let mut mixed = bodies(&first[1..]);
        let next = ops(&phone, 3, 1);
        mixed.extend(bodies(&next));
        let answer = append(server, &phone, 2, mixed).unwrap();
        assert_eq!(answer.accepted, vec![duplicate(first[1].0, 2), fresh(next[0].0, 3)]);
    });
}

#[test]
fn after_compaction_a_retried_op_is_answered_compacted_without_a_seq() {
    everywhere(|server| {
        let phone = cheap_sign_up(server, "juan", PHONE_IP).unwrap();
        let first = ops(&phone, 1, 3);
        append(server, &phone, 0, bodies(&first)).unwrap();
        let snapshot = upload(server, phone.auth(), PHONE_IP, 1, 3, &[vec![1; 64]]).unwrap();
        assert_eq!(commit(server, &phone, snapshot, None).unwrap().base_seq, 3);
        let retry = first[1].1.clone();
        let reencrypted = envelope(&phone, first[1].0, 2, 1, BUCKET);
        for body in [retry, reencrypted] {
            let answer = append(server, &phone, 0, vec![body]).unwrap();
            assert_eq!(
                answer.accepted,
                vec![Accepted { op_id: first[1].0, seq: None, duplicate: true, compacted: true }]
            );
            assert_eq!(answer.head_seq, 3);
        }
        assert_eq!(
            pull(server, &phone, 0),
            Err(WireError::CursorCompacted { snapshot_id: Some(snapshot), base_seq: 3 })
        );
        assert!(pull(server, &phone, 3).unwrap().ops.is_empty());
    });
}

#[test]
fn device_seqs_must_follow_the_last_one_without_a_gap() {
    everywhere(|server| {
        let phone = cheap_sign_up(server, "juan", PHONE_IP).unwrap();
        let skipping = ops(&phone, 2, 1);
        assert_eq!(append(server, &phone, 0, bodies(&skipping)), Err(WireError::DeviceSeqGap { expected: 1 }));
        let mut batch = ops(&phone, 1, 1);
        batch.extend(ops(&phone, 3, 1));
        assert_eq!(append(server, &phone, 0, bodies(&batch)), Err(WireError::DeviceSeqGap { expected: 2 }));
        assert_eq!(head(server, &phone).unwrap().head_seq, 0, "nothing in the batch was stored");
    });
}

#[test]
fn device_seq_zero_is_malformed_never_answered_compacted() {
    everywhere(|server| {
        let phone = cheap_sign_up(server, "juan", PHONE_IP).unwrap();
        let mut batch = ops(&phone, 1, 1);
        batch.extend(ops(&phone, 0, 1));
        assert_eq!(append(server, &phone, 0, bodies(&batch)), Err(WireError::malformed("envelopes")));
        assert_eq!(head(server, &phone).unwrap().head_seq, 0, "nothing in the batch was stored");
        let zero = ops(&phone, 0, 1);
        assert_eq!(
            append(server, &phone, 0, bodies(&zero)),
            Err(WireError::malformed("envelopes")),
            "a client would drop an op answered compacted"
        );
    });
}

#[test]
fn an_unknown_op_id_at_a_used_device_seq_is_a_conflict_and_nothing_in_the_batch_is_stored() {
    everywhere(|server| {
        let phone = cheap_sign_up(server, "juan", PHONE_IP).unwrap();
        append(server, &phone, 0, bodies(&ops(&phone, 1, 3))).unwrap();
        let snapshot = upload(server, phone.auth(), PHONE_IP, 1, 1, &[vec![1; 64]]).unwrap();
        commit(server, &phone, snapshot, None).unwrap();
        let mut batch = ops(&phone, 4, 1);
        batch.extend(ops(&phone, 2, 1));
        assert_eq!(append(server, &phone, 3, bodies(&batch)), Err(WireError::DeviceSeqConflict { device_seq: 2 }));
        assert_eq!(head(server, &phone).unwrap().head_seq, 3, "the valid op before it was not stored either");
        assert_eq!(pull(server, &phone, 1).unwrap().ops.len(), 2);
    });
}

#[test]
fn bodies_must_be_a_padding_class_and_match_their_length() {
    everywhere(|server| {
        let phone = cheap_sign_up(server, "juan", PHONE_IP).unwrap();
        let odd = envelope(&phone, random_uuid(), 1, 1, 1_500);
        assert_eq!(append(server, &phone, 0, vec![odd]), Err(WireError::BadPadding));
        let mut cut = envelope(&phone, random_uuid(), 1, 1, BUCKET);
        cut.pop();
        assert_eq!(append(server, &phone, 0, vec![cut]), Err(WireError::malformed("envelopes")));
        for bucket in [1_024, 2_048, 65_536] {
            let seq = head(server, &phone).unwrap().head_seq;
            assert!(append(server, &phone, seq, vec![envelope(&phone, random_uuid(), seq + 1, 1, bucket)]).is_ok());
        }
    });
}

#[test]
fn batches_beyond_the_limits_formats_out_of_range_and_other_accounts_ops_are_refused() {
    everywhere(|server| {
        let phone = cheap_sign_up(server, "juan", PHONE_IP).unwrap();
        let many = bodies(&ops(&phone, 1, MAX_BATCH_OPS as u64 + 1));
        assert_eq!(append(server, &phone, 0, many), Err(WireError::TooLarge { limit: MAX_BATCH_OPS as u64 }));
        let big = bodies(&ops(&phone, 1, 1)).into_iter().map(|_| envelope(&phone, random_uuid(), 1, 1, 65_536));
        let heavy: Vec<Vec<u8>> = big.cycle().take(MAX_BATCH_BYTES / 65_536 + 1).collect();
        assert_eq!(append(server, &phone, 0, heavy), Err(WireError::TooLarge { limit: MAX_BATCH_BYTES as u64 }));
        let mut newer = envelope(&phone, random_uuid(), 1, 1, BUCKET);
        newer[..2].copy_from_slice(&2u16.to_be_bytes());
        assert_eq!(append(server, &phone, 0, vec![newer]), Err(WireError::AppTooOld { min_format: SERVER_MIN_FORMAT }));
        let other = cheap_sign_up(server, "maria", TABLET_IP).unwrap();
        let foreign = envelope(&other, random_uuid(), 1, 1, BUCKET);
        assert_eq!(append(server, &phone, 0, vec![foreign]), Err(WireError::malformed("envelopes")));
        let crossed = Session { account_id: other.account_id, ..phone };
        assert_eq!(head(server, &crossed), Err(WireError::Unauthenticated), "a token works only for its own account");
    });
}

#[test]
fn a_snapshot_commits_only_over_the_current_one_above_its_base_and_at_most_at_the_head() {
    everywhere(|server| {
        let phone = cheap_sign_up(server, "juan", PHONE_IP).unwrap();
        let tablet = support::cheap_login(server, "juan", PASSPHRASE, sync::wire::LoginIntent::SignIn, None, TABLET_IP)
            .unwrap()
            .0;
        append(server, &phone, 0, bodies(&ops(&phone, 1, 4))).unwrap();
        let beyond = support::upload(server, phone.auth(), PHONE_IP, 1, 5, &[vec![1; 64]]);
        assert!(matches!(beyond, Err(WireError::SnapshotConflict { .. })), "{beyond:?}");
        let first = upload(server, phone.auth(), PHONE_IP, 1, 2, &[vec![1; 64]]).unwrap();
        let racing = upload(server, tablet.auth(), TABLET_IP, 1, 3, &[vec![2; 64]]).unwrap();
        commit(server, &phone, first, None).unwrap();
        assert_eq!(
            commit(server, &tablet, racing, None),
            Err(WireError::SnapshotConflict { snapshot_id: Some(first), base_seq: 2 })
        );
        let lower = upload(server, tablet.auth(), TABLET_IP, 1, 2, &[vec![2; 64]]).unwrap();
        assert_eq!(
            commit(server, &tablet, lower, Some(first)),
            Err(WireError::SnapshotConflict { snapshot_id: Some(first), base_seq: 2 })
        );
        let body = sync::wire::StageSnapshotRequest { key_epoch: 1, base_seq: 4, chunk_count: 2, total_bytes: 128 };
        let partial: sync::wire::StageSnapshotResponse =
            support::call(server, &transport::stage_snapshot(tablet.auth(), &body).unwrap(), TABLET_IP).unwrap();
        support::call_empty(server, &transport::put_chunk(tablet.auth(), partial.snapshot_id, 0, &[4; 64]), TABLET_IP)
            .unwrap();
        assert_eq!(
            commit(server, &tablet, partial.snapshot_id, Some(first)),
            Err(WireError::SnapshotConflict { snapshot_id: Some(first), base_seq: 2 }),
            "a chunk is missing"
        );
        let next = upload(server, tablet.auth(), TABLET_IP, 1, 4, &[vec![5; 64]]).unwrap();
        assert_eq!(commit(server, &tablet, next, Some(first)).unwrap().base_seq, 4);
        assert_eq!(head(server, &phone).unwrap().snapshot_id, Some(next));
        let current = support::call_bytes(server, &transport::get_chunk(phone.auth(), first, 0), PHONE_IP);
        assert_eq!(current, Err(WireError::NotFound), "the previous snapshot is deleted");
    });
}

/// A rotation through the HTTP types alone (the wraps are of the right shape; nothing opens them).
fn rotate(server: &Server, session: &Session) -> Result<RotateResponse, WireError> {
    let reauthed = cheap_reauth(server, session, PASSPHRASE)?;
    let reauth = reauthed.reauth_token.0;
    let wrap_p = sync::keys::read_wrap_version(sync::keys::WrapKind::Passphrase, &reauthed.wrap_p.0).unwrap();
    let state = head(server, session)?;
    let new_epoch = state.key_epoch + 1;
    let snapshot = upload(server, session.reauthed(&reauth), &session.ip, new_epoch, state.head_seq, &[vec![9; 64]])?;
    let (wrap_p, wrap_r) = support::test_wraps(
        session.account_id,
        new_epoch,
        WrapVersion { version: wrap_p.version + 1, generation: wrap_p.generation },
        state.recovery_key.wrap_r_version + 1,
    );
    let body = RotateRequest {
        expected_epoch: state.key_epoch,
        new_epoch,
        reset: false,
        epoch_mark: state.key_epoch,
        wrap_p: Bytes(wrap_p),
        wrap_r: Bytes(wrap_r),
        recovery_auth_hash: Bytes(vec![0x22; 32]),
        snapshot_id: snapshot,
        registration_upload: None,
    };
    support::call(server, &transport::rotate(session.reauthed(&reauth), &body).unwrap(), &session.ip)
}

#[test]
fn after_a_rotation_ops_and_snapshots_of_the_old_epoch_are_refused() {
    everywhere(|server| {
        let phone = cheap_sign_up(server, "juan", PHONE_IP).unwrap();
        let tablet = support::cheap_login(server, "juan", PASSPHRASE, sync::wire::LoginIntent::SignIn, None, TABLET_IP)
            .unwrap()
            .0;
        append(server, &phone, 0, bodies(&ops(&phone, 1, 2))).unwrap();
        let no_reauth = upload(server, phone.auth(), PHONE_IP, 2, 2, &[vec![1; 64]]);
        assert_eq!(no_reauth, Err(WireError::ReauthRequired), "a new-epoch snapshot needs a re-auth");
        assert_eq!(rotate(server, &phone).unwrap().key_epoch, 2);
        assert_eq!(head(server, &tablet), Err(WireError::DeviceRevoked), "the rotation revokes every other device");
        let old = envelope(&phone, random_uuid(), 3, 1, BUCKET);
        assert_eq!(append(server, &phone, 2, vec![old]), Err(WireError::KeyEpochStale { key_epoch: 2 }));
        assert!(append(server, &phone, 2, vec![envelope(&phone, random_uuid(), 3, 2, BUCKET)]).is_ok());
        let stale = upload(server, phone.auth(), PHONE_IP, 1, 3, &[vec![1; 64]]);
        assert_eq!(stale, Err(WireError::KeyEpochStale { key_epoch: 2 }));
        let state = head(server, &phone).unwrap();
        assert_eq!((state.key_epoch, state.snapshot_base_seq), (2, 2));
        assert_eq!(
            pull(server, &phone, 1),
            Err(WireError::CursorCompacted { snapshot_id: state.snapshot_id, base_seq: 2 })
        );
    });
}

#[test]
fn quotas_stop_appends_and_a_device_over_quota_still_commits_the_snapshot_that_frees_space() {
    for backend in backends() {
        let mut server = Server::new(backend);
        server.host.limits.account_quota_bytes = 4 * 1_130;
        server.host.limits.max_snapshot_bytes = 10_000;
        let phone = cheap_sign_up(&server, "juan", PHONE_IP).unwrap();
        append(&server, &phone, 0, bodies(&ops(&phone, 1, 4))).unwrap();
        let over = append(&server, &phone, 4, bodies(&ops(&phone, 5, 1)));
        assert_eq!(over, Err(WireError::QuotaExceeded { limit_bytes: 4 * 1_130 }));
        let too_big = upload(&server, phone.auth(), PHONE_IP, 1, 4, &[vec![1; 10_001]]);
        assert_eq!(too_big, Err(WireError::TooLarge { limit: 10_000 }));
        let freeing = upload(&server, phone.auth(), PHONE_IP, 1, 4, &[vec![1; 3_000]]).unwrap();
        assert_eq!(
            commit(&server, &phone, freeing, None).unwrap().base_seq,
            4,
            "staged and committed while over quota"
        );
        assert!(append(&server, &phone, 4, bodies(&ops(&phone, 5, 1))).is_ok());
        server.host.limits.account_quota_bytes = 2_000;
        let still_over = upload(&server, phone.auth(), PHONE_IP, 1, 5, &[vec![2; 2_500]]).unwrap();
        let committed = commit(&server, &phone, still_over, Some(freeing));
        assert!(committed.is_ok(), "a commit that frees space is never refused, even if still over: {committed:?}");
        let refused = append(&server, &phone, 5, bodies(&ops(&phone, 6, 1)));
        assert_eq!(refused, Err(WireError::QuotaExceeded { limit_bytes: 2_000 }));
    }
}

#[test]
fn the_daily_op_limit_answers_rate_limited_until_the_next_day() {
    for backend in backends() {
        let mut server = Server::new(backend);
        server.host.limits.max_ops_per_day = 3;
        let phone = cheap_sign_up(&server, "juan", PHONE_IP).unwrap();
        append(&server, &phone, 0, bodies(&ops(&phone, 1, 2))).unwrap();
        let refused = append(&server, &phone, 2, bodies(&ops(&phone, 3, 2)));
        assert!(matches!(refused, Err(WireError::RateLimited { retry_after_s }) if retry_after_s > 0), "{refused:?}");
        server.host.advance(MS_PER_DAY);
        assert!(append(&server, &phone, 2, bodies(&ops(&phone, 3, 2))).is_ok());
    }
}

#[test]
fn a_pull_page_follows_the_cursor_and_says_when_there_is_more() {
    everywhere(|server| {
        let phone = cheap_sign_up(server, "juan", PHONE_IP).unwrap();
        append(server, &phone, 0, bodies(&ops(&phone, 1, 5))).unwrap();
        let page: sync::wire::PullResponse =
            support::call(server, &transport::pull(phone.auth(), 1, 2), PHONE_IP).unwrap();
        assert_eq!(page.ops.iter().map(|op| op.seq).collect::<Vec<_>>(), vec![2, 3]);
        assert!(page.more);
        assert_eq!(page.head_seq, 5);
        let last: sync::wire::PullResponse =
            support::call(server, &transport::pull(phone.auth(), 3, 10), PHONE_IP).unwrap();
        assert!(!last.more);
    });
}

#[test]
fn a_reset_rotation_needs_a_registration_upload_and_the_exact_new_epoch_within_the_jump() {
    everywhere(|server| {
        let phone = cheap_sign_up(server, "juan", PHONE_IP).unwrap();
        append(server, &phone, 0, bodies(&ops(&phone, 1, 2))).unwrap();
        let (resetting, finished) = support::cheap_login(
            server,
            "juan",
            PASSPHRASE,
            sync::wire::LoginIntent::Reset,
            Some(&phone.token),
            PHONE_IP,
        )
        .unwrap();
        let reauth = finished.reauth_token.unwrap().0;
        let auth = resetting.reauthed(&reauth);
        let upload_bytes = support::cheap_registration(server, "juan", PASSPHRASE, |request| {
            let body = sync::wire::PassphraseStartRequest { registration_request: Bytes(request) };
            support::call(server, &transport::passphrase_start(auth, &body).unwrap(), PHONE_IP)
        })
        .unwrap();
        let rotate = |new_epoch: u32, epoch_mark: u32, registration_upload: Option<Vec<u8>>| {
            let snapshot = upload(server, auth, PHONE_IP, new_epoch, 2, &[vec![3; 64]])?;
            let (wrap_p, wrap_r) =
                support::test_wraps(phone.account_id, new_epoch, WrapVersion { version: 2, generation: 2 }, 2);
            let body = RotateRequest {
                expected_epoch: 1,
                new_epoch,
                reset: true,
                epoch_mark,
                wrap_p: Bytes(wrap_p),
                wrap_r: Bytes(wrap_r),
                recovery_auth_hash: Bytes(vec![0x44; 32]),
                snapshot_id: snapshot,
                registration_upload: registration_upload.map(Bytes),
            };
            support::call::<RotateResponse>(server, &transport::rotate(auth, &body).unwrap(), PHONE_IP)
        };
        assert_eq!(rotate(5, 4, None), Err(WireError::malformed("registration_upload")));
        assert_eq!(rotate(6, 4, Some(upload_bytes.clone())), Err(WireError::malformed("new_epoch")), "above max + 1");
        assert_eq!(
            rotate(18, 17, Some(upload_bytes.clone())),
            Err(WireError::KeyEpochStale { key_epoch: 1 }),
            "beyond the jump"
        );
        assert_eq!(rotate(5, 4, Some(upload_bytes)).unwrap().key_epoch, 5);
        assert_eq!(head(server, &resetting).unwrap().head_seq, 2, "seqs continue from the server's head");
        assert_eq!(head(server, &phone), Err(WireError::DeviceRevoked), "every other device is revoked");
    });
}
