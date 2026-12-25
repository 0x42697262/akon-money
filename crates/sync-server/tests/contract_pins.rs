//! §19.3: the security checks phase 4's gate A showed no test pinned (its mutants M10, M11, M12,
//! M14b, M21, M24, M26, M32, M37, M38, M40, M42, M44 and M53), each against both storages.
#![allow(clippy::unwrap_used, clippy::expect_used, clippy::indexing_slicing)]

mod support;

use support::{
    append, backends, call, call_empty, cheap_finalization, cheap_login, cheap_login_start, cheap_reauth,
    cheap_registration, cheap_sign_up, device_info, envelope, random_uuid, test_wraps, upload, Server, Session,
    OUTSIDER_IP, PASSPHRASE, PHONE_IP, TABLET_IP,
};
use sync::keys::WrapVersion;
use sync::transport::{self, Auth, HttpRequest, Method};
use sync::wire::{
    Bytes, CommitSnapshotRequest, LoginFinishRequest, LoginIntent, PassphraseStartRequest, ReauthFinishRequest,
    ReauthStartRequest, RecoveryFinishRequest, RecoveryIntent, RecoveryStartRequest, RegisterFinishRequest,
    RegisterFinishResponse, RegisterStartRequest, StageSnapshotRequest, StageSnapshotResponse, WireError,
};
use sync_server::constants::{LOGIN_RATE, MAX_REQUEST_BODY_BYTES, REGISTER_RATE, SNAPSHOT_STAGING_TTL_MS};

const WRONG: &str = "not the passphrase at all, sorry";
const BUCKET: usize = 1_024;

fn each(test: impl Fn(&Server)) {
    for backend in backends() {
        test(&Server::new(backend));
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
    each(|server| {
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
    each(|server| {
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
    each(|server| {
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
    each(|server| {
        let phone = cheap_sign_up(server, "juan", PHONE_IP).unwrap();
        let tablet = sign_in(server, TABLET_IP);
        let borrowed = envelope(&tablet, random_uuid(), 1, 1, BUCKET);
        assert_eq!(append(server, &phone, 0, vec![borrowed]), Err(WireError::malformed("envelopes")));
    });
}

#[test]
fn a_staged_snapshot_belongs_to_its_device_and_is_not_readable_before_it_commits() {
    each(|server| {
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
    each(|server| {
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
    each(|server| {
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
    each(|server| {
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
    each(|server| {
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
