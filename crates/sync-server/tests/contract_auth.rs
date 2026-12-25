//! §19.3: accounts, devices and tokens, re-auth, rate limits, dummy records, the recovery-key
//! state and deletion, through the HTTP request and response types against both storages.
#![allow(clippy::unwrap_used, clippy::expect_used, clippy::indexing_slicing)]

mod support;

use support::{
    backends, call, call_empty, cheap_finalization, cheap_login, cheap_login_start, cheap_reauth, cheap_sign_up,
    device_info, head, random_uuid, Server, Session, LAPTOP_IP, OUTSIDER_IP, PASSPHRASE, PHONE_IP, TABLET_IP,
};
use sync::keys::{read_wrap_version, WrapKind, WrapVersion};
use sync::transport::{self, Auth};
use sync::wire::{
    Bytes, DevicesResponse, LoginFinishRequest, LoginIntent, PassphraseRequest, PassphraseStartRequest, RecoveryIntent,
    RecoveryKeyConfirmRequest, RecoveryKeyRequest, RecoveryStartRequest, RegisterStartRequest, WireError,
};
use sync_server::constants::{
    DELETED_ACCOUNT_NOTICE_DAYS, DEVICE_ACTIVATION_TTL_MS, LOGIN_RATE, MAX_DEVICES, MS_PER_DAY, MS_PER_MINUTE,
    MS_PER_SECOND, REAUTH_DELAY_MAX_S, REAUTH_FAILS_BEFORE_DELAY, REAUTH_RATE, REAUTH_TTL_MS, RECOVERY_RATE,
    REGISTER_RATE,
};

const WRONG: &str = "not the passphrase at all, sorry";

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

fn devices(server: &Server, session: &Session) -> Result<DevicesResponse, WireError> {
    call(server, &transport::devices(session.auth()), &session.ip)
}

fn sign_in(server: &Server, ip: &str) -> Session {
    cheap_login(server, "juan", PASSPHRASE, LoginIntent::SignIn, None, ip).unwrap().0
}

fn login_attempt(server: &Server, name: &str, ip: &str) -> Result<(), WireError> {
    cheap_login_start(server, name, WRONG, LoginIntent::SignIn, None, ip).map(|_| ())
}

#[test]
fn privileged_actions_need_a_fresh_reauth_and_a_device_signs_itself_out_with_its_token() {
    each(|server| {
        let phone = cheap_sign_up(server, "juan", PHONE_IP).unwrap();
        let tablet = sign_in(server, TABLET_IP);
        let auth = phone.auth();
        let snapshot = sync::wire::StageSnapshotRequest { key_epoch: 2, base_seq: 0, chunk_count: 1, total_bytes: 64 };
        let (wrap_p, wrap_r) = support::test_wraps(phone.account_id, 1, WrapVersion { version: 2, generation: 2 }, 2);
        let rotate = sync::wire::RotateRequest {
            expected_epoch: 1,
            new_epoch: 2,
            reset: false,
            epoch_mark: 1,
            wrap_p: Bytes(wrap_p.clone()),
            wrap_r: Bytes(wrap_r.clone()),
            recovery_auth_hash: Bytes(vec![1; 32]),
            snapshot_id: random_uuid(),
            registration_upload: None,
        };
        let privileged = [
            transport::revoke_device(auth, tablet.device_id),
            transport::rotate(auth, &rotate).unwrap(),
            transport::rotate(auth, &sync::wire::RotateRequest { reset: true, ..rotate.clone() }).unwrap(),
            transport::passphrase_start(auth, &PassphraseStartRequest { registration_request: Bytes(vec![0; 32]) })
                .unwrap(),
            transport::set_passphrase(
                auth,
                &PassphraseRequest {
                    registration_upload: Bytes(vec![0; 8]),
                    wrap_p: Bytes(wrap_p),
                    sign_out_others: false,
                },
            )
            .unwrap(),
            transport::replace_recovery_key(
                auth,
                &RecoveryKeyRequest { wrap_r: Bytes(wrap_r), recovery_auth_hash: Bytes(vec![1; 32]) },
            )
            .unwrap(),
            transport::stage_snapshot(auth, &snapshot).unwrap(),
            transport::delete_account(auth),
        ];
        for request in &privileged {
            let answer = transport::parse_empty(&server.send(request, PHONE_IP));
            assert_eq!(answer, Err(transport::TransportError::Server(WireError::ReauthRequired)), "{request:?}");
        }
        let other_reauth = cheap_reauth(server, &tablet, PASSPHRASE).unwrap().reauth_token.0;
        let borrowed =
            Auth::Reauth { account_id: phone.account_id, device_token: &phone.token, reauth_token: &other_reauth };
        let refused = call_empty(server, &transport::revoke_device(borrowed, tablet.device_id), PHONE_IP);
        assert_eq!(refused, Err(WireError::ReauthRequired), "a reauth token is bound to its device");
        server.host.advance(REAUTH_TTL_MS);
        let reauth = cheap_reauth(server, &phone, PASSPHRASE).unwrap().reauth_token.0;
        server.host.advance(REAUTH_TTL_MS);
        let expired =
            call_empty(server, &transport::revoke_device(phone.reauthed(&reauth), tablet.device_id), PHONE_IP);
        assert_eq!(expired, Err(WireError::ReauthRequired), "a reauth token lives REAUTH_TTL");
        assert_eq!(devices(server, &phone).unwrap().devices.len(), 2);
        call_empty(server, &transport::revoke_device(tablet.auth(), tablet.device_id), TABLET_IP).unwrap();
        assert_eq!(head(server, &tablet), Err(WireError::DeviceRevoked));
        assert_eq!(devices(server, &phone).unwrap().devices.len(), 1);
        let reauth = cheap_reauth(server, &phone, PASSPHRASE).unwrap().reauth_token.0;
        let laptop = sign_in(server, LAPTOP_IP);
        call_empty(server, &transport::revoke_device(phone.reauthed(&reauth), laptop.device_id), PHONE_IP).unwrap();
        assert_eq!(head(server, &laptop), Err(WireError::DeviceRevoked));
    });
}

#[test]
fn login_rate_limits_count_per_account_and_per_address_and_signed_in_devices_keep_working() {
    each(|server| {
        let phone = cheap_sign_up(server, "juan", PHONE_IP).unwrap();
        for attempt in 0..LOGIN_RATE {
            login_attempt(server, "juan", &format!("198.51.100.{attempt}")).unwrap();
        }
        let limited = login_attempt(server, "juan", OUTSIDER_IP);
        assert!(matches!(limited, Err(WireError::RateLimited { .. })), "the account's bucket: {limited:?}");
        assert!(head(server, &phone).is_ok(), "a signed-in device needs no login");
        let ops = vec![support::envelope(&phone, random_uuid(), 1, 1, 1_024)];
        assert!(support::append(server, &phone, 0, ops).is_ok());
        assert!(cheap_reauth(server, &phone, PASSPHRASE).is_ok(), "re-auth is limited per device, not per account");
        server.host.advance(MS_PER_MINUTE);
        for name in (0..LOGIN_RATE).map(|index| format!("someone{index}")) {
            login_attempt(server, &name, OUTSIDER_IP).unwrap();
        }
        let per_address = login_attempt(server, "maria", OUTSIDER_IP);
        assert!(matches!(per_address, Err(WireError::RateLimited { .. })), "the address's bucket: {per_address:?}");
        assert!(login_attempt(server, "maria", TABLET_IP).is_ok());
        server.host.advance(MS_PER_MINUTE);
        assert!(login_attempt(server, "maria", OUTSIDER_IP).is_ok(), "the window ends");
    });
}

#[test]
fn unknown_names_are_limited_like_known_ones() {
    everywhere(|server| {
        cheap_sign_up(server, "juan", PHONE_IP).unwrap();
        for name in ["juan", "nobody"] {
            for attempt in 0..LOGIN_RATE {
                login_attempt(server, name, &format!("192.0.2.{attempt}")).unwrap();
            }
            let limited = login_attempt(server, name, "192.0.2.200");
            assert!(matches!(limited, Err(WireError::RateLimited { .. })), "{name}: {limited:?}");
        }
    });
}

fn recovery(server: &Server, name: &str, ip: &str, prior: Option<&[u8]>) -> Result<(), WireError> {
    let body = RecoveryStartRequest {
        account_name: name.into(),
        recovery_auth: Bytes(vec![0x33; 32]),
        intent: RecoveryIntent::Recover,
        prior_device_token: prior.map(|token| Bytes(token.to_vec())),
    };
    call::<sync::wire::RecoveryStartResponse>(server, &transport::recovery_start(&body).unwrap(), ip).map(|_| ())
}

#[test]
fn recovery_rate_limits_count_per_account_and_per_address() {
    everywhere(|server| {
        cheap_sign_up(server, "juan", PHONE_IP).unwrap();
        for attempt in 0..RECOVERY_RATE {
            assert_eq!(recovery(server, "juan", &format!("192.0.2.{attempt}"), None), Err(WireError::RecoveryFailed));
        }
        let limited = recovery(server, "juan", OUTSIDER_IP, None);
        assert!(matches!(limited, Err(WireError::RateLimited { .. })), "{limited:?}");
        for index in 0..RECOVERY_RATE {
            assert_eq!(recovery(server, &format!("other{index}"), LAPTOP_IP, None), Err(WireError::RecoveryFailed));
        }
        let per_address = recovery(server, "maria", LAPTOP_IP, None);
        assert!(matches!(per_address, Err(WireError::RateLimited { .. })), "{per_address:?}");
    });
}

#[test]
fn reauth_is_limited_per_device_token() {
    everywhere(|server| {
        let phone = cheap_sign_up(server, "juan", PHONE_IP).unwrap();
        let tablet = sign_in(server, TABLET_IP);
        for _ in 0..REAUTH_RATE {
            cheap_reauth(server, &phone, PASSPHRASE).unwrap();
        }
        assert!(matches!(cheap_reauth(server, &phone, PASSPHRASE), Err(WireError::RateLimited { .. })));
        assert!(cheap_reauth(server, &tablet, PASSPHRASE).is_ok(), "another token has its own bucket");
    });
}

#[test]
fn failed_reauths_slow_down_per_account_never_lock_out_and_a_success_resets_the_delay() {
    each(|server| {
        let phone = cheap_sign_up(server, "juan", PHONE_IP).unwrap();
        let tablet = sign_in(server, TABLET_IP);
        for failure in 0..REAUTH_FAILS_BEFORE_DELAY {
            let session = if failure % 2 == 0 { &phone } else { &tablet };
            assert_eq!(cheap_reauth(server, session, WRONG).unwrap_err(), WireError::LoginFailed);
        }
        assert_eq!(cheap_reauth(server, &phone, WRONG).unwrap_err(), WireError::LoginFailed, "the sixth failure");
        let waiting = cheap_reauth(server, &tablet, PASSPHRASE);
        assert_eq!(
            waiting.unwrap_err(),
            WireError::RateLimited { retry_after_s: 1 },
            "per account, 1 s after the sixth"
        );
        let mut delay = 1;
        for _ in 0..8 {
            server.host.advance(delay * MS_PER_SECOND);
            server.host.advance(MS_PER_MINUTE);
            assert_eq!(cheap_reauth(server, &phone, WRONG).unwrap_err(), WireError::LoginFailed);
            delay = (delay * 2).min(REAUTH_DELAY_MAX_S);
            let Err(WireError::RateLimited { retry_after_s }) = cheap_reauth(server, &tablet, PASSPHRASE) else {
                panic!("expected the slow-down");
            };
            assert!(retry_after_s <= REAUTH_DELAY_MAX_S, "never more than the cap: {retry_after_s}");
        }
        server.host.advance(REAUTH_DELAY_MAX_S * MS_PER_SECOND);
        assert!(cheap_reauth(server, &tablet, PASSPHRASE).is_ok(), "never a lockout");
        assert_eq!(cheap_reauth(server, &phone, WRONG).unwrap_err(), WireError::LoginFailed);
        assert!(cheap_reauth(server, &phone, PASSPHRASE).is_ok(), "a success reset the count");
    });
}

#[test]
fn a_prior_device_token_has_its_own_login_bucket_with_the_failed_login_slow_down() {
    each(|server| {
        let phone = cheap_sign_up(server, "juan", PHONE_IP).unwrap();
        let tablet = sign_in(server, TABLET_IP);
        let reauth = cheap_reauth(server, &phone, PASSPHRASE).unwrap().reauth_token.0;
        call_empty(server, &transport::revoke_device(phone.reauthed(&reauth), tablet.device_id), PHONE_IP).unwrap();
        for attempt in 0..LOGIN_RATE - 1 {
            login_attempt(server, "juan", &format!("198.51.100.{attempt}")).unwrap();
        }
        assert!(matches!(login_attempt(server, "juan", TABLET_IP), Err(WireError::RateLimited { .. })));
        let rejoined = cheap_login(server, "juan", PASSPHRASE, LoginIntent::SignIn, Some(&tablet.token), TABLET_IP);
        assert!(rejoined.is_ok(), "a re-join with its prior token is not held up: {:?}", rejoined.err());
        let reset = cheap_login(server, "juan", PASSPHRASE, LoginIntent::Reset, Some(&phone.token), PHONE_IP);
        assert!(reset.is_ok(), "nor a reset: {:?}", reset.err());
        for _ in 0..=REAUTH_FAILS_BEFORE_DELAY {
            let failed = cheap_login(server, "juan", WRONG, LoginIntent::SignIn, Some(&tablet.token), TABLET_IP);
            assert_eq!(failed.err(), Some(WireError::LoginFailed));
        }
        let slowed = cheap_login_start(server, "juan", PASSPHRASE, LoginIntent::SignIn, Some(&tablet.token), TABLET_IP);
        assert!(matches!(slowed, Err(WireError::RateLimited { .. })), "failed prior-token logins slow down");
        server.host.advance(MS_PER_MINUTE);
        assert!(cheap_login(server, "juan", PASSPHRASE, LoginIntent::SignIn, Some(&tablet.token), TABLET_IP).is_ok());
    });
}

#[test]
fn an_unknown_account_gets_a_dummy_record_of_the_same_shape_and_the_same_failure() {
    everywhere(|server| {
        cheap_sign_up(server, "juan", PHONE_IP).unwrap();
        let (_, known) = cheap_login_start(server, "juan", WRONG, LoginIntent::SignIn, None, PHONE_IP).unwrap();
        let (state, unknown) = cheap_login_start(server, "nobody", WRONG, LoginIntent::SignIn, None, PHONE_IP).unwrap();
        assert_eq!(unknown.credential_response.0.len(), known.credential_response.0.len());
        assert_eq!(unknown.login_id.0.len(), known.login_id.0.len());
        assert_eq!(unknown.ksf_version, known.ksf_version);
        let (_, again) = cheap_login_start(server, "nobody", WRONG, LoginIntent::SignIn, None, PHONE_IP).unwrap();
        assert_eq!(again.login_id.0[..16], unknown.login_id.0[..16], "an unknown name routes the same way every time");
        assert!(cheap_finalization(server, state, &unknown).is_none(), "the client's proof check fails");
        let body = LoginFinishRequest {
            login_id: unknown.login_id,
            credential_finalization: Bytes(vec![0; 64]),
            device: device_info(random_uuid()),
        };
        let finished =
            call::<sync::wire::LoginFinishResponse>(server, &transport::login_finish(&body).unwrap(), PHONE_IP);
        assert_eq!(finished.err(), Some(WireError::LoginFailed));
        let wrong = cheap_login(server, "juan", WRONG, LoginIntent::SignIn, None, PHONE_IP);
        assert_eq!(wrong.err(), Some(WireError::LoginFailed), "the same answer for a wrong passphrase");
        assert_eq!(recovery(server, "nobody", PHONE_IP, None), Err(WireError::RecoveryFailed));
        assert_eq!(recovery(server, "juan", PHONE_IP, None), Err(WireError::RecoveryFailed));
    });
}

#[test]
fn account_names_are_unique_and_registration_is_limited_per_address() {
    everywhere(|server| {
        cheap_sign_up(server, "juan", PHONE_IP).unwrap();
        let taken = cheap_sign_up(server, "juan", TABLET_IP);
        assert_eq!(taken.err(), Some(WireError::AccountNameTaken));
        let body = RegisterStartRequest { account_name: "Juan".into(), registration_request: Bytes(vec![0; 32]) };
        let unnormalized = call::<sync::wire::RegistrationStartResponse>(
            server,
            &transport::register_start(&body).unwrap(),
            LAPTOP_IP,
        );
        assert_eq!(unnormalized.err(), Some(WireError::malformed("account_name")));
        for index in 0..REGISTER_RATE {
            cheap_sign_up(server, &format!("user{index}"), OUTSIDER_IP).unwrap();
        }
        let limited = cheap_sign_up(server, "another", OUTSIDER_IP);
        assert!(matches!(limited, Err(WireError::RateLimited { .. })), "{limited:?}");
    });
}

#[test]
fn the_device_limit_holds_unused_rows_expire_and_reset_rows_are_exempt_and_expire() {
    each(|server| {
        let phone = cheap_sign_up(server, "juan", PHONE_IP).unwrap();
        head(server, &phone).unwrap();
        let mut others = Vec::new();
        for index in 1..MAX_DEVICES {
            others.push(sign_in(server, &format!("192.0.2.{index}")));
        }
        let full = cheap_login(server, "juan", PASSPHRASE, LoginIntent::SignIn, None, LAPTOP_IP);
        assert_eq!(full.err(), Some(WireError::DeviceLimitReached { max: MAX_DEVICES }));
        let reset = cheap_login(server, "juan", PASSPHRASE, LoginIntent::Reset, None, LAPTOP_IP).unwrap();
        assert!(reset.1.reauth_token.is_some(), "a reset login is exempt and gets a reauth token");
        assert!(head(server, &reset.0).is_ok());
        server.host.advance(REAUTH_TTL_MS);
        assert_eq!(head(server, &reset.0), Err(WireError::DeviceRevoked), "a reset row without a rotation expires");
        for other in &others[1..] {
            head(server, other).unwrap();
        }
        server.host.advance(DEVICE_ACTIVATION_TTL_MS);
        let freed = cheap_login(server, "juan", PASSPHRASE, LoginIntent::SignIn, None, LAPTOP_IP);
        assert!(freed.is_ok(), "the row never used within DEVICE_ACTIVATION_TTL expired: {:?}", freed.err());
        assert_eq!(head(server, &others[0]), Err(WireError::DeviceRevoked));
        assert!(head(server, &phone).is_ok());
    });
}

#[test]
fn recovery_key_confirmation_sets_only_the_current_version_and_every_new_wrap_names_its_device() {
    everywhere(|server| {
        let phone = cheap_sign_up(server, "juan", PHONE_IP).unwrap();
        let tablet = sign_in(server, TABLET_IP);
        let state = head(server, &tablet).unwrap().recovery_key;
        assert_eq!(
            (state.wrap_r_version, state.wrap_r_created_by, state.recovery_key_confirmed_version),
            (1, phone.device_id, 0)
        );
        let confirm = |session: &Session, version| {
            call_empty(
                server,
                &transport::confirm_recovery_key(
                    session.auth(),
                    &RecoveryKeyConfirmRequest { wrap_r_version: version },
                )
                .unwrap(),
                &session.ip,
            )
        };
        confirm(&phone, 2).unwrap();
        assert_eq!(head(server, &phone).unwrap().recovery_key.recovery_key_confirmed_version, 0, "not the current W_r");
        confirm(&phone, 1).unwrap();
        assert_eq!(head(server, &tablet).unwrap().recovery_key.recovery_key_confirmed_version, 1);
        let reauthed = cheap_reauth(server, &tablet, PASSPHRASE).unwrap();
        assert_eq!(reauthed.recovery_key.recovery_key_confirmed_version, 1);
        let (_, wrap_r) = support::test_wraps(phone.account_id, 1, WrapVersion { version: 1, generation: 1 }, 2);
        let body = RecoveryKeyRequest { wrap_r: Bytes(wrap_r.clone()), recovery_auth_hash: Bytes(vec![9; 32]) };
        let reauth = reauthed.reauth_token.0;
        call_empty(server, &transport::replace_recovery_key(tablet.reauthed(&reauth), &body).unwrap(), TABLET_IP)
            .unwrap();
        let state = head(server, &phone).unwrap().recovery_key;
        assert_eq!(
            (state.wrap_r_version, state.wrap_r_created_by, state.recovery_key_confirmed_version),
            (2, tablet.device_id, 1)
        );
        let stale =
            call_empty(server, &transport::replace_recovery_key(tablet.reauthed(&reauth), &body).unwrap(), TABLET_IP);
        assert_eq!(stale, Err(WireError::WrapVersionStale { wrap_version: 2 }));
        let (sign_in_answer, finished) =
            cheap_login(server, "juan", PASSPHRASE, LoginIntent::SignIn, None, LAPTOP_IP).unwrap();
        assert_eq!(finished.recovery_key, state, "a sign-in never replaces the recovery key");
        assert_eq!(head(server, &sign_in_answer).unwrap().recovery_key, state);
    });
}

#[test]
fn a_passphrase_change_replaces_the_record_and_signs_out_others_only_when_asked() {
    everywhere(|server| {
        let phone = cheap_sign_up(server, "juan", PHONE_IP).unwrap();
        let tablet = sign_in(server, TABLET_IP);
        let reauthed = cheap_reauth(server, &phone, PASSPHRASE).unwrap();
        let reauth = reauthed.reauth_token.0;
        let upload = support::cheap_registration(server, "juan", "a brand new passphrase", |request| {
            call(
                server,
                &transport::passphrase_start(
                    phone.reauthed(&reauth),
                    &PassphraseStartRequest { registration_request: Bytes(request) },
                )
                .unwrap(),
                PHONE_IP,
            )
        })
        .unwrap();
        let current = read_wrap_version(WrapKind::Passphrase, &reauthed.wrap_p.0).unwrap();
        let (wrap_p, _) =
            support::test_wraps(phone.account_id, 1, WrapVersion { version: current.version + 1, generation: 2 }, 1);
        let body =
            PassphraseRequest { registration_upload: Bytes(upload), wrap_p: Bytes(wrap_p), sign_out_others: false };
        call_empty(server, &transport::set_passphrase(phone.reauthed(&reauth), &body).unwrap(), PHONE_IP).unwrap();
        assert_eq!(
            call_empty(server, &transport::set_passphrase(phone.reauthed(&reauth), &body).unwrap(), PHONE_IP),
            Err(WireError::WrapVersionStale { wrap_version: 2 })
        );
        assert!(head(server, &tablet).is_ok(), "other devices stay signed in");
        let old = cheap_login(server, "juan", PASSPHRASE, LoginIntent::SignIn, None, LAPTOP_IP);
        assert_eq!(old.err(), Some(WireError::LoginFailed));
        assert!(cheap_login(server, "juan", "a brand new passphrase", LoginIntent::SignIn, None, LAPTOP_IP).is_ok());
    });
}

#[test]
fn a_login_started_with_the_old_passphrase_cannot_finish_after_a_passphrase_change() {
    everywhere(|server| {
        let phone = cheap_sign_up(server, "juan", PHONE_IP).unwrap();
        let (state, started) =
            cheap_login_start(server, "juan", PASSPHRASE, LoginIntent::SignIn, None, OUTSIDER_IP).unwrap();
        let finalization = cheap_finalization(server, state, &started).unwrap();
        let reauthed = cheap_reauth(server, &phone, PASSPHRASE).unwrap();
        let reauth = reauthed.reauth_token.0;
        let upload = support::cheap_registration(server, "juan", "a brand new passphrase", |request| {
            call(
                server,
                &transport::passphrase_start(
                    phone.reauthed(&reauth),
                    &PassphraseStartRequest { registration_request: Bytes(request) },
                )
                .unwrap(),
                PHONE_IP,
            )
        })
        .unwrap();
        let current = read_wrap_version(WrapKind::Passphrase, &reauthed.wrap_p.0).unwrap();
        let (wrap_p, _) =
            support::test_wraps(phone.account_id, 1, WrapVersion { version: current.version + 1, generation: 2 }, 1);
        let body =
            PassphraseRequest { registration_upload: Bytes(upload), wrap_p: Bytes(wrap_p), sign_out_others: true };
        call_empty(server, &transport::set_passphrase(phone.reauthed(&reauth), &body).unwrap(), PHONE_IP).unwrap();
        let body = LoginFinishRequest {
            login_id: started.login_id,
            credential_finalization: Bytes(finalization),
            device: device_info(random_uuid()),
        };
        let finished =
            call::<sync::wire::LoginFinishResponse>(server, &transport::login_finish(&body).unwrap(), OUTSIDER_IP);
        assert_eq!(finished.err(), Some(WireError::LoginFailed), "a pending login ends with the record it started on");
        assert_eq!(devices(server, &phone).unwrap().devices.len(), 1);
    });
}

#[test]
fn after_account_deletion_other_devices_get_account_deleted_for_the_notice_period() {
    each(|server| {
        let phone = cheap_sign_up(server, "juan", PHONE_IP).unwrap();
        let tablet = sign_in(server, TABLET_IP);
        let reauth = cheap_reauth(server, &phone, PASSPHRASE).unwrap().reauth_token.0;
        call_empty(server, &transport::delete_account(phone.reauthed(&reauth)), PHONE_IP).unwrap();
        assert_eq!(head(server, &tablet), Err(WireError::AccountDeleted), "not 401 and an endless LoginFailed");
        assert_eq!(head(server, &phone), Err(WireError::AccountDeleted));
        let login = cheap_login(server, "juan", PASSPHRASE, LoginIntent::SignIn, None, LAPTOP_IP);
        assert_eq!(login.err(), Some(WireError::LoginFailed), "the record is gone");
        let again = cheap_sign_up(server, "juan", LAPTOP_IP);
        assert!(again.is_ok(), "the name can be taken again: {:?}", again.err());
        server.host.advance(DELETED_ACCOUNT_NOTICE_DAYS * MS_PER_DAY);
        assert_eq!(head(server, &tablet), Err(WireError::Unauthenticated), "the notice ends");
    });
}

#[test]
fn log_lines_carry_route_status_code_ids_and_sizes_only() {
    each(|server| {
        let phone = cheap_sign_up(server, "juan", PHONE_IP).unwrap();
        cheap_reauth(server, &phone, PASSPHRASE).unwrap();
        assert_eq!(cheap_reauth(server, &phone, WRONG).unwrap_err(), WireError::LoginFailed);
        let lines = server.host.log.borrow().clone();
        let secrets = [Bytes::encode(&phone.token), PASSPHRASE.to_string(), WRONG.to_string(), "juan".to_string()];
        for line in &lines {
            for secret in &secrets {
                assert!(!line.contains(secret.as_str()), "{line}");
            }
        }
        assert!(lines.iter().any(|line| line.contains("route=reauth/finish status=401 code=LoginFailed")), "{lines:?}");
    });
}

#[test]
fn malformed_requests_and_unknown_routes_are_refused_with_their_codes() {
    everywhere(|server| {
        let phone = cheap_sign_up(server, "juan", PHONE_IP).unwrap();
        let mut request = transport::head(phone.auth());
        request.path = "/v1/nowhere".into();
        assert_eq!(
            transport::parse_empty(&server.send(&request, PHONE_IP)),
            Err(transport::TransportError::Server(WireError::NotFound))
        );
        let mut garbled =
            transport::append(phone.auth(), &sync::wire::AppendRequest { base_seq: 0, envelopes: vec![] }).unwrap();
        garbled.body = b"{not json".to_vec();
        assert_eq!(
            transport::parse_empty(&server.send(&garbled, PHONE_IP)),
            Err(transport::TransportError::Server(WireError::malformed("body")))
        );
        let mut unauthenticated = transport::head(phone.auth());
        unauthenticated.headers.retain(|(name, _)| name != "authorization");
        assert_eq!(
            transport::parse_empty(&server.send(&unauthenticated, PHONE_IP)),
            Err(transport::TransportError::Server(WireError::Unauthenticated))
        );
        let response = server.send(&transport::head(phone.auth()), PHONE_IP);
        assert!(response.header("x-request-id").is_some(), "every response carries an x-request-id");
    });
}
