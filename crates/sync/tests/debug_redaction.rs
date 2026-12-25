//! No request or answer struct of the account flows prints a wrap, an OPAQUE upload or a
//! finalization in `Debug` (gate A round 1, M1): phase 4 builds exactly these for the transport,
//! and one `{:?}` in a log must not carry them.
#![allow(clippy::unwrap_used, clippy::expect_used, clippy::indexing_slicing)]

mod opaque_support;

use opaque_support::TestServer;
use sync::crypto::SecretKey;
use sync::flows::{
    login_start, new_passphrase_start, recovery_start, replace_recovery_key, rotate, sign_up_start, LoginAnswer,
    RecoveryState, RegistrationAnswer, WrapBase, WrapState,
};
use sync::keys::WrapVersion;
use sync::marks::Marks;
use sync::opaque::{login_finish, login_start as opaque_login_start, registration_finish, registration_start};
use sync::passphrase::Passphrase;

const FIRST: &str = "lighthouse keepers count waves";
const SECOND: &str = "violet rain under copper bridges";

/// Every way a byte string can show up in a `Debug` print: Rust's list form and lowercase hex.
fn forms(bytes: &[u8]) -> Vec<String> {
    let window = &bytes[..bytes.len().min(12)];
    let list = format!("{window:?}");
    let list = list.trim_end_matches(']').to_string();
    let hex: String = window.iter().map(|byte| format!("{byte:02x}")).collect();
    vec![list, hex]
}

fn assert_hidden(printed: &str, what: &str, bytes: &[u8]) {
    for form in forms(bytes) {
        assert!(!printed.contains(&form), "{what} printed: {printed}");
    }
}

#[test]
fn no_request_or_answer_struct_prints_a_wrap_an_upload_or_a_finalization() {
    let mut server = TestServer::new();
    let (sign_up, request) = sign_up_start("juan.delacruz", FIRST).unwrap();
    let response = server.register_start(b"juan.delacruz", &request);
    let answer = RegistrationAnswer { registration_response: response, ksf_version: 1 };
    let (request, signed_up) = sign_up.finish(&answer, &server.key()).unwrap();
    server.register_finish(b"juan.delacruz", &request.registration_upload);
    let printed = format!("{request:?} {answer:?}");
    assert_hidden(&printed, "SignUpRequest W_p", &request.wrap_p);
    assert_hidden(&printed, "SignUpRequest W_r", &request.wrap_r);
    assert_hidden(&printed, "SignUpRequest upload", &request.registration_upload);
    assert_hidden(&printed, "the recovery auth hash", &request.recovery_auth_hash);
    assert!(printed.contains(&request.account_id.to_string()), "non-secret fields still print: {printed}");

    let wrap = WrapState { account_id: request.account_id, key_epoch: 1, wrap_p: request.wrap_p.clone() };
    assert_hidden(&format!("{wrap:?}"), "WrapState", &request.wrap_p);
    let recovery_state = RecoveryState {
        account_id: request.account_id,
        key_epoch: 1,
        wrap_r: request.wrap_r.clone(),
        wrap_p_version: 1,
        wrap_p_generation: 1,
    };
    assert_hidden(&format!("{recovery_state:?}"), "RecoveryState", &request.wrap_r);

    let (login, credential_request) = login_start(FIRST).unwrap();
    let (server_state, response) = server.login_start(b"juan.delacruz", &credential_request);
    let login_answer = LoginAnswer { credential_response: response, ksf_version: 1 };
    let (finalization, authenticated) = login.finish(&login_answer, &server.key()).unwrap();
    server.login_finish(server_state, &finalization).unwrap();
    let unwrapped = authenticated.unwrap_data_key(&wrap, &Marks::default()).unwrap();

    let (change, change_request) = new_passphrase_start(SECOND, "juan.delacruz").unwrap();
    let response = server.register_start(b"juan.delacruz", &change_request);
    let base = WrapBase {
        account_id: request.account_id,
        key_epoch: 1,
        data_key: &unwrapped.data_key,
        replaces: WrapVersion { version: 1, generation: 1 },
    };
    let upload = change
        .finish(&RegistrationAnswer { registration_response: response, ksf_version: 1 }, &server.key(), &base)
        .unwrap();
    let printed = format!("{upload:?}");
    assert_hidden(&printed, "PassphraseUpload W_p", &upload.wrap_p);
    assert_hidden(&printed, "PassphraseUpload upload", &upload.registration_upload);

    let (rotation, _) = rotate(&authenticated, &unwrapped, 1).unwrap();
    let printed = format!("{rotation:?}");
    assert_hidden(&printed, "RotationRequest W_p", &rotation.wrap_p);
    assert_hidden(&printed, "RotationRequest W_r", &rotation.wrap_r);
    assert_hidden(&printed, "RotationRequest hash", &rotation.recovery_auth_hash);

    let (replacement, _) = replace_recovery_key(&unwrapped, 1).unwrap();
    let printed = format!("{replacement:?}");
    assert_hidden(&printed, "RecoveryKeyRequest W_r", &replacement.wrap_r);
    assert_hidden(&printed, "RecoveryKeyRequest hash", &replacement.recovery_auth_hash);

    let (_, auth) = recovery_start(&signed_up.recovery_key.to_written()).unwrap();
    assert_hidden(&format!("{auth:?}"), "auth_r", auth.expose());

    let passphrase = Passphrase::normalize(FIRST);
    let (state, registration_request) = registration_start(&passphrase).unwrap();
    let response = server.register_start(b"other.account", &registration_request);
    let registered = registration_finish(state, &passphrase, &response, 1, &server.key()).unwrap();
    assert_hidden(&format!("{registered:?}"), "Registered upload", &registered.upload);
    server.register_finish(b"other.account", &registered.upload);
    let (state, credential_request) = opaque_login_start(&passphrase).unwrap();
    let (_, response) = server.login_start(b"other.account", &credential_request);
    let logged_in = login_finish(state, &passphrase, &response, 1, &server.key()).unwrap();
    assert_hidden(&format!("{logged_in:?}"), "LoggedIn finalization", &logged_in.finalization);
    let _ = SecretKey::from_bytes([0; 32]);
}
