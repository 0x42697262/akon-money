//! The client side of OPAQUE (RFC 9807, `opaque-ke` 4.0.1; `docs/sync-protocol.md` §6, §14):
//! registration (sign-up, passphrase change, recovery, a reset's re-registration) and login
//! (sign-in, re-auth, a reset login). The suite is OPRF ristretto255, TripleDH over ristretto255
//! with SHA-512, and Argon2id at `ARGON2_M_KIB`, `ARGON2_T`, `ARGON2_P` as the key stretching.
//! Every flow checks `ksf_version` before any key stretching and the pinned server key before
//! the upload or the `export_key` leaves this module.

use opaque_ke::errors::{InternalError, ProtocolError};
use opaque_ke::generic_array::{ArrayLength, GenericArray};
use opaque_ke::ksf::Ksf;
use opaque_ke::{
    CipherSuite, ClientLogin, ClientLoginFinishParameters, ClientRegistration, ClientRegistrationFinishParameters,
    CredentialResponse, Identifiers, RegistrationResponse, Ristretto255, TripleDh,
};
use rand_core::{CryptoRng, OsRng, RngCore};
use zeroize::Zeroize;

use crate::constants::{ARGON2_M_KIB, ARGON2_P, ARGON2_T, KSF_VERSION, PINNED_OPAQUE_SERVER_KEY};
use crate::crypto::{argon2id, Argon2Cost};
use crate::error::SyncError;
use crate::keys::ExportKey;
use crate::passphrase::Passphrase;

/// The OPAQUE context string every login binds (RFC 9807 §6.1), so a transcript of this app is
/// never valid for another application.
pub const OPAQUE_CONTEXT: &[u8] = b"akon-money/v1/opaque";
/// Bytes of a ristretto255 public key.
pub const SERVER_KEY_BYTES: usize = 32;
/// Argon2id salt inside the key stretching: 16 zero bytes, as `opaque-ke`'s own Argon2 support
/// uses (the OPRF output it stretches is already unique per user and server).
const KSF_SALT: [u8; 16] = [0; 16];

/// Argon2id at the protocol's parameters (`ksf_version` 1), through the accepted `argon2` 0.6.
#[derive(Debug, Default, Clone, Copy)]
pub struct Argon2idKsf;

impl Ksf for Argon2idKsf {
    fn hash<L: ArrayLength<u8>>(&self, input: GenericArray<u8, L>) -> Result<GenericArray<u8, L>, InternalError> {
        let cost = Argon2Cost { memory_kib: ARGON2_M_KIB, iterations: ARGON2_T, lanes: ARGON2_P };
        let mut output = GenericArray::default();
        argon2id(cost, &input, &KSF_SALT, None, None, &mut output).map_err(|_| InternalError::KsfError)?;
        Ok(output)
    }
}

/// The app's OPAQUE suite with key stretching `K`: [`Suite`] in the app, the identity function
/// in the RFC 9807 known-answer tests.
#[derive(Debug, Clone, Copy)]
pub struct SuiteWith<K>(std::marker::PhantomData<K>);

impl<K: Ksf> CipherSuite for SuiteWith<K> {
    type OprfCs = Ristretto255;
    type KeyExchange = TripleDh<Ristretto255, sha2_opaque::Sha512>;
    type Ksf = K;
}

/// The app's suite: Argon2id at `ksf_version` 1.
pub type Suite = SuiteWith<Argon2idKsf>;

/// The server's static OPAQUE public key the app pins (§6).
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub struct ServerKey(pub [u8; SERVER_KEY_BYTES]);

/// The pinned key of the production server, or [`SyncError::ServerKeyMismatch`] while none is
/// pinned (phase 4 sets it; until then every flow fails closed).
pub fn pinned_server_key() -> Result<ServerKey, SyncError> {
    PINNED_OPAQUE_SERVER_KEY.map(ServerKey).ok_or(SyncError::ServerKeyMismatch)
}

/// Refuses a `ksf_version` this app does not know, before any key stretching (§6).
pub fn check_ksf_version(ksf_version: u32) -> Result<(), SyncError> {
    if ksf_version == KSF_VERSION {
        Ok(())
    } else {
        Err(SyncError::AppTooOld)
    }
}

/// A registration between its two steps. Wiped on drop; never printed.
pub struct RegistrationState<K: Ksf = Argon2idKsf>(ClientRegistration<SuiteWith<K>>);

/// A login between its two steps. Wiped on drop; never printed.
pub struct LoginState<K: Ksf = Argon2idKsf>(ClientLogin<SuiteWith<K>>);

impl<K: Ksf> std::fmt::Debug for RegistrationState<K> {
    fn fmt(&self, formatter: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
        formatter.write_str("RegistrationState(<redacted>)")
    }
}

impl<K: Ksf> std::fmt::Debug for LoginState<K> {
    fn fmt(&self, formatter: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
        formatter.write_str("LoginState(<redacted>)")
    }
}

/// What a finished registration sends (`registration_upload`) and keeps (`export_key`).
pub struct Registered {
    pub upload: Vec<u8>,
    pub export_key: ExportKey,
}

/// What a finished login sends (`credential_finalization`) and keeps (`export_key`).
pub struct LoggedIn {
    pub finalization: Vec<u8>,
    pub export_key: ExportKey,
}

impl std::fmt::Debug for Registered {
    fn fmt(&self, formatter: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
        write!(
            formatter,
            "Registered {{ upload: <redacted, {} bytes>, export_key: {:?} }}",
            self.upload.len(),
            self.export_key
        )
    }
}

impl std::fmt::Debug for LoggedIn {
    fn fmt(&self, formatter: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
        write!(
            formatter,
            "LoggedIn {{ finalization: <redacted, {} bytes>, export_key: {:?} }}",
            self.finalization.len(),
            self.export_key
        )
    }
}

/// Starts a registration: the state to keep and the `registration_request` to send.
pub fn registration_start(passphrase: &Passphrase) -> Result<(RegistrationState, Vec<u8>), SyncError> {
    registration_start_with::<Argon2idKsf, _>(&mut OsRng, passphrase.as_bytes())
}

/// Finishes a registration with the server's `registration_response`.
pub fn registration_finish(
    state: RegistrationState,
    passphrase: &Passphrase,
    response: &[u8],
    ksf_version: u32,
    pinned: &ServerKey,
) -> Result<Registered, SyncError> {
    check_ksf_version(ksf_version)?;
    registration_finish_with::<Argon2idKsf, _>(&mut OsRng, state, passphrase.as_bytes(), response, pinned, None)
}

/// Starts a login: the state to keep and the `credential_request` to send.
pub fn login_start(passphrase: &Passphrase) -> Result<(LoginState, Vec<u8>), SyncError> {
    login_start_with::<Argon2idKsf, _>(&mut OsRng, passphrase.as_bytes())
}

/// Finishes a login with the server's `credential_response`. A wrong passphrase, or an unknown
/// account answered with a dummy record, is [`SyncError::LoginFailed`]; a server key other than
/// the pinned one is [`SyncError::ServerKeyMismatch`], and the `export_key` is dropped.
pub fn login_finish(
    state: LoginState,
    passphrase: &Passphrase,
    response: &[u8],
    ksf_version: u32,
    pinned: &ServerKey,
) -> Result<LoggedIn, SyncError> {
    check_ksf_version(ksf_version)?;
    login_finish_with::<Argon2idKsf, _>(
        &mut OsRng,
        state,
        passphrase.as_bytes(),
        response,
        pinned,
        OPAQUE_CONTEXT,
        None,
    )
}

/// [`registration_start`] for any suite and random source (the known-answer tests).
pub fn registration_start_with<K: Ksf, R: RngCore + CryptoRng>(
    rng: &mut R,
    password: &[u8],
) -> Result<(RegistrationState<K>, Vec<u8>), SyncError> {
    let started = ClientRegistration::<SuiteWith<K>>::start(rng, password).map_err(|_| SyncError::CryptoFailed)?;
    Ok((RegistrationState(started.state), started.message.serialize().to_vec()))
}

/// [`registration_finish`] for any suite and random source.
pub fn registration_finish_with<K: Ksf, R: RngCore + CryptoRng>(
    rng: &mut R,
    state: RegistrationState<K>,
    password: &[u8],
    response: &[u8],
    pinned: &ServerKey,
    ksf: Option<&K>,
) -> Result<Registered, SyncError> {
    let response = RegistrationResponse::<SuiteWith<K>>::deserialize(response).map_err(|_| SyncError::CryptoFailed)?;
    if response.serialize().get(response_key_range()) != Some(pinned.0.as_slice()) {
        return Err(SyncError::ServerKeyMismatch);
    }
    let parameters = ClientRegistrationFinishParameters::<SuiteWith<K>>::new(Identifiers::default(), ksf);
    let mut finished = state.0.finish(rng, password, response, parameters).map_err(|_| SyncError::CryptoFailed)?;
    let export_key = ExportKey::from_bytes(&finished.export_key);
    finished.export_key.as_mut_slice().zeroize();
    if finished.server_s_pk.serialize().as_slice() != pinned.0.as_slice() {
        return Err(SyncError::ServerKeyMismatch);
    }
    Ok(Registered { upload: finished.message.serialize().to_vec(), export_key })
}

/// [`login_start`] for any suite and random source.
pub fn login_start_with<K: Ksf, R: RngCore + CryptoRng>(
    rng: &mut R,
    password: &[u8],
) -> Result<(LoginState<K>, Vec<u8>), SyncError> {
    let started = ClientLogin::<SuiteWith<K>>::start(rng, password).map_err(|_| SyncError::CryptoFailed)?;
    Ok((LoginState(started.state), started.message.serialize().to_vec()))
}

/// [`login_finish`] for any suite, random source and context.
pub fn login_finish_with<K: Ksf, R: RngCore + CryptoRng>(
    rng: &mut R,
    state: LoginState<K>,
    password: &[u8],
    response: &[u8],
    pinned: &ServerKey,
    context: &[u8],
    ksf: Option<&K>,
) -> Result<LoggedIn, SyncError> {
    let response = CredentialResponse::<SuiteWith<K>>::deserialize(response).map_err(|_| SyncError::LoginFailed)?;
    let parameters = ClientLoginFinishParameters::<SuiteWith<K>>::new(Some(context), Identifiers::default(), ksf);
    let mut finished = state.0.finish(rng, password, response, parameters).map_err(|error| match error {
        ProtocolError::LibraryError(InternalError::KsfError) => SyncError::CryptoFailed,
        _ => SyncError::LoginFailed,
    })?;
    let export_key = ExportKey::from_bytes(&finished.export_key);
    finished.export_key.as_mut_slice().zeroize();
    finished.session_key.as_mut_slice().zeroize();
    if finished.server_s_pk.serialize().as_slice() != pinned.0.as_slice() {
        return Err(SyncError::ServerKeyMismatch);
    }
    Ok(LoggedIn { finalization: finished.message.serialize().to_vec(), export_key })
}

/// Where the server's public key sits in a serialized `registration_response`: after the
/// evaluated element (RFC 9807 §5.2.1), so it is checked before any key stretching.
fn response_key_range() -> std::ops::Range<usize> {
    SERVER_KEY_BYTES..SERVER_KEY_BYTES.saturating_mul(2)
}
