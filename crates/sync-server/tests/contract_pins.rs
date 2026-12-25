//! §19.3: the security checks phase 4's gate A showed no test pinned (its mutants M10, M11, M12,
//! M14b, M21, M24, M26, M32, M37, M38, M40, M42, M44 and M53), each against both storages.
#![allow(clippy::unwrap_used, clippy::expect_used, clippy::indexing_slicing)]

mod support;

use support::{
    append, backends, call, call_empty, cheap_finalization, cheap_login, cheap_login_start, cheap_reauth,
    cheap_registration, cheap_sign_up, device_info, envelope, random_uuid, test_wraps, upload, Server, Session,
    LAPTOP_IP, OUTSIDER_IP, PASSPHRASE, PHONE_IP, TABLET_IP,
};
use sync::keys::WrapVersion;
use sync::transport::{self, Auth, HttpRequest, Method};
use sync::wire::{
    Bytes, CommitSnapshotRequest, LoginFinishRequest, LoginIntent, PassphraseStartRequest, ReauthFinishRequest,
    ReauthStartRequest, RecoveryFinishRequest, RecoveryIntent, RecoveryStartRequest, RegisterFinishRequest,
    RegisterFinishResponse, RegisterStartRequest, StageSnapshotRequest, StageSnapshotResponse, WireError,
};
use sync_server::constants::{
    LOGIN_RATE, MAX_REQUEST_BODY_BYTES, REAUTH_TTL_MS, RECOVERY_RATE, REGISTER_RATE, SNAPSHOT_STAGING_TTL_MS,
};
use sync_server::directory::{name_object, DirectoryAnswer, DirectoryCall};
use sync_server::gateway::Host;
use sync_server::local::block_on;

const WRONG: &str = "not the passphrase at all, sorry";
const BUCKET: usize = 1_024;

fn each(test: impl Fn(&Server)) {
    for backend in backends() {
        test(&Server::new(backend));
    }
}

/// Also on the Worker under `wrangler dev` when `AKON_SYNC_WORKER` is set (clock-free cases only).
fn everywhere(test: impl Fn(&Server)) {
    for server in support::servers_everywhere() {
        test(&server);
    }
}

fn sign_in(server: &Server, ip: &str) -> Session {
    cheap_login(server, "juan", PASSPHRASE, LoginIntent::SignIn, None, ip).unwrap().0
}

fn stage(
    server: &Server,
    session: &Session,
    chunk_count: u32,
    total_bytes: u64,
) -> Result<StageSnapshotResponse, WireError> {
    let body = StageSnapshotRequest { key_epoch: 1, base_seq: 0, chunk_count, total_bytes };
    call(server, &transport::stage_snapshot(session.auth(), &body).unwrap(), &session.ip)
}

#[test]
fn a_random_prior_device_token_still_counts_in_the_name_and_address_buckets() {
    everywhere(|server| {
        cheap_sign_up(server, "juan", PHONE_IP).unwrap();
        for attempt in 0..LOGIN_RATE {
            cheap_login_start(server, "juan", WRONG, LoginIntent::SignIn, None, &format!("198.51.100.{attempt}"))
                .unwrap();
        }
        let random = random_uuid().as_bytes().repeat(2);
        let login = cheap_login_start(server, "juan", WRONG, LoginIntent::Reset, Some(&random), OUTSIDER_IP);
        assert!(matches!(login, Err(WireError::RateLimited { .. })), "a made-up prior token: {:?}", login.err());
        let body = RecoveryStartRequest {
            account_name: "juan".into(),
            recovery_auth: Bytes(vec![0x33; 32]),
            intent: RecoveryIntent::Reset,
            prior_device_token: Some(Bytes(random)),
        };
        let recovery =
            call::<sync::wire::RecoveryStartResponse>(server, &transport::recovery_start(&body).unwrap(), OUTSIDER_IP);
        assert!(matches!(recovery, Err(WireError::RateLimited { .. })), "{:?}", recovery.err());
    });
}

#[test]
fn unknown_names_get_distinct_stand_in_ids_that_are_stable_and_never_nil() {
    everywhere(|server| {
        let prefix = |name: &str| {
            let (_, answer) = cheap_login_start(server, name, WRONG, LoginIntent::SignIn, None, OUTSIDER_IP).unwrap();
            answer.login_id.0[..16].to_vec()
        };
        let (first, again, other) = (prefix("nobody-a"), prefix("nobody-a"), prefix("nobody-b"));
        assert_eq!(first, again, "stable per name");
        assert_ne!(first, other, "a constant id would tell unknown names apart from real ones");
        assert_ne!(first, vec![0; 16]);
    });
}

#[test]
fn staged_chunks_never_add_up_to_more_than_the_staged_total() {
    everywhere(|server| {
        let phone = cheap_sign_up(server, "juan", PHONE_IP).unwrap();
        let staged = stage(server, &phone, 2, 100).unwrap();
        call_empty(server, &transport::put_chunk(phone.auth(), staged.snapshot_id, 0, &[1; 80]), PHONE_IP).unwrap();
        let over = call_empty(server, &transport::put_chunk(phone.auth(), staged.snapshot_id, 1, &[2; 80]), PHONE_IP);
        assert_eq!(over, Err(WireError::TooLarge { limit: 100 }));
    });
}

#[test]
fn an_uncommitted_stage_expires_after_the_staging_ttl() {
    each(|server| {
        let phone = cheap_sign_up(server, "juan", PHONE_IP).unwrap();
        let staged = stage(server, &phone, 1, 64).unwrap();
        server.host.advance(SNAPSHOT_STAGING_TTL_MS);
        let late = call_empty(server, &transport::put_chunk(phone.auth(), staged.snapshot_id, 0, &[1; 64]), PHONE_IP);
        assert_eq!(late, Err(WireError::NotFound));
    });
}

#[test]
fn an_envelope_of_another_device_of_the_same_account_is_refused() {
    everywhere(|server| {
        let phone = cheap_sign_up(server, "juan", PHONE_IP).unwrap();
        let tablet = sign_in(server, TABLET_IP);
        let borrowed = envelope(&tablet, random_uuid(), 1, 1, BUCKET);
        assert_eq!(append(server, &phone, 0, vec![borrowed]), Err(WireError::malformed("envelopes")));
    });
}

#[test]
fn a_staged_snapshot_belongs_to_its_device_and_is_not_readable_before_it_commits() {
    everywhere(|server| {
        let phone = cheap_sign_up(server, "juan", PHONE_IP).unwrap();
        let tablet = sign_in(server, TABLET_IP);
        let staged = upload(server, phone.auth(), PHONE_IP, 1, 0, &[vec![5; 64]]).unwrap();
        let fill = call_empty(server, &transport::put_chunk(tablet.auth(), staged, 0, &[6; 64]), TABLET_IP);
        assert_eq!(fill, Err(WireError::NotFound), "another device fills the stage");
        let body = CommitSnapshotRequest { prev_snapshot_id: sync_server::Uuid::nil() };
        let commit = call::<sync::wire::CommitSnapshotResponse>(
            server,
            &transport::commit_snapshot(tablet.auth(), staged, &body).unwrap(),
            TABLET_IP,
        );
        assert_eq!(commit.err(), Some(WireError::NotFound), "another device commits the stage");
        let read = support::call_bytes(server, &transport::get_chunk(phone.auth(), staged, 0), PHONE_IP);
        assert_eq!(read, Err(WireError::NotFound), "a staged chunk is read by id");
    });
}

#[test]
fn register_finish_counts_in_its_own_address_bucket() {
    everywhere(|server| {
        let finish = |name: &str, start_ip: &str| {
            let upload = cheap_registration(server, name, PASSPHRASE, |request| {
                let body = RegisterStartRequest { account_name: name.into(), registration_request: Bytes(request) };
                call(server, &transport::register_start(&body).unwrap(), start_ip)
            })?;
            let account_id = random_uuid();
            let (wrap_p, wrap_r) = test_wraps(account_id, 1, WrapVersion { version: 1, generation: 1 }, 1);
            let body = RegisterFinishRequest {
                account_id,
                account_name: name.into(),
                registration_upload: Bytes(upload),
                wrap_p: Bytes(wrap_p),
                wrap_r: Bytes(wrap_r),
                recovery_auth_hash: Bytes(vec![0x11; 32]),
                ksf_version: 1,
                device: device_info(random_uuid()),
            };
            call::<RegisterFinishResponse>(server, &transport::register_finish(&body).unwrap(), OUTSIDER_IP)
        };
        for index in 0..REGISTER_RATE {
            finish(&format!("person{index}"), &format!("192.0.2.{index}")).unwrap();
        }
        let limited = finish("one-more", "192.0.2.200");
        assert!(matches!(limited, Err(WireError::RateLimited { .. })), "{:?}", limited.err());
    });
}

#[test]
fn a_body_over_the_request_limit_is_refused_before_it_is_parsed() {
    everywhere(|server| {
        let phone = cheap_sign_up(server, "juan", PHONE_IP).unwrap();
        let mut request: HttpRequest = transport::head(phone.auth());
        request.method = Method::Post;
        request.path = sync::wire::path::OPS.to_string();
        request.body = vec![b' '; MAX_REQUEST_BODY_BYTES + 1];
        let answer = call::<serde_json::Value>(server, &request, PHONE_IP);
        assert_eq!(answer.err(), Some(WireError::TooLarge { limit: MAX_REQUEST_BODY_BYTES as u64 }));
    });
}

#[test]
fn a_reauth_token_is_never_a_recovery_token() {
    everywhere(|server| {
        let phone = cheap_sign_up(server, "juan", PHONE_IP).unwrap();
        let reauth = cheap_reauth(server, &phone, PASSPHRASE).unwrap().reauth_token.0;
        let start = PassphraseStartRequest { registration_request: Bytes(vec![0; 32]) };
        let request = transport::passphrase_start_for_recovery(phone.account_id, &reauth, &start).unwrap();
        assert_eq!(call::<serde_json::Value>(server, &request, PHONE_IP).err(), Some(WireError::Unauthenticated));
        let body =
            RecoveryFinishRequest { registration_upload: None, wrap_p: None, device: device_info(random_uuid()) };
        let auth = Auth::Recovery { account_id: phone.account_id, recovery_token: &reauth };
        let finish = call::<serde_json::Value>(server, &transport::recovery_finish(auth, &body).unwrap(), PHONE_IP);
        assert_eq!(finish.err(), Some(WireError::Unauthenticated));
    });
}

#[test]
fn a_login_id_finishes_once_and_only_for_its_own_purpose() {
    everywhere(|server| {
        let phone = cheap_sign_up(server, "juan", PHONE_IP).unwrap();
        let (state, started) =
            cheap_login_start(server, "juan", PASSPHRASE, LoginIntent::SignIn, None, TABLET_IP).unwrap();
        let finalization = cheap_finalization(server, state, &started).unwrap();
        let finish = |login_id: &Bytes, finalization: &[u8]| {
            let body = LoginFinishRequest {
                login_id: login_id.clone(),
                credential_finalization: Bytes(finalization.to_vec()),
                device: device_info(random_uuid()),
            };
            call::<sync::wire::LoginFinishResponse>(server, &transport::login_finish(&body).unwrap(), TABLET_IP)
        };
        let reauth_finish = |login_id: &Bytes, finalization: &[u8]| {
            let body = ReauthFinishRequest {
                login_id: login_id.clone(),
                credential_finalization: Bytes(finalization.to_vec()),
            };
            call::<sync::wire::ReauthFinishResponse>(
                server,
                &transport::reauth_finish(phone.auth(), &body).unwrap(),
                PHONE_IP,
            )
        };
        assert_eq!(
            reauth_finish(&started.login_id, &finalization).err(),
            Some(WireError::LoginFailed),
            "sign-in at reauth"
        );
        let (state, started) =
            cheap_login_start(server, "juan", PASSPHRASE, LoginIntent::SignIn, None, TABLET_IP).unwrap();
        let finalization = cheap_finalization(server, state, &started).unwrap();
        assert!(finish(&started.login_id, &finalization).is_ok());
        assert_eq!(finish(&started.login_id, &finalization).err(), Some(WireError::LoginFailed), "a replay");
        let (state, request) =
            sync::opaque::login_start_with::<opaque_ke::ksf::Identity, _>(&mut rand_core::OsRng, PASSPHRASE.as_bytes())
                .unwrap();
        let body = ReauthStartRequest { credential_request: Bytes(request) };
        let reauth_started: sync::wire::LoginStartResponse =
            call(server, &transport::reauth_start(phone.auth(), &body).unwrap(), PHONE_IP).unwrap();
        let finalization =
            cheap_finalization(server, support::opaque_login::State(state, PASSPHRASE.into()), &reauth_started)
                .unwrap();
        assert_eq!(
            finish(&reauth_started.login_id, &finalization).err(),
            Some(WireError::LoginFailed),
            "reauth at login"
        );
    });
}

// Gate B (L2): the rules its surviving mutants M09, M10, M13, M15 and M20 showed unpinned.

fn op_of(session: &Session, device_seq: u64, bucket: usize) -> (sync_server::Uuid, Vec<u8>) {
    let op_id = random_uuid();
    (op_id, envelope(session, op_id, device_seq, 1, bucket))
}

#[test]
fn a_retry_of_the_highest_compacted_op_is_answered_compacted() {
    everywhere(|server| {
        let phone = cheap_sign_up(server, "juan", PHONE_IP).unwrap();
        let ops: Vec<_> = (1..=3).map(|seq| op_of(&phone, seq, BUCKET)).collect();
        append(server, &phone, 0, ops.iter().map(|(_, bytes)| bytes.clone()).collect()).unwrap();
        let staged = upload(server, phone.auth(), PHONE_IP, 1, 3, &[vec![1; 64]]).unwrap();
        support::commit(server, &phone, staged, None).unwrap();
        let (last_id, last) = ops[2].clone();
        let retried = append(server, &phone, 3, vec![last]).unwrap();
        let expected = sync::wire::Accepted { op_id: last_id, seq: None, duplicate: true, compacted: true };
        assert_eq!(retried.accepted, vec![expected], "a lost ack of the last op, then a compaction, then the retry");
    });
}

#[test]
fn the_same_op_id_twice_in_one_batch_is_a_conflict_and_stores_nothing() {
    everywhere(|server| {
        let phone = cheap_sign_up(server, "juan", PHONE_IP).unwrap();
        let op_id = random_uuid();
        let batch = vec![envelope(&phone, op_id, 1, 1, BUCKET), envelope(&phone, op_id, 2, 1, BUCKET)];
        assert_eq!(append(server, &phone, 0, batch), Err(WireError::DeviceSeqConflict { device_seq: 2 }));
        assert_eq!(support::head(server, &phone).unwrap().head_seq, 0);
    });
}

#[test]
fn a_snapshot_staged_for_the_next_epoch_commits_only_through_a_rotation() {
    everywhere(|server| {
        let phone = cheap_sign_up(server, "juan", PHONE_IP).unwrap();
        let reauth = cheap_reauth(server, &phone, PASSPHRASE).unwrap().reauth_token.0;
        let staged = upload(server, phone.reauthed(&reauth), PHONE_IP, 2, 0, &[vec![2; 64]]).unwrap();
        assert_eq!(
            support::commit(server, &phone, staged, None),
            Err(WireError::SnapshotConflict { snapshot_id: None, base_seq: 0 })
        );
        assert_eq!(support::head(server, &phone).unwrap().key_epoch, 1);
    });
}

#[test]
fn a_rotation_snapshot_must_sit_at_the_head() {
    everywhere(|server| {
        let phone = cheap_sign_up(server, "juan", PHONE_IP).unwrap();
        let ops: Vec<_> = (1..=2).map(|seq| op_of(&phone, seq, BUCKET).1).collect();
        append(server, &phone, 0, ops).unwrap();
        let reauthed = cheap_reauth(server, &phone, PASSPHRASE).unwrap();
        let reauth = reauthed.reauth_token.0;
        let below = upload(server, phone.reauthed(&reauth), PHONE_IP, 2, 1, &[vec![3; 64]]).unwrap();
        let (wrap_p, wrap_r) = test_wraps(phone.account_id, 2, WrapVersion { version: 2, generation: 1 }, 2);
        let body = sync::wire::RotateRequest {
            expected_epoch: 1,
            new_epoch: 2,
            reset: false,
            epoch_mark: 1,
            wrap_p: Bytes(wrap_p),
            wrap_r: Bytes(wrap_r),
            recovery_auth_hash: Bytes(vec![4; 32]),
            snapshot_id: below,
            registration_upload: None,
        };
        let rotated = call::<sync::wire::RotateResponse>(
            server,
            &transport::rotate(phone.reauthed(&reauth), &body).unwrap(),
            PHONE_IP,
        );
        assert_eq!(rotated.err(), Some(WireError::SnapshotConflict { snapshot_id: None, base_seq: 0 }));
        assert_eq!(support::head(server, &phone).unwrap().key_epoch, 1, "old-epoch ops above the base would stay");
    });
}

#[test]
fn a_pull_page_ends_at_the_byte_cap_and_says_there_is_more() {
    everywhere(|server| {
        let phone = cheap_sign_up(server, "juan", PHONE_IP).unwrap();
        let largest = sync::constants::MAX_OP_PLAINTEXT_BYTES;
        let per_batch = sync_server::constants::MAX_BATCH_BYTES / (largest + 64);
        let total = sync_server::constants::PULL_PAGE_MAX_BYTES / largest + per_batch;
        let mut seq = 0u64;
        while (seq as usize) < total {
            let count = per_batch.min(total - seq as usize) as u64;
            let batch: Vec<_> =
                (seq + 1..=seq + count).map(|device_seq| op_of(&phone, device_seq, largest).1).collect();
            append(server, &phone, seq, batch).unwrap();
            seq += count;
        }
        let page = support::pull(server, &phone, 0).unwrap();
        let bytes: usize = page.ops.iter().map(|op| op.envelope.0.len()).sum();
        assert!(page.more, "{} of {total} ops on the first page", page.ops.len());
        assert!(page.ops.len() < total);
        assert!(bytes <= sync_server::constants::PULL_PAGE_MAX_BYTES, "{bytes} bytes");
    });
}

// Round 3 (gate A M1, L1, L2, L3; gate B L3).

fn recovery_attempt(server: &Server, name: &str, ip: &str, prior: Option<&[u8]>) -> Result<(), WireError> {
    let body = RecoveryStartRequest {
        account_name: name.into(),
        recovery_auth: Bytes(vec![0x33; 32]),
        intent: RecoveryIntent::Recover,
        prior_device_token: prior.map(|token| Bytes(token.to_vec())),
    };
    call::<sync::wire::RecoveryStartResponse>(server, &transport::recovery_start(&body).unwrap(), ip).map(|_| ())
}

/// A name other than `name` that the name role keeps in the same object.
fn same_shard_as(name: &str) -> String {
    (0..)
        .map(|index| format!("outsider{index}"))
        .find(|other| other != name && name_object(other) == name_object(name))
        .unwrap()
}

#[test]
fn a_name_s_exhausted_buckets_never_hold_up_another_name_of_the_same_shard() {
    each(|server| {
        cheap_sign_up(server, "juan", PHONE_IP).unwrap();
        let outsider = same_shard_as("juan");
        for attempt in 0..RECOVERY_RATE {
            let ip = format!("198.51.100.{attempt}");
            assert_eq!(recovery_attempt(server, &outsider, &ip, None), Err(WireError::RecoveryFailed));
        }
        for attempt in RECOVERY_RATE..LOGIN_RATE {
            let ip = format!("198.51.100.{attempt}");
            support::cheap_login_start(server, &outsider, WRONG, LoginIntent::SignIn, None, &ip).unwrap();
        }
        let limited = recovery_attempt(server, &outsider, "198.51.100.200", None);
        assert!(matches!(limited, Err(WireError::RateLimited { .. })), "the outsider's name is limited: {limited:?}");
        assert!(
            cheap_login(server, "juan", PASSPHRASE, LoginIntent::SignIn, None, TABLET_IP).is_ok(),
            "a name of the same shard still signs in"
        );
        assert_eq!(
            recovery_attempt(server, "juan", "203.0.113.99", None),
            Err(WireError::RecoveryFailed),
            "and still reaches its recovery check"
        );
    });
}

#[test]
fn a_bound_token_that_is_no_device_token_still_counts_in_the_name_and_address_buckets() {
    everywhere(|server| {
        let phone = cheap_sign_up(server, "juan", PHONE_IP).unwrap();
        let reauth = cheap_reauth(server, &phone, PASSPHRASE).unwrap().reauth_token.0;
        for attempt in 0..LOGIN_RATE {
            cheap_login_start(server, "juan", WRONG, LoginIntent::SignIn, None, &format!("198.51.100.{attempt}"))
                .unwrap();
        }
        let login = cheap_login_start(server, "juan", WRONG, LoginIntent::Reset, Some(&reauth), OUTSIDER_IP);
        assert!(
            matches!(login, Err(WireError::RateLimited { .. })),
            "a reauth token as the prior token: {:?}",
            login.err()
        );
        let recovery = recovery_attempt(server, "juan", OUTSIDER_IP, Some(&reauth));
        assert!(matches!(recovery, Err(WireError::RateLimited { .. })), "{recovery:?}");
    });
}

#[test]
fn a_real_token_of_one_account_never_reaches_another_account() {
    each(|server| {
        let juan = cheap_sign_up(server, "juan", PHONE_IP).unwrap();
        let maria = cheap_sign_up(server, "maria", TABLET_IP).unwrap();
        let reauth = cheap_reauth(server, &juan, PASSPHRASE).unwrap().reauth_token.0;
        let calls = server.host.account_calls();
        let borrowed = Auth::Device { account_id: maria.account_id, device_token: &juan.token };
        assert_eq!(
            call::<serde_json::Value>(server, &transport::head(borrowed), PHONE_IP).err(),
            Some(WireError::Unauthenticated)
        );
        let foreign_reauth =
            Auth::Reauth { account_id: maria.account_id, device_token: &maria.token, reauth_token: &reauth };
        let revoke = call_empty(server, &transport::revoke_device(foreign_reauth, juan.device_id), TABLET_IP);
        assert_eq!(revoke, Err(WireError::ReauthRequired));
        let made_up = random_uuid().as_bytes().repeat(2);
        let forged = Auth::Reauth { account_id: maria.account_id, device_token: &maria.token, reauth_token: &made_up };
        let revoke = call_empty(server, &transport::revoke_device(forged, juan.device_id), TABLET_IP);
        assert_eq!(revoke, Err(WireError::ReauthRequired));
        assert_eq!(server.host.account_calls(), calls, "the Worker refuses each before any account is called");
    });
}

#[test]
fn a_host_gives_an_absent_account_no_storage_for_any_call_but_a_registration() {
    each(|server| {
        let absent = random_uuid();
        let calls = [
            sync_server::account::AccountCall::Exists,
            sync_server::account::AccountCall::PriorToken { token: Bytes(vec![1; 32]) },
            sync_server::account::AccountCall::Alarm,
        ];
        for call in calls {
            let _answer = block_on(server.host.account(absent, call)).unwrap();
        }
        assert_eq!(server.host.account_objects(), 0);
    });
}

#[test]
fn a_host_opens_no_storage_at_all_for_an_absent_account() {
    each(|server| {
        let absent = random_uuid();
        let opened = server.host.storage_opened();
        for call in [sync_server::account::AccountCall::Exists, sync_server::account::AccountCall::Alarm] {
            let _answer = block_on(server.host.account(absent, call)).unwrap();
        }
        assert_eq!(server.host.storage_opened(), opened, "not even for the length of one call");
    });
}

#[test]
fn a_recovery_by_a_name_pointed_at_another_account_fails_even_with_that_account_s_recovery_key() {
    use sha2::{Digest, Sha256};
    each(|server| {
        let auth = [0x5a; 32];
        let upload = cheap_registration(server, "juan", PASSPHRASE, |request| {
            let body = RegisterStartRequest { account_name: "juan".into(), registration_request: Bytes(request) };
            call(server, &transport::register_start(&body).unwrap(), PHONE_IP)
        })
        .unwrap();
        let account_id = random_uuid();
        let (wrap_p, wrap_r) = test_wraps(account_id, 1, WrapVersion { version: 1, generation: 1 }, 1);
        let body = RegisterFinishRequest {
            account_id,
            account_name: "juan".into(),
            registration_upload: Bytes(upload),
            wrap_p: Bytes(wrap_p),
            wrap_r: Bytes(wrap_r),
            recovery_auth_hash: Bytes(Sha256::digest(auth).to_vec()),
            ksf_version: 1,
            device: device_info(random_uuid()),
        };
        call::<RegisterFinishResponse>(server, &transport::register_finish(&body).unwrap(), PHONE_IP).unwrap();
        let claim = DirectoryCall::Claim {
            account_name: "alias-name".into(),
            account_id,
            replacing: None,
            holder_deleted: false,
        };
        block_on(server.host.directory(&name_object("alias-name"), claim)).unwrap().unwrap();
        let recover = |name: &str| {
            let body = RecoveryStartRequest {
                account_name: name.into(),
                recovery_auth: Bytes(auth.to_vec()),
                intent: RecoveryIntent::Recover,
                prior_device_token: None,
            };
            call::<sync::wire::RecoveryStartResponse>(server, &transport::recovery_start(&body).unwrap(), TABLET_IP)
        };
        assert!(recover("juan").is_ok(), "the key works under the account's own name");
        assert_eq!(recover("alias-name").err(), Some(WireError::RecoveryFailed), "and under no other");
    });
}

#[test]
fn a_name_pointed_at_another_account_logs_in_and_recovers_nothing() {
    each(|server| {
        let juan = cheap_sign_up(server, "juan", PHONE_IP).unwrap();
        let claim = DirectoryCall::Claim {
            account_name: "alias-name".into(),
            account_id: juan.account_id,
            replacing: None,
            holder_deleted: false,
        };
        block_on(server.host.directory(&name_object("alias-name"), claim)).unwrap().unwrap();
        let (state, started) =
            cheap_login_start(server, "alias-name", PASSPHRASE, LoginIntent::SignIn, None, TABLET_IP).unwrap();
        let finalization = cheap_finalization(server, state, &started).unwrap_or_else(|| vec![0; 64]);
        let calls = server.host.account_calls();
        let body = sync::wire::LoginFinishRequest {
            login_id: started.login_id,
            credential_finalization: Bytes(finalization),
            device: device_info(random_uuid()),
        };
        let finished =
            call::<sync::wire::LoginFinishResponse>(server, &transport::login_finish(&body).unwrap(), TABLET_IP);
        assert_eq!(finished.err(), Some(WireError::LoginFailed));
        assert_eq!(
            server.host.account_calls(),
            calls,
            "the alias got the stand-in login, which never reaches an account"
        );
        let body = RecoveryStartRequest {
            account_name: "alias-name".into(),
            recovery_auth: Bytes(vec![0x11; 32]),
            intent: RecoveryIntent::Recover,
            prior_device_token: None,
        };
        let recovered =
            call::<sync::wire::RecoveryStartResponse>(server, &transport::recovery_start(&body).unwrap(), TABLET_IP);
        assert_eq!(recovered.err(), Some(WireError::RecoveryFailed), "juan's recovery hash under another name");
    });
}

#[test]
fn a_registration_naming_an_existing_account_never_keeps_the_new_name() {
    each(|server| {
        let juan = cheap_sign_up(server, "juan", PHONE_IP).unwrap();
        let upload = cheap_registration(server, "alias-name", PASSPHRASE, |request| {
            let body = RegisterStartRequest { account_name: "alias-name".into(), registration_request: Bytes(request) };
            call(server, &transport::register_start(&body).unwrap(), OUTSIDER_IP)
        })
        .unwrap();
        let (wrap_p, wrap_r) = test_wraps(juan.account_id, 1, WrapVersion { version: 1, generation: 1 }, 1);
        let body = RegisterFinishRequest {
            account_id: juan.account_id,
            account_name: "alias-name".into(),
            registration_upload: Bytes(upload),
            wrap_p: Bytes(wrap_p),
            wrap_r: Bytes(wrap_r),
            recovery_auth_hash: Bytes(vec![0x11; 32]),
            ksf_version: 1,
            device: device_info(random_uuid()),
        };
        let aliased = call::<RegisterFinishResponse>(server, &transport::register_finish(&body).unwrap(), OUTSIDER_IP);
        assert!(aliased.is_err());
        let lookup = DirectoryCall::Lookup { account_name: "alias-name".into() };
        let holder = block_on(server.host.directory(&name_object("alias-name"), lookup)).unwrap().unwrap();
        assert_eq!(holder, DirectoryAnswer::Holder { account_id: None }, "the name is not left pointing at juan");
        assert!(cheap_sign_up(server, "alias-name", LAPTOP_IP).is_ok(), "an honest registration gets the name");
        let retried = call::<RegisterFinishResponse>(
            server,
            &transport::register_finish(&RegisterFinishRequest { account_name: "juan".into(), ..body }).unwrap(),
            PHONE_IP,
        );
        assert!(retried.is_err(), "a retried registration of an existing account");
        let lookup = DirectoryCall::Lookup { account_name: "juan".into() };
        let holder = block_on(server.host.directory(&name_object("juan"), lookup)).unwrap().unwrap();
        assert_eq!(holder, DirectoryAnswer::Holder { account_id: Some(juan.account_id) }, "keeps its own name");
    });
}

#[test]
fn a_claim_renewed_by_its_own_account_is_young_again() {
    each(|server| {
        let first = random_uuid();
        let claim = |account_id, replacing| DirectoryCall::Claim {
            account_name: "juan".into(),
            account_id,
            replacing,
            holder_deleted: false,
        };
        block_on(server.host.directory(&name_object("juan"), claim(first, None))).unwrap().unwrap();
        server.host.advance(REAUTH_TTL_MS - 1);
        block_on(server.host.directory(&name_object("juan"), claim(first, None))).unwrap().unwrap();
        server.host.advance(2);
        let other = block_on(server.host.directory(&name_object("juan"), claim(random_uuid(), Some(first))));
        assert_eq!(
            other.unwrap().unwrap(),
            DirectoryAnswer::Taken { account_id: first },
            "a renewed claim is 2 ms old"
        );
    });
}

#[test]
fn a_login_older_than_reauth_ttl_cannot_finish() {
    each(|server| {
        cheap_sign_up(server, "juan", PHONE_IP).unwrap();
        let (state, started) =
            cheap_login_start(server, "juan", PASSPHRASE, LoginIntent::SignIn, None, TABLET_IP).unwrap();
        let finalization = cheap_finalization(server, state, &started).unwrap();
        server.host.advance(REAUTH_TTL_MS);
        let body = sync::wire::LoginFinishRequest {
            login_id: started.login_id,
            credential_finalization: Bytes(finalization),
            device: device_info(random_uuid()),
        };
        let finished =
            call::<sync::wire::LoginFinishResponse>(server, &transport::login_finish(&body).unwrap(), TABLET_IP);
        assert_eq!(finished.err(), Some(WireError::LoginFailed));
    });
}

#[test]
fn a_reauth_older_than_reauth_ttl_cannot_finish() {
    each(|server| {
        let phone = cheap_sign_up(server, "juan", PHONE_IP).unwrap();
        let (state, request) =
            sync::opaque::login_start_with::<opaque_ke::ksf::Identity, _>(&mut rand_core::OsRng, PASSPHRASE.as_bytes())
                .unwrap();
        let body = ReauthStartRequest { credential_request: Bytes(request) };
        let started: sync::wire::LoginStartResponse =
            call(server, &transport::reauth_start(phone.auth(), &body).unwrap(), PHONE_IP).unwrap();
        let finalization =
            cheap_finalization(server, support::opaque_login::State(state, PASSPHRASE.into()), &started).unwrap();
        server.host.advance(REAUTH_TTL_MS);
        let body = ReauthFinishRequest { login_id: started.login_id, credential_finalization: Bytes(finalization) };
        let finished = call::<sync::wire::ReauthFinishResponse>(
            server,
            &transport::reauth_finish(phone.auth(), &body).unwrap(),
            PHONE_IP,
        );
        assert_eq!(finished.err(), Some(WireError::LoginFailed));
    });
}
