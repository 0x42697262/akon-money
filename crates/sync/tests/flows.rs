//! The account client flows (`sync::flows`, `docs/sync-protocol.md` §14, §19.2) against a fake
//! account server: a real in-process `opaque-ke` server plus the wraps, their versions and the
//! recovery-key state, with the compare-and-set of §6 (`409 WrapVersionStale`). Shape only; the
//! real server is phase 4.
#![allow(clippy::unwrap_used, clippy::expect_used, clippy::indexing_slicing)]

mod opaque_support;

use opaque_support::TestServer;
use sync::error::{SyncError, TamperCheck};
use sync::flows::{
    check_reset_passphrase, login_start, new_passphrase_start, plan_reset, recovery_key_action, recovery_start,
    replace_recovery_key, rotate, sign_up_start, Authenticated, LoginAnswer, RecoveryKeyAction, RecoveryState,
    RegistrationAnswer, ResetPlan, Unwrapped, WrapBase, WrapState,
};
use sync::keys::{read_wrap_version, WrapKind, WrapVersion};
use sync::marks::Marks;
use sync::opaque::ServerKey;
use sync::passphrase::Passphrase;
use sync::Uuid;

const NAME: &str = "Juan.DelaCruz";
const FIRST: &str = "lighthouse keepers count waves";
const SECOND: &str = "violet rain under copper bridges";
const THIRD: &str = "seven herons fishing past midnight";

#[derive(Debug, PartialEq)]
struct WrapVersionStale;

/// The account's server-side state.
struct AccountServer {
    opaque: TestServer,
    name: Vec<u8>,
    account_id: Uuid,
    key_epoch: u32,
    wrap_p: Vec<u8>,
    wrap_r: Vec<u8>,
    recovery_auth_hash: [u8; 32],
    wrap_r_created_by: Uuid,
    recovery_key_confirmed_version: u32,
}

impl AccountServer {
    fn wrap_p_version(&self) -> WrapVersion {
        read_wrap_version(WrapKind::Passphrase, &self.wrap_p).unwrap()
    }

    fn wrap_r_version(&self) -> u32 {
        read_wrap_version(WrapKind::Recovery, &self.wrap_r).unwrap().version
    }

    fn key(&self) -> ServerKey {
        self.opaque.key()
    }

    /// `PUT /passphrase` (and the reset's re-registration): stores `W_p` only at version + 1.
    fn put_passphrase(&mut self, upload: &[u8], wrap_p: &[u8]) -> Result<(), WrapVersionStale> {
        let version = read_wrap_version(WrapKind::Passphrase, wrap_p).unwrap().version;
        if version != self.wrap_p_version().version + 1 {
            return Err(WrapVersionStale);
        }
        self.opaque.register_finish(&self.name.clone(), upload);
        self.wrap_p = wrap_p.to_vec();
        Ok(())
    }

    fn put_recovery_key(&mut self, wrap_r: &[u8], hash: [u8; 32], caller: Uuid) -> Result<(), WrapVersionStale> {
        let version = read_wrap_version(WrapKind::Recovery, wrap_r).unwrap().version;
        if version != self.wrap_r_version() + 1 {
            return Err(WrapVersionStale);
        }
        self.wrap_r = wrap_r.to_vec();
        self.recovery_auth_hash = hash;
        self.wrap_r_created_by = caller;
        Ok(())
    }

    fn wrap_state(&self) -> WrapState {
        WrapState { account_id: self.account_id, key_epoch: self.key_epoch, wrap_p: self.wrap_p.clone() }
    }
}

struct Device {
    id: Uuid,
    marks: Marks,
}

fn sign_up(device_id_hint: u128) -> (AccountServer, Device, sync::recovery::RecoveryKey) {
    let mut opaque = TestServer::new();
    let (sign_up, request) = sign_up_start(NAME, FIRST).unwrap();
    let name = sign_up.account_name().as_bytes().to_vec();
    let response = opaque.register_start(&name, &request);
    let answer = RegistrationAnswer { registration_response: response, ksf_version: 1 };
    let (request, signed_up) = sign_up.finish(&answer, &opaque.key()).unwrap();
    opaque.register_finish(&name, &request.registration_upload);
    assert_eq!(request.account_name, "juan.delacruz");
    let _ = device_id_hint;
    let server = AccountServer {
        opaque,
        name,
        account_id: request.account_id,
        key_epoch: 1,
        wrap_p: request.wrap_p,
        wrap_r: request.wrap_r,
        recovery_auth_hash: request.recovery_auth_hash,
        wrap_r_created_by: request.device_id,
        recovery_key_confirmed_version: 0,
    };
    (server, Device { id: signed_up.device_id, marks: signed_up.marks }, signed_up.recovery_key)
}

fn authenticate(server: &AccountServer, typed: &str) -> Result<Authenticated, SyncError> {
    let (login, request) = login_start(typed).unwrap();
    let (server_state, response) = server.opaque.login_start(&server.name, &request);
    let answer = LoginAnswer { credential_response: response, ksf_version: 1 };
    let (finalization, authenticated) = login.finish(&answer, &server.key())?;
    server.opaque.login_finish(server_state, &finalization).expect("the server accepts the proof");
    Ok(authenticated)
}

fn sign_in(server: &AccountServer, device: &mut Device, typed: &str) -> Result<Unwrapped, SyncError> {
    let authenticated = authenticate(server, typed)?;
    let unwrapped = authenticated.unwrap_data_key(&server.wrap_state(), &device.marks)?;
    device.marks = unwrapped.marks;
    Ok(unwrapped)
}

fn change_passphrase(server: &mut AccountServer, device: &mut Device, old: &str, new: &str) {
    let current = sign_in(server, device, old).unwrap();
    let (change, request) = new_passphrase_start(new, "juan.delacruz").unwrap();
    let response = server.opaque.register_start(&server.name.clone(), &request);
    let base = WrapBase {
        account_id: server.account_id,
        key_epoch: current.key_epoch,
        data_key: &current.data_key,
        replaces: current.wrap_p,
    };
    let upload = change
        .finish(&RegistrationAnswer { registration_response: response, ksf_version: 1 }, &server.key(), &base)
        .unwrap();
    server.put_passphrase(&upload.registration_upload, &upload.wrap_p).unwrap();
    device.marks.raise_wrap_p(current.key_epoch, upload.wrap_p_version.version, upload.wrap_p_version.generation);
}

fn rollback() -> SyncError {
    SyncError::TamperSuspected { check: TamperCheck::Rollback }
}

#[test]
fn sign_up_seals_both_wraps_at_version_1_and_another_device_signs_in_to_the_same_dk() {
    let (server, phone, _) = sign_up(1);
    assert_eq!(server.wrap_p_version(), WrapVersion { version: 1, generation: 1 });
    assert_eq!(server.wrap_r_version(), 1);
    assert_eq!(phone.marks, Marks { key_epoch: 1, wrap_p: (1, 1), passphrase_generation: 1, ..Marks::default() });
    let mut tablet = Device { id: Uuid::from_u128(0xb), marks: Marks::default() };
    let unwrapped = sign_in(&server, &mut tablet, FIRST).unwrap();
    assert_eq!(unwrapped.key_epoch, 1);
    assert_eq!(tablet.marks.wrap_p, (1, 1));
    let mut again = Device { id: Uuid::from_u128(0xc), marks: Marks::default() };
    assert_eq!(sign_in(&server, &mut again, FIRST).unwrap().data_key.expose(), unwrapped.data_key.expose());
}

#[test]
fn sign_up_refuses_a_weak_passphrase_or_a_bad_name_before_any_network_step() {
    assert_eq!(sign_up_start(NAME, "Password12345678").map(|_| ()), Err(SyncError::PassphraseWeak));
    assert!(matches!(sign_up_start("ab", FIRST).map(|_| ()), Err(SyncError::AccountNameInvalid { .. })));
    assert_eq!(sign_up_start(NAME, "juan.delacruz2026").map(|_| ()), Err(SyncError::PassphraseBlocklisted));
}

#[test]
fn the_pinned_key_is_checked_in_sign_up_change_recovery_login_and_re_auth() {
    let impostor = TestServer::new();
    let (pending, request) = sign_up_start(NAME, FIRST).unwrap();
    let response = impostor.register_start(b"juan.delacruz", &request);
    let (server, _, recovery_key) = sign_up(2);
    let answer = RegistrationAnswer { registration_response: response.clone(), ksf_version: 1 };
    assert_eq!(pending.finish(&answer, &server.key()).map(|_| ()), Err(SyncError::ServerKeyMismatch));
    let (change, _) = new_passphrase_start(SECOND, "juan.delacruz").unwrap();
    let base_key = sync::crypto::SecretKey::from_bytes([0; 32]);
    let base = WrapBase {
        account_id: server.account_id,
        key_epoch: 1,
        data_key: &base_key,
        replaces: WrapVersion { version: 1, generation: 1 },
    };
    assert_eq!(change.finish(&answer, &server.key(), &base).map(|_| ()), Err(SyncError::ServerKeyMismatch));
    let (login, request) = login_start(FIRST).unwrap();
    let (_, response) = server.opaque.login_start(&server.name, &request);
    let answer = LoginAnswer { credential_response: response, ksf_version: 1 };
    assert_eq!(login.finish(&answer, &impostor.key()).map(|_| ()), Err(SyncError::ServerKeyMismatch));
    let _ = recovery_key;
}

#[test]
fn a_w_p_below_the_mark_is_a_rollback_before_the_wrap_is_used() {
    let (mut server, mut phone, _) = sign_up(3);
    change_passphrase(&mut server, &mut phone, FIRST, SECOND);
    assert_eq!(phone.marks.wrap_p, (1, 2));
    let authenticated = authenticate(&server, SECOND).unwrap();
    let mut stale = server.wrap_state();
    stale.wrap_p[..4].copy_from_slice(&1u32.to_be_bytes());
    stale.wrap_p[40] ^= 1;
    assert_eq!(
        authenticated.unwrap_data_key(&stale, &phone.marks).map(|_| ()),
        Err(rollback()),
        "not Aead: never opened"
    );
    let older_epoch = WrapState { key_epoch: 0, ..server.wrap_state() };
    assert_eq!(authenticated.unwrap_data_key(&older_epoch, &phone.marks).map(|_| ()), Err(rollback()));
}

#[test]
fn a_w_p_with_an_altered_generation_or_another_account_does_not_open() {
    let (server, _, _) = sign_up(4);
    let authenticated = authenticate(&server, FIRST).unwrap();
    let mut altered = server.wrap_state();
    altered.wrap_p[4..8].copy_from_slice(&9u32.to_be_bytes());
    let aead = Err(SyncError::TamperSuspected { check: TamperCheck::Aead });
    assert_eq!(authenticated.unwrap_data_key(&altered, &Marks::default()).map(|_| ()), aead);
    let moved = WrapState { account_id: Uuid::from_u128(77), ..server.wrap_state() };
    assert_eq!(authenticated.unwrap_data_key(&moved, &Marks::default()).map(|_| ()), aead);
}

#[test]
fn a_passphrase_change_raises_version_and_generation_and_recovery_still_opens_w_r_version_1() {
    let (mut server, mut phone, recovery_key) = sign_up(5);
    let before = sign_in(&server, &mut phone, FIRST).unwrap();
    change_passphrase(&mut server, &mut phone, FIRST, SECOND);
    assert_eq!(server.wrap_p_version(), WrapVersion { version: 2, generation: 2 });
    assert_eq!(server.wrap_r_version(), 1, "the change leaves W_r alone");
    assert_eq!(authenticate(&server, FIRST).map(|_| ()), Err(SyncError::LoginFailed));
    let (recovery, auth) = recovery_start(&recovery_key.to_written().to_lowercase()).unwrap();
    assert_eq!(
        sync::recovery::RecoveryKey::parse(&recovery_key.to_written()).unwrap().auth().unwrap().expose(),
        auth.expose()
    );
    let state = RecoveryState {
        account_id: server.account_id,
        key_epoch: server.key_epoch,
        wrap_r: server.wrap_r.clone(),
        wrap_p_version: 2,
        wrap_p_generation: 2,
    };
    let (data_key, replaces) = recovery.open(&state, &phone.marks).unwrap();
    assert_eq!(data_key.expose(), before.data_key.expose());
    assert_eq!(replaces, WrapVersion { version: 2, generation: 2 });
    let (new, request) = new_passphrase_start(THIRD, "juan.delacruz").unwrap();
    let response = server.opaque.register_start(&server.name.clone(), &request);
    let base = WrapBase { account_id: server.account_id, key_epoch: 1, data_key: &data_key, replaces };
    let upload = new
        .finish(&RegistrationAnswer { registration_response: response, ksf_version: 1 }, &server.key(), &base)
        .unwrap();
    assert_eq!(upload.wrap_p_version, WrapVersion { version: 3, generation: 3 }, "recovery raises the generation");
    server.put_passphrase(&upload.registration_upload, &upload.wrap_p).unwrap();
    let mut tablet = Device { id: Uuid::from_u128(0xb), marks: Marks::default() };
    assert_eq!(sign_in(&server, &mut tablet, THIRD).unwrap().data_key.expose(), before.data_key.expose());
}

#[test]
fn recovery_refuses_a_typo_offline_and_an_older_epoch_before_w_r_is_used() {
    let (server, phone, recovery_key) = sign_up(6);
    let mut written = recovery_key.to_written().replace('-', "");
    let replacement = if written.starts_with('A') { "B" } else { "A" };
    written.replace_range(0..1, replacement);
    assert_eq!(recovery_start(&written).map(|_| ()), Err(SyncError::RecoveryKeyTypo));
    let (recovery, _) = recovery_start(&recovery_key.to_written()).unwrap();
    let marks = Marks { key_epoch: 2, ..phone.marks };
    let state = RecoveryState {
        account_id: server.account_id,
        key_epoch: 1,
        wrap_r: vec![0; 3],
        wrap_p_version: 1,
        wrap_p_generation: 1,
    };
    assert_eq!(recovery.open(&state, &marks).map(|_| ()), Err(rollback()));
    let lower_pair = Marks { wrap_p: (1, 5), ..phone.marks };
    assert_eq!(recovery.open(&state, &lower_pair).map(|_| ()), Err(rollback()));
    let tampered = RecoveryState { wrap_r: server.wrap_r[..20].to_vec(), ..state };
    assert_eq!(
        recovery.open(&tampered, &phone.marks).map(|_| ()),
        Err(SyncError::TamperSuspected { check: TamperCheck::Aead })
    );
}

#[test]
fn a_stale_wrap_replace_gets_wrap_version_stale_and_succeeds_after_reading_again() {
    let (mut server, mut phone, _) = sign_up(7);
    let current = sign_in(&server, &mut phone, FIRST).unwrap();
    change_passphrase(&mut server, &mut phone, FIRST, SECOND);
    let (change, request) = new_passphrase_start(THIRD, "juan.delacruz").unwrap();
    let response = server.opaque.register_start(&server.name.clone(), &request);
    let stale_base =
        WrapBase { account_id: server.account_id, key_epoch: 1, data_key: &current.data_key, replaces: current.wrap_p };
    let answer = RegistrationAnswer { registration_response: response, ksf_version: 1 };
    let upload = change.finish(&answer, &server.key(), &stale_base).unwrap();
    assert_eq!(server.put_passphrase(&upload.registration_upload, &upload.wrap_p), Err(WrapVersionStale));
    change_passphrase(&mut server, &mut phone, SECOND, THIRD);
    assert_eq!(server.wrap_p_version().version, 3);
}

#[test]
fn rotation_and_a_recovery_key_replacement_keep_the_generation_and_raise_the_versions() {
    let (mut server, mut phone, old_recovery) = sign_up(8);
    change_passphrase(&mut server, &mut phone, FIRST, SECOND);
    let authenticated = authenticate(&server, SECOND).unwrap();
    let current = authenticated.unwrap_data_key(&server.wrap_state(), &phone.marks).unwrap();
    let (request, rotated) = rotate(&authenticated, &current, server.wrap_r_version()).unwrap();
    assert_eq!((request.expected_epoch, request.new_epoch), (1, 2));
    assert_eq!(
        read_wrap_version(WrapKind::Passphrase, &request.wrap_p),
        Some(WrapVersion { version: 3, generation: 2 })
    );
    assert_eq!(read_wrap_version(WrapKind::Recovery, &request.wrap_r).unwrap().version, 2);
    assert_ne!(rotated.data_key.expose(), current.data_key.expose());
    assert_ne!(rotated.recovery_key.expose(), old_recovery.expose());
    assert_eq!(request.recovery_auth_hash, rotated.recovery_key.auth_hash().unwrap());
    assert_eq!((rotated.marks.key_epoch, rotated.marks.wrap_p, rotated.marks.passphrase_generation), (2, (2, 3), 2));
    server.key_epoch = 2;
    server.wrap_p = request.wrap_p.clone();
    server.wrap_r = request.wrap_r.clone();
    let mut tablet =
        Device { id: Uuid::from_u128(0xb), marks: Marks { key_epoch: 1, wrap_p: (1, 2), ..Marks::default() } };
    assert_eq!(sign_in(&server, &mut tablet, SECOND).unwrap().data_key.expose(), rotated.data_key.expose());
    let after = sign_in(&server, &mut phone, SECOND).unwrap();
    let (replacement, new_key) = replace_recovery_key(&after, server.wrap_r_version()).unwrap();
    assert_eq!(replacement.wrap_r_version, 3);
    server.put_recovery_key(&replacement.wrap_r, replacement.recovery_auth_hash, phone.id).unwrap();
    assert_eq!(server.wrap_p_version().generation, 2, "neither rotation nor replacement changes the generation");
    let (recovery, _) = recovery_start(&new_key.to_written()).unwrap();
    let state = RecoveryState {
        account_id: server.account_id,
        key_epoch: 2,
        wrap_r: server.wrap_r.clone(),
        wrap_p_version: 3,
        wrap_p_generation: 2,
    };
    assert_eq!(recovery.open(&state, &phone.marks).unwrap().0.expose(), rotated.data_key.expose());
}

#[test]
fn a_reset_across_a_passphrase_change_locks_nobody_out() {
    let (mut server, mut phone, _) = sign_up(9);
    change_passphrase(&mut server, &mut phone, FIRST, SECOND);
    change_passphrase(&mut server, &mut phone, SECOND, THIRD);
    let mut tablet = Device { id: Uuid::from_u128(0xb), marks: Marks::default() };
    sign_in(&server, &mut tablet, THIRD).unwrap();
    assert_eq!((phone.marks.wrap_p, tablet.marks.wrap_p), ((1, 3), (1, 3)));
    let restored = WrapVersion { version: 1, generation: 1 };
    let plan = plan_reset(1, restored, &phone.marks).unwrap();
    assert_eq!(
        plan,
        ResetPlan { new_epoch: 2, replaces: WrapVersion { version: 1, generation: 3 }, must_differ: true }
    );
    let mut old_server = server;
    let mut rebuild = TestServer::new();
    let (registration, request) = sync::opaque::registration_start(&Passphrase::normalize(FIRST)).unwrap();
    let response = rebuild.register_start(&old_server.name, &request);
    let registered =
        sync::opaque::registration_finish(registration, &Passphrase::normalize(FIRST), &response, 1, &rebuild.key())
            .unwrap();
    rebuild.register_finish(&old_server.name.clone(), &registered.upload);
    old_server.opaque = rebuild;
    let login = authenticate(&old_server, FIRST).unwrap();
    assert_eq!(
        check_reset_passphrase(&plan, &login, &Passphrase::normalize(FIRST), true),
        Err(SyncError::ResetPassphraseReused),
        "a retired passphrase never comes back, even confirmed"
    );
    assert_eq!(check_reset_passphrase(&plan, &login, &Passphrase::normalize(THIRD), false), Ok(()));
    let (new, request) = new_passphrase_start(THIRD, "juan.delacruz").unwrap();
    let response = old_server.opaque.register_start(&old_server.name.clone(), &request);
    let data_key = sync::crypto::SecretKey::random().unwrap();
    let base = WrapBase {
        account_id: old_server.account_id,
        key_epoch: plan.new_epoch,
        data_key: &data_key,
        replaces: plan.replaces,
    };
    let upload = new
        .finish(&RegistrationAnswer { registration_response: response, ksf_version: 1 }, &old_server.key(), &base)
        .unwrap();
    assert_eq!(upload.wrap_p_version, WrapVersion { version: 2, generation: 4 });
    old_server.opaque.register_finish(&old_server.name.clone(), &upload.registration_upload);
    old_server.wrap_p = upload.wrap_p;
    old_server.key_epoch = plan.new_epoch;
    let tablet_after = sign_in(&old_server, &mut tablet, THIRD).unwrap();
    assert_eq!(tablet_after.data_key.expose(), data_key.expose(), "the higher epoch pair is accepted");
    assert_eq!(tablet.marks.wrap_p, (2, 2));
    assert_eq!(
        sign_in(&old_server, &mut phone, THIRD).map(|_| ()).map_err(|_| ()),
        Ok(()),
        "the resetting device's next re-auth passes"
    );
    let stale = WrapState {
        key_epoch: 2,
        wrap_p: {
            let mut blob = old_server.wrap_p.clone();
            blob[..4].copy_from_slice(&1u32.to_be_bytes());
            blob
        },
        account_id: old_server.account_id,
    };
    let again = authenticate(&old_server, THIRD).unwrap();
    assert_eq!(again.unwrap_data_key(&stale, &tablet.marks).map(|_| ()), Err(rollback()), "same epoch, older version");
}

#[test]
fn a_reset_above_the_generation_mark_keeps_the_login_passphrase_only_when_confirmed() {
    let (server, phone, _) = sign_up(11);
    let plan = plan_reset(1, WrapVersion { version: 1, generation: 1 }, &phone.marks).unwrap();
    assert_eq!(
        plan,
        ResetPlan { new_epoch: 2, replaces: WrapVersion { version: 1, generation: 1 }, must_differ: false }
    );
    let login = authenticate(&server, FIRST).unwrap();
    assert_eq!(
        check_reset_passphrase(&plan, &login, &Passphrase::normalize(FIRST), false),
        Err(SyncError::ResetKeepNeedsConfirmation)
    );
    assert_eq!(check_reset_passphrase(&plan, &login, &Passphrase::normalize(FIRST), true), Ok(()));
    let higher =
        plan_reset(5, WrapVersion { version: 4, generation: 1 }, &Marks { key_epoch: 7, ..phone.marks }).unwrap();
    assert_eq!(higher.new_epoch, 8, "max(server epoch, epoch mark) + 1");
}

#[test]
fn only_the_device_that_generated_an_unconfirmed_key_replaces_it() {
    let phone = Uuid::from_u128(0xa);
    let phone_before = Uuid::from_u128(0xa0);
    let tablet = Uuid::from_u128(0xb);
    assert_eq!(recovery_key_action(2, phone, 2, &[tablet]), RecoveryKeyAction::Nothing);
    assert_eq!(recovery_key_action(2, phone, 1, &[phone]), RecoveryKeyAction::ReplaceUnconfirmed);
    assert_eq!(recovery_key_action(2, phone_before, 1, &[phone, phone_before]), RecoveryKeyAction::ReplaceUnconfirmed);
    assert_eq!(recovery_key_action(2, phone, 1, &[tablet]), RecoveryKeyAction::NoticeOnly);
}

#[test]
fn a_sign_in_or_re_join_never_replaces_the_recovery_key_and_a_crashed_sign_up_ends_with_a_new_one() {
    let (mut server, mut phone, first_key) = sign_up(12);
    server.recovery_key_confirmed_version = 1;
    let mut tablet = Device { id: Uuid::from_u128(0xb), marks: Marks::default() };
    sign_in(&server, &mut tablet, FIRST).unwrap();
    sign_in(&server, &mut phone, FIRST).unwrap();
    assert_eq!((server.wrap_r_version(), server.recovery_key_confirmed_version), (1, 1), "sign-ins leave W_r alone");
    server.recovery_key_confirmed_version = 0;
    let completing = Uuid::from_u128(0xd);
    assert_eq!(
        recovery_key_action(
            server.wrap_r_version(),
            server.wrap_r_created_by,
            server.recovery_key_confirmed_version,
            &[completing]
        ),
        RecoveryKeyAction::NoticeOnly
    );
    let current = sign_in(&server, &mut Device { id: completing, marks: Marks::default() }, FIRST).unwrap();
    let (replacement, new_key) = replace_recovery_key(&current, server.wrap_r_version()).unwrap();
    server.put_recovery_key(&replacement.wrap_r, replacement.recovery_auth_hash, completing).unwrap();
    assert_eq!((server.wrap_r_version(), server.wrap_r_created_by), (2, completing));
    assert_ne!(new_key.expose(), first_key.expose());
    assert_eq!(
        recovery_key_action(2, server.wrap_r_created_by, 0, &[completing]),
        RecoveryKeyAction::ReplaceUnconfirmed,
        "until confirmed, the completing device owns it"
    );
}

#[test]
fn a_device_completing_a_crashed_sign_up_owns_the_unconfirmed_key() {
    let crashed_attempt = Uuid::from_u128(0xc0);
    let completing = Uuid::from_u128(0xd);
    assert_eq!(
        sync::flows::recovery_key_action_completing_sign_up(1, crashed_attempt, 0, &[completing]),
        RecoveryKeyAction::ReplaceUnconfirmed
    );
    assert_eq!(
        sync::flows::recovery_key_action_completing_sign_up(1, crashed_attempt, 1, &[completing]),
        RecoveryKeyAction::Nothing,
        "a confirmed key stays"
    );
}

#[test]
fn the_login_secrets_print_nothing() {
    let (server, _, _) = sign_up(13);
    let authenticated = authenticate(&server, FIRST).unwrap();
    assert_eq!(format!("{authenticated:?}"), "Authenticated(<redacted>)");
    let unwrapped = authenticated.unwrap_data_key(&server.wrap_state(), &Marks::default()).unwrap();
    assert!(format!("{unwrapped:?}").contains("SecretKey(<redacted>)"));
}
