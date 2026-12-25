//! §19.3 and phase 4 gate B M1: the server reset entered with the recovery key (§14.5 step 1,
//! §21 L2), what a reset rotation ends (pending logins, recovery tokens), and recovery tokens
//! issued before the recovery key was replaced, against both storages.
#![allow(clippy::unwrap_used, clippy::expect_used, clippy::indexing_slicing)]

mod support;

use sha2::{Digest, Sha256};
use support::{
    call, call_empty, cheap_finalization, cheap_login, cheap_login_start, cheap_reauth, cheap_registration,
    device_info, head, random_uuid, test_wraps, upload, Server, Session, LAPTOP_IP, OUTSIDER_IP, PASSPHRASE, PHONE_IP,
    TABLET_IP,
};
use sync::keys::WrapVersion;
use sync::transport::{self, Auth};
use sync::wire::{
    Bytes, LoginFinishRequest, LoginIntent, PassphraseStartRequest, RecoveryFinishRequest, RecoveryFinishResponse,
    RecoveryIntent, RecoveryKeyRequest, RecoveryStartRequest, RecoveryStartResponse, RegisterFinishRequest,
    RegisterFinishResponse, RegisterStartRequest, RegistrationStartResponse, RotateRequest, RotateResponse, WireError,
};

const NEW: &str = "a brand new passphrase after the reset";
const RECOVERY_AUTH: [u8; 32] = [0x5a; 32];

/// Also on the Worker under `wrangler dev` when `AKON_SYNC_WORKER` is set (clock-free cases only).
fn everywhere(test: impl Fn(&Server)) {
    for server in support::servers_everywhere() {
        test(&server);
    }
}

/// A sign-up whose `recovery_auth_hash` is SHA-256 of [`RECOVERY_AUTH`], so the cheap harness can
/// run `/recovery/start`.
fn sign_up(server: &Server, name: &str, ip: &str) -> Session {
    let upload = cheap_registration(server, name, PASSPHRASE, |request| {
        let body = RegisterStartRequest { account_name: name.into(), registration_request: Bytes(request) };
        call(server, &transport::register_start(&body).unwrap(), ip)
    })
    .unwrap();
    let account_id = random_uuid();
    let device_id = random_uuid();
    let (wrap_p, wrap_r) = test_wraps(account_id, 1, WrapVersion { version: 1, generation: 1 }, 1);
    let body = RegisterFinishRequest {
        account_id,
        account_name: name.into(),
        registration_upload: Bytes(upload),
        wrap_p: Bytes(wrap_p),
        wrap_r: Bytes(wrap_r),
        recovery_auth_hash: Bytes(Sha256::digest(RECOVERY_AUTH).to_vec()),
        ksf_version: 1,
        device: device_info(device_id),
    };
    let answer: RegisterFinishResponse = call(server, &transport::register_finish(&body).unwrap(), ip).unwrap();
    Session { name: name.into(), account_id, device_id, token: answer.device_token.0, ip: ip.into() }
}

fn recovery_start(server: &Server, intent: RecoveryIntent, prior: Option<&[u8]>, ip: &str) -> RecoveryStartResponse {
    let body = RecoveryStartRequest {
        account_name: "juan".into(),
        recovery_auth: Bytes(RECOVERY_AUTH.to_vec()),
        intent,
        prior_device_token: prior.map(|token| Bytes(token.to_vec())),
    };
    call(server, &transport::recovery_start(&body).unwrap(), ip).unwrap()
}

fn passphrase_start(
    server: &Server,
    account_id: sync_server::Uuid,
    token: &[u8],
) -> Result<RegistrationStartResponse, WireError> {
    let body = PassphraseStartRequest { registration_request: Bytes(vec![0; 32]) };
    call(server, &transport::passphrase_start_for_recovery(account_id, token, &body).unwrap(), LAPTOP_IP)
}

#[test]
fn a_reset_entered_with_the_recovery_key_revokes_nothing_until_its_rotation_then_re_registers() {
    everywhere(|server| {
        let phone = sign_up(server, "juan", PHONE_IP);
        let tablet = cheap_login(server, "juan", PASSPHRASE, LoginIntent::SignIn, None, TABLET_IP).unwrap().0;
        let (state, pending) =
            cheap_login_start(server, "juan", PASSPHRASE, LoginIntent::SignIn, None, OUTSIDER_IP).unwrap();
        let pending_finalization = cheap_finalization(server, state, &pending).unwrap();
        let other_recovery = recovery_start(server, RecoveryIntent::Recover, None, OUTSIDER_IP);
        let started = recovery_start(server, RecoveryIntent::Reset, Some(&phone.token), LAPTOP_IP);
        let registration = cheap_registration(server, "juan", NEW, |request| {
            let body = PassphraseStartRequest { registration_request: Bytes(request) };
            let built =
                transport::passphrase_start_for_recovery(phone.account_id, &started.recovery_token.0, &body).unwrap();
            call(server, &built, LAPTOP_IP)
        })
        .unwrap();
        let new_device = random_uuid();
        let body = RecoveryFinishRequest { registration_upload: None, wrap_p: None, device: device_info(new_device) };
        let auth = Auth::Recovery { account_id: phone.account_id, recovery_token: &started.recovery_token.0 };
        let finished: RecoveryFinishResponse =
            call(server, &transport::recovery_finish(auth, &body).unwrap(), LAPTOP_IP).unwrap();
        let reauth = finished.reauth_token.expect("a reset recovery answers a reauth token").0;
        let token = finished.device_token.0;
        assert!(head(server, &tablet).is_ok(), "nothing is revoked before the rotation");
        assert!(head(server, &phone).is_ok());
        let auth = Auth::Reauth { account_id: phone.account_id, device_token: &token, reauth_token: &reauth };
        let snapshot = upload(server, auth, LAPTOP_IP, 2, 0, &[vec![3; 64]]).unwrap();
        let (wrap_p, wrap_r) = test_wraps(phone.account_id, 2, WrapVersion { version: 2, generation: 2 }, 2);
        let rotate = RotateRequest {
            expected_epoch: 1,
            new_epoch: 2,
            reset: true,
            epoch_mark: 1,
            wrap_p: Bytes(wrap_p),
            wrap_r: Bytes(wrap_r),
            recovery_auth_hash: Bytes(vec![0x77; 32]),
            snapshot_id: snapshot,
            registration_upload: Some(Bytes(registration)),
        };
        let rotated: RotateResponse = call(server, &transport::rotate(auth, &rotate).unwrap(), LAPTOP_IP).unwrap();
        assert_eq!(rotated.key_epoch, 2);
        assert_eq!(head(server, &tablet), Err(WireError::DeviceRevoked));
        assert_eq!(head(server, &phone), Err(WireError::DeviceRevoked));
        let reset_device = Session {
            name: "juan".into(),
            account_id: phone.account_id,
            device_id: new_device,
            token: token.clone(),
            ip: LAPTOP_IP.into(),
        };
        let state = head(server, &reset_device).unwrap().recovery_key;
        assert_eq!(
            (state.wrap_r_version, state.wrap_r_created_by),
            (2, new_device),
            "the rotation names its W_r's device"
        );
        let old = cheap_login(server, "juan", PASSPHRASE, LoginIntent::SignIn, None, OUTSIDER_IP);
        assert_eq!(old.err(), Some(WireError::LoginFailed));
        assert!(cheap_login(server, "juan", NEW, LoginIntent::SignIn, None, OUTSIDER_IP).is_ok());
        let body = LoginFinishRequest {
            login_id: pending.login_id,
            credential_finalization: Bytes(pending_finalization),
            device: device_info(random_uuid()),
        };
        let late =
            call::<sync::wire::LoginFinishResponse>(server, &transport::login_finish(&body).unwrap(), OUTSIDER_IP);
        assert_eq!(late.err(), Some(WireError::LoginFailed), "the reset's new record ends a pending login");
        let stale = passphrase_start(server, phone.account_id, &other_recovery.recovery_token.0);
        assert_eq!(
            stale.err(),
            Some(WireError::Unauthenticated),
            "the rotation's new recovery key ends old recovery tokens"
        );
    });
}

#[test]
fn a_recovery_token_ends_when_the_recovery_key_is_replaced() {
    everywhere(|server| {
        let phone = sign_up(server, "juan", PHONE_IP);
        let started = recovery_start(server, RecoveryIntent::Recover, None, OUTSIDER_IP);
        assert!(
            passphrase_start(server, phone.account_id, &started.recovery_token.0).err()
                != Some(WireError::Unauthenticated)
        );
        let reauthed = cheap_reauth(server, &phone, PASSPHRASE).unwrap();
        let (_, wrap_r) = test_wraps(phone.account_id, 1, WrapVersion { version: 1, generation: 1 }, 2);
        let body = RecoveryKeyRequest { wrap_r: Bytes(wrap_r), recovery_auth_hash: Bytes(vec![9; 32]) };
        let reauth = reauthed.reauth_token.0;
        call_empty(server, &transport::replace_recovery_key(phone.reauthed(&reauth), &body).unwrap(), PHONE_IP)
            .unwrap();
        let stale = passphrase_start(server, phone.account_id, &started.recovery_token.0);
        assert_eq!(stale.err(), Some(WireError::Unauthenticated), "a token of the old recovery key");
        let body =
            RecoveryFinishRequest { registration_upload: None, wrap_p: None, device: device_info(random_uuid()) };
        let auth = Auth::Recovery { account_id: phone.account_id, recovery_token: &started.recovery_token.0 };
        let finish = call::<serde_json::Value>(server, &transport::recovery_finish(auth, &body).unwrap(), OUTSIDER_IP);
        assert_eq!(finish.err(), Some(WireError::Unauthenticated));
    });
}
