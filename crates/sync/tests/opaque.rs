//! The OPAQUE client (`sync::opaque`) against a real `opaque-ke` server run in-process: the RFC
//! 9807 Appendix C.1.1 known-answer vector through the wrapper (identity key stretching, scripted
//! randomness), and the app's flows with Argon2id.
#![allow(clippy::unwrap_used, clippy::expect_used, clippy::indexing_slicing)]

mod opaque_support;

use opaque_ke::ksf::Identity;
use opaque_support::{hex, ScriptedRng, TestServer};
use sync::error::SyncError;
use sync::opaque::{
    check_ksf_version, login_finish, login_finish_with, login_start, login_start_with, pinned_server_key,
    registration_finish, registration_finish_with, registration_start, registration_start_with, ServerKey,
};
use sync::passphrase::Passphrase;

const ACCOUNT: &[u8] = b"juan.delacruz";

fn passphrase(text: &str) -> Passphrase {
    Passphrase::normalize(text)
}

fn sign_up(server: &mut TestServer, text: &str) -> Vec<u8> {
    let (state, request) = registration_start(&passphrase(text)).unwrap();
    let response = server.register_start(ACCOUNT, &request);
    let registered = registration_finish(state, &passphrase(text), &response, 1, &server.key()).unwrap();
    server.register_finish(ACCOUNT, &registered.upload);
    registered.export_key.expose().to_vec()
}

fn log_in(server: &TestServer, name: &[u8], text: &str, pinned: &ServerKey) -> Result<Vec<u8>, SyncError> {
    let (state, request) = login_start(&passphrase(text)).unwrap();
    let (server_state, response) = server.login_start(name, &request);
    let logged_in = login_finish(state, &passphrase(text), &response, 1, pinned)?;
    server.login_finish(server_state, &logged_in.finalization).expect("the server accepts the finalization");
    Ok(logged_in.export_key.expose().to_vec())
}

#[test]
fn the_wrapper_reproduces_rfc_9807_appendix_c_1_1() {
    let vector = opaque_support::rfc_9807_c_1_1();
    let server = TestServer::<Identity>::from_vector(&vector);
    let pinned = ServerKey(vector.server_public_key.clone().try_into().unwrap());
    let mut client_rng = ScriptedRng::new(&[&vector.blind_registration, &[0; 32], &vector.envelope_nonce]);
    let (state, request) = registration_start_with::<Identity, _>(&mut client_rng, &vector.password).unwrap();
    assert_eq!(request, vector.registration_request);
    let response = server.register_start(&vector.credential_identifier, &request);
    assert_eq!(response, vector.registration_response);
    let registered =
        registration_finish_with::<Identity, _>(&mut client_rng, state, &vector.password, &response, &pinned, None)
            .unwrap();
    assert_eq!(registered.upload, vector.registration_upload);
    assert_eq!(registered.export_key.expose(), vector.export_key.as_slice());
    let mut server = server;
    server.register_finish(&vector.credential_identifier, &registered.upload);

    let mut client_rng =
        ScriptedRng::new(&[&vector.blind_login, &[0; 32], &vector.client_keyshare_seed, &vector.client_nonce]);
    let (state, ke1) = login_start_with::<Identity, _>(&mut client_rng, &vector.password).unwrap();
    assert_eq!(ke1, vector.ke1);
    let mut server_rng =
        ScriptedRng::new(&[&[0; 64], &vector.masking_nonce, &vector.server_keyshare_seed, &vector.server_nonce]);
    let (server_state, ke2) =
        server.login_start_with_context(&mut server_rng, &vector.credential_identifier, &ke1, &vector.context);
    assert_eq!(ke2, vector.ke2);
    let logged_in = login_finish_with::<Identity, _>(
        &mut client_rng,
        state,
        &vector.password,
        &ke2,
        &pinned,
        &vector.context,
        None,
    )
    .unwrap();
    assert_eq!(logged_in.finalization, vector.ke3);
    assert_eq!(logged_in.export_key.expose(), vector.export_key.as_slice());
    let session_key = server.login_finish_with_context(server_state, &logged_in.finalization, &vector.context);
    assert_eq!(session_key.unwrap(), vector.session_key);
    assert!(client_rng.is_empty() && server_rng.is_empty(), "every scripted byte was drawn");
}

#[test]
fn sign_up_then_sign_in_gives_the_same_export_key() {
    let mut server = TestServer::new();
    let at_sign_up = sign_up(&mut server, "lighthouse keepers count waves");
    let at_sign_in = log_in(&server, ACCOUNT, "lighthouse keepers count waves", &server.key()).unwrap();
    assert_eq!(at_sign_up, at_sign_in);
    assert_eq!(at_sign_up.len(), 64);
}

#[test]
fn a_wrong_passphrase_and_an_unknown_account_fail_the_same_way() {
    let mut server = TestServer::new();
    sign_up(&mut server, "lighthouse keepers count waves");
    assert_eq!(log_in(&server, ACCOUNT, "lighthouse keepers count wave", &server.key()), Err(SyncError::LoginFailed));
    assert_eq!(
        log_in(&server, b"nobody.here", "lighthouse keepers count waves", &server.key()),
        Err(SyncError::LoginFailed)
    );
}

#[test]
fn canonically_equivalent_passphrases_log_in_and_compatibility_forms_do_not() {
    let mut server = TestServer::new();
    let at_sign_up = sign_up(&mut server, "caf\u{e9} au lait \u{e9}t\u{e9} soir");
    let decomposed = log_in(&server, ACCOUNT, "cafe\u{301} au lait e\u{301}te\u{301} soir", &server.key()).unwrap();
    assert_eq!(decomposed, at_sign_up);
    let full_width = "caf\u{e9} au lait \u{e9}t\u{e9} \u{ff53}\u{ff4f}\u{ff49}\u{ff52}";
    assert_eq!(log_in(&server, ACCOUNT, full_width, &server.key()), Err(SyncError::LoginFailed));
}

#[test]
fn a_registration_response_from_another_server_key_aborts_before_the_upload() {
    let mut server = TestServer::new();
    let other = TestServer::new();
    let (state, request) = registration_start(&passphrase("lighthouse keepers count waves")).unwrap();
    let response = server.register_start(ACCOUNT, &request);
    let refused = registration_finish(state, &passphrase("lighthouse keepers count waves"), &response, 1, &other.key());
    assert_eq!(refused.map(|_| ()), Err(SyncError::ServerKeyMismatch));
    let impostor = TestServer::new();
    let (state, request) = registration_start(&passphrase("lighthouse keepers count waves")).unwrap();
    let response = impostor.register_start(ACCOUNT, &request);
    let refused =
        registration_finish(state, &passphrase("lighthouse keepers count waves"), &response, 1, &server.key());
    assert_eq!(refused.map(|_| ()), Err(SyncError::ServerKeyMismatch));
    let _ = &mut server;
}

#[test]
fn a_login_response_from_another_server_key_aborts_before_the_export_key_is_used() {
    let mut server = TestServer::new();
    sign_up(&mut server, "lighthouse keepers count waves");
    let other = TestServer::new();
    assert_eq!(
        log_in(&server, ACCOUNT, "lighthouse keepers count waves", &other.key()),
        Err(SyncError::ServerKeyMismatch)
    );
}

#[test]
fn an_unknown_ksf_version_stops_before_any_key_stretching() {
    assert_eq!(check_ksf_version(1), Ok(()));
    assert_eq!(check_ksf_version(2), Err(SyncError::AppTooOld));
    assert_eq!(check_ksf_version(0), Err(SyncError::AppTooOld));
    let mut server = TestServer::new();
    let (state, request) = registration_start(&passphrase("lighthouse keepers count waves")).unwrap();
    let response = server.register_start(ACCOUNT, &request);
    let refused =
        registration_finish(state, &passphrase("lighthouse keepers count waves"), &response, 2, &server.key());
    assert_eq!(refused.map(|_| ()), Err(SyncError::AppTooOld));
    sign_up(&mut server, "lighthouse keepers count waves");
    let (state, request) = login_start(&passphrase("lighthouse keepers count waves")).unwrap();
    let (_, response) = server.login_start(ACCOUNT, &request);
    let refused = login_finish(state, &passphrase("lighthouse keepers count waves"), &response, 2, &server.key());
    assert_eq!(refused.map(|_| ()), Err(SyncError::AppTooOld));
}

#[test]
fn a_re_registration_replaces_the_passphrase_and_the_export_key() {
    let mut server = TestServer::new();
    let first = sign_up(&mut server, "lighthouse keepers count waves");
    let second = sign_up(&mut server, "violet rain under copper bridges");
    assert_ne!(first, second);
    assert_eq!(log_in(&server, ACCOUNT, "violet rain under copper bridges", &server.key()).unwrap(), second);
    assert_eq!(log_in(&server, ACCOUNT, "lighthouse keepers count waves", &server.key()), Err(SyncError::LoginFailed));
}

/// Key stretching that counts its calls and stretches nothing.
#[derive(Default)]
struct CountingKsf;

static STRETCHES: std::sync::atomic::AtomicUsize = std::sync::atomic::AtomicUsize::new(0);

impl opaque_ke::ksf::Ksf for CountingKsf {
    fn hash<L: opaque_ke::generic_array::ArrayLength<u8>>(
        &self,
        input: opaque_ke::generic_array::GenericArray<u8, L>,
    ) -> Result<opaque_ke::generic_array::GenericArray<u8, L>, opaque_ke::errors::InternalError> {
        STRETCHES.fetch_add(1, std::sync::atomic::Ordering::SeqCst);
        Ok(input)
    }
}

#[test]
fn a_foreign_server_key_in_a_registration_response_stops_before_any_key_stretching() {
    let server = TestServer::<CountingKsf>::with_random_setup();
    let impostor = TestServer::<CountingKsf>::with_random_setup();
    let mut rng = rand_core::OsRng;
    let (state, request) = registration_start_with::<CountingKsf, _>(&mut rng, b"lighthouse keepers").unwrap();
    let response = impostor.register_start(ACCOUNT, &request);
    let refused = registration_finish_with::<CountingKsf, _>(
        &mut rng,
        state,
        b"lighthouse keepers",
        &response,
        &server.key(),
        None,
    );
    assert_eq!(refused.map(|_| ()), Err(SyncError::ServerKeyMismatch));
    assert_eq!(STRETCHES.load(std::sync::atomic::Ordering::SeqCst), 0, "no key stretching ran");
    let (state, request) = registration_start_with::<CountingKsf, _>(&mut rng, b"lighthouse keepers").unwrap();
    let response = server.register_start(ACCOUNT, &request);
    registration_finish_with::<CountingKsf, _>(&mut rng, state, b"lighthouse keepers", &response, &server.key(), None)
        .unwrap();
    assert_eq!(STRETCHES.load(std::sync::atomic::Ordering::SeqCst), 1, "the counter counts");
}

#[test]
fn no_production_key_is_pinned_yet_so_every_flow_fails_closed() {
    assert_eq!(pinned_server_key(), Err(SyncError::ServerKeyMismatch));
}

#[test]
fn a_flow_state_prints_nothing_secret() {
    let (registration, _) = registration_start(&passphrase("lighthouse keepers count waves")).unwrap();
    let (login, _) = login_start(&passphrase("lighthouse keepers count waves")).unwrap();
    assert_eq!(format!("{registration:?} {login:?}"), "RegistrationState(<redacted>) LoginState(<redacted>)");
}

#[test]
fn malformed_server_messages_are_errors_not_panics() {
    let server = TestServer::new();
    let (state, _) = registration_start(&passphrase("lighthouse keepers count waves")).unwrap();
    assert!(registration_finish(state, &passphrase("x"), &[1, 2, 3], 1, &server.key()).is_err());
    let (state, _) = login_start(&passphrase("lighthouse keepers count waves")).unwrap();
    assert_eq!(
        login_finish(state, &passphrase("x"), &[0; 7], 1, &server.key()).map(|_| ()),
        Err(SyncError::LoginFailed)
    );
    let _ = hex("00");
}
