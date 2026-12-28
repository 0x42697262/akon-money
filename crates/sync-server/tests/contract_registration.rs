//! ADR 0031, `docs/sync-protocol.md` §15 "Registration": who may create an account, under each
//! registration mode, against both storages. The rest of the suite runs on the test host's
//! unchecked registration; here every server has a real mode.
#![allow(clippy::unwrap_used, clippy::expect_used, clippy::indexing_slicing)]

mod support;

use support::{
    backends, call, call_empty, cheap_login, cheap_reauth, cheap_registration, device_info, head, random_uuid,
    test_wraps, Server, Session, OUTSIDER_IP, PASSPHRASE, PHONE_IP, TABLET_IP,
};
use sync::invite::InviteCode;
use sync::keys::WrapVersion;
use sync::transport;
use sync::wire::{
    Bytes, LoginIntent, RegisterFinishRequest, RegisterFinishResponse, RegisterStartRequest, RegistrationStartResponse,
    WireError,
};
use sync_server::constants::{DELETED_ACCOUNT_NOTICE_DAYS, INVITE_TTL_DAYS, MS_PER_DAY, REAUTH_TTL_MS, REGISTER_RATE};
use sync_server::gateway::Host;
use sync_server::invite::{InviteAnswer, InviteCall, Registration, RegistrationMode, Slot};
use sync_server::local::block_on;
use sync_server::Uuid;

fn each(mode: RegistrationMode, test: impl Fn(&Server)) {
    for backend in backends() {
        let mut server = Server::new(backend);
        server.host.registration = Registration::Mode(mode);
        test(&server);
    }
}

fn mint(server: &Server, days: u64) -> InviteCode {
    server.host.mint_invite(days * MS_PER_DAY).unwrap()
}

fn start(
    server: &Server,
    name: &str,
    invite: Option<&InviteCode>,
    ip: &str,
) -> Result<RegistrationStartResponse, WireError> {
    let body = RegisterStartRequest { account_name: name.into(), registration_request: Bytes(vec![0; 32]) };
    call(server, &transport::with_invite(transport::register_start(&body).unwrap(), invite), ip)
}

/// A sign-up of `name` for `account_id` with `invite`; a `wrap_p` of `oversized` bytes makes the
/// account's creation refuse it after every registration check passed.
fn sign_up_as(
    server: &Server,
    name: &str,
    account_id: Uuid,
    invite: Option<&InviteCode>,
    oversized: Option<usize>,
    ip: &str,
) -> Result<Session, WireError> {
    let upload = cheap_registration(server, name, PASSPHRASE, |request| {
        let body = RegisterStartRequest { account_name: name.into(), registration_request: Bytes(request) };
        call(server, &transport::with_invite(transport::register_start(&body).unwrap(), invite), ip)
    })?;
    let device_id = random_uuid();
    let (wrap_p, wrap_r) = test_wraps(account_id, 1, WrapVersion { version: 1, generation: 1 }, 1);
    let body = RegisterFinishRequest {
        account_id,
        account_name: name.into(),
        registration_upload: Bytes(upload),
        wrap_p: Bytes(oversized.map_or(wrap_p, |size| vec![0x77; size])),
        wrap_r: Bytes(wrap_r),
        recovery_auth_hash: Bytes(vec![0x11; 32]),
        ksf_version: 1,
        device: device_info(device_id),
    };
    let request = transport::with_invite(transport::register_finish(&body).unwrap(), invite);
    let answer: RegisterFinishResponse = call(server, &request, ip)?;
    Ok(Session { name: name.into(), account_id, device_id, token: answer.device_token.0, ip: ip.into() })
}

fn sign_up(server: &Server, name: &str, invite: Option<&InviteCode>, ip: &str) -> Result<Session, WireError> {
    sign_up_as(server, name, random_uuid(), invite, None, ip)
}

fn finish_only(server: &Server, name: &str, invite: Option<&InviteCode>, ip: &str) -> Result<(), WireError> {
    finish_as(server, name, random_uuid(), invite, ip)
}

/// A `register/finish` alone, as a retry after a lost answer sends it.
fn finish_as(
    server: &Server,
    name: &str,
    account_id: Uuid,
    invite: Option<&InviteCode>,
    ip: &str,
) -> Result<(), WireError> {
    let (wrap_p, wrap_r) = test_wraps(account_id, 1, WrapVersion { version: 1, generation: 1 }, 1);
    let body = RegisterFinishRequest {
        account_id,
        account_name: name.into(),
        registration_upload: Bytes(vec![0; 64]),
        wrap_p: Bytes(wrap_p),
        wrap_r: Bytes(wrap_r),
        recovery_auth_hash: Bytes(vec![0x11; 32]),
        ksf_version: 1,
        device: device_info(random_uuid()),
    };
    let request = transport::with_invite(transport::register_finish(&body).unwrap(), invite);
    call::<RegisterFinishResponse>(server, &request, ip).map(|_| ())
}

fn delete(server: &Server, session: &Session) {
    let reauth = cheap_reauth(server, session, PASSPHRASE).unwrap();
    call_empty(server, &transport::delete_account(session.reauthed(&reauth.reauth_token.0)), &session.ip).unwrap();
}

#[test]
fn an_invite_server_refuses_a_sign_up_without_a_valid_code_and_takes_one_with_a_minted_code_once() {
    each(RegistrationMode::Invite, |server| {
        assert_eq!(start(server, "juan", None, PHONE_IP).unwrap_err(), WireError::InviteInvalid);
        let typo = InviteCode::parse("00000-00000-00000-00000").unwrap();
        assert_eq!(start(server, "juan", Some(&typo), PHONE_IP).unwrap_err(), WireError::InviteInvalid);
        assert_eq!(finish_only(server, "juan", None, PHONE_IP), Err(WireError::InviteInvalid));
        let code = mint(server, INVITE_TTL_DAYS);
        let juan = sign_up(server, "juan", Some(&code), PHONE_IP).unwrap();
        assert_eq!(head(server, &juan).unwrap().head_seq, 0);
        assert_eq!(start(server, "maria", Some(&code), TABLET_IP).unwrap_err(), WireError::InviteInvalid);
        assert_eq!(finish_only(server, "maria", Some(&code), TABLET_IP), Err(WireError::InviteInvalid));
        assert_eq!(
            cheap_login(server, "maria", PASSPHRASE, LoginIntent::SignIn, None, TABLET_IP).unwrap_err(),
            WireError::LoginFailed
        );
        cheap_login(server, "juan", PASSPHRASE, LoginIntent::SignIn, None, TABLET_IP).unwrap();
    });
}

#[test]
fn without_a_valid_invite_a_taken_name_is_not_revealed() {
    each(RegistrationMode::Invite, |server| {
        let code = mint(server, INVITE_TTL_DAYS);
        sign_up(server, "juan", Some(&code), PHONE_IP).unwrap();
        assert_eq!(start(server, "juan", None, OUTSIDER_IP).unwrap_err(), WireError::InviteInvalid);
        let other = mint(server, INVITE_TTL_DAYS);
        assert_eq!(start(server, "juan", Some(&other), OUTSIDER_IP).unwrap_err(), WireError::AccountNameTaken);
    });
}

#[test]
fn an_invite_runs_out_at_its_expiry() {
    each(RegistrationMode::Invite, |server| {
        let code = mint(server, 1);
        server.host.advance(MS_PER_DAY);
        assert_eq!(sign_up(server, "juan", Some(&code), PHONE_IP).unwrap_err(), WireError::InviteInvalid);
    });
}

#[test]
fn an_invite_whose_account_could_not_be_created_is_handed_back() {
    each(RegistrationMode::Invite, |server| {
        let code = mint(server, INVITE_TTL_DAYS);
        let refused = sign_up_as(server, "juan", random_uuid(), Some(&code), Some(4_096), PHONE_IP).unwrap_err();
        assert!(matches!(refused, WireError::Malformed { .. }), "{refused:?}");
        sign_up(server, "maria", Some(&code), PHONE_IP).unwrap();
    });
}

#[test]
fn an_invite_redeemed_for_an_account_that_never_appeared_is_free_again_after_the_reauth_ttl() {
    each(RegistrationMode::Invite, |server| {
        let code = mint(server, INVITE_TTL_DAYS);
        let crashed = InviteCall::Redeem {
            slot: Slot::Invite { code_hash: Bytes(code.hash().to_vec()) },
            account_id: random_uuid(),
            replacing: None,
            holder_deleted: false,
        };
        assert_eq!(block_on(server.host.invites(crashed)).unwrap(), Ok(InviteAnswer::Redeemed));
        assert_eq!(sign_up(server, "juan", Some(&code), PHONE_IP).unwrap_err(), WireError::InviteInvalid);
        server.host.advance(REAUTH_TTL_MS);
        sign_up(server, "juan", Some(&code), PHONE_IP).unwrap();
    });
}

#[test]
fn a_registration_retried_after_a_lost_answer_still_reads_as_registered_and_keeps_the_invite_used() {
    each(RegistrationMode::Invite, |server| {
        let code = mint(server, INVITE_TTL_DAYS);
        let account_id = random_uuid();
        sign_up_as(server, "juan", account_id, Some(&code), None, PHONE_IP).unwrap();
        let retried = finish_as(server, "juan", account_id, Some(&code), PHONE_IP);
        assert_eq!(retried, Err(WireError::Malformed { field: "account_id".into() }));
        assert_eq!(start(server, "juan", Some(&code), PHONE_IP).unwrap_err(), WireError::InviteInvalid);
        assert_eq!(start(server, "maria", Some(&code), TABLET_IP).unwrap_err(), WireError::InviteInvalid);
    });
}

#[test]
fn an_outsider_with_an_invite_cannot_take_a_live_accounts_name_or_id() {
    each(RegistrationMode::Invite, |server| {
        let juan = sign_up(server, "juan", Some(&mint(server, INVITE_TTL_DAYS)), PHONE_IP).unwrap();
        let code = mint(server, INVITE_TTL_DAYS);
        let refused = sign_up_as(server, "pedro", juan.account_id, Some(&code), None, OUTSIDER_IP).unwrap_err();
        assert_eq!(refused, WireError::Malformed { field: "account_id".into() });
        cheap_login(server, "juan", PASSPHRASE, LoginIntent::SignIn, None, TABLET_IP).unwrap();
        assert_eq!(
            cheap_login(server, "pedro", PASSPHRASE, LoginIntent::SignIn, None, TABLET_IP).unwrap_err(),
            WireError::LoginFailed
        );
    });
}

#[test]
fn invite_guesses_count_against_the_per_address_registration_rate() {
    each(RegistrationMode::Invite, |server| {
        for attempt in 0..REGISTER_RATE {
            let guess = InviteCode::generate().unwrap();
            assert_eq!(
                start(server, "juan", Some(&guess), OUTSIDER_IP).unwrap_err(),
                WireError::InviteInvalid,
                "{attempt}"
            );
        }
        let guess = InviteCode::generate().unwrap();
        assert!(matches!(start(server, "juan", Some(&guess), OUTSIDER_IP), Err(WireError::RateLimited { .. })));
    });
}

#[test]
fn a_first_account_server_takes_one_account_and_takes_another_once_it_is_deleted() {
    each(RegistrationMode::FirstAccount, |server| {
        let juan = sign_up(server, "juan", None, PHONE_IP).unwrap();
        assert_eq!(start(server, "maria", None, TABLET_IP).unwrap_err(), WireError::RegistrationClosed);
        assert_eq!(finish_only(server, "maria", None, TABLET_IP), Err(WireError::RegistrationClosed));
        cheap_login(server, "juan", PASSPHRASE, LoginIntent::SignIn, None, TABLET_IP).unwrap();
        delete(server, &juan);
        sign_up(server, "maria", None, TABLET_IP).unwrap();
        server.host.advance(DELETED_ACCOUNT_NOTICE_DAYS * MS_PER_DAY);
        assert_eq!(start(server, "pedro", None, OUTSIDER_IP).unwrap_err(), WireError::RegistrationClosed);
    });
}

#[test]
fn a_first_account_server_hands_the_slot_back_when_the_account_could_not_be_created() {
    each(RegistrationMode::FirstAccount, |server| {
        let refused = sign_up_as(server, "juan", random_uuid(), None, Some(4_096), PHONE_IP).unwrap_err();
        assert!(matches!(refused, WireError::Malformed { .. }), "{refused:?}");
        sign_up(server, "maria", None, TABLET_IP).unwrap();
    });
}

#[test]
fn a_closed_server_refuses_every_sign_up_and_keeps_serving_its_accounts() {
    for backend in backends() {
        let mut server = Server::new(backend);
        server.host.registration = Registration::Mode(RegistrationMode::Invite);
        let code = mint(&server, INVITE_TTL_DAYS);
        let juan = sign_up(&server, "juan", Some(&code), PHONE_IP).unwrap();
        server.host.registration = Registration::Mode(RegistrationMode::Closed);
        let other = mint(&server, INVITE_TTL_DAYS);
        assert_eq!(start(&server, "maria", Some(&other), TABLET_IP).unwrap_err(), WireError::RegistrationClosed);
        assert_eq!(finish_only(&server, "maria", Some(&other), TABLET_IP), Err(WireError::RegistrationClosed));
        assert_eq!(head(&server, &juan).unwrap().head_seq, 0);
        cheap_login(&server, "juan", PASSPHRASE, LoginIntent::SignIn, None, TABLET_IP).unwrap();
    }
}

#[test]
fn a_refused_sign_up_logs_only_its_code_never_the_invite() {
    each(RegistrationMode::Invite, |server| {
        let code = mint(server, INVITE_TTL_DAYS);
        sign_up(server, "juan", Some(&code), PHONE_IP).unwrap();
        start(server, "maria", Some(&code), TABLET_IP).unwrap_err();
        let log = server.host.log.borrow().join("\n");
        assert!(log.contains("code=InviteInvalid"), "{log}");
        assert!(!log.contains(code.canonical()), "{log}");
    });
}
