//! The server side of OPAQUE (RFC 9807, `opaque-ke` 4.0.1, the app's suite; protocol §6, §14):
//! the `ServerSetup` secret, registration, and login with opaque-ke's dummy record for an unknown
//! account. The server never runs the key stretching (it is client-side only).

use opaque_ke::{
    CredentialFinalization, CredentialRequest, Identifiers, RegistrationRequest, RegistrationUpload, ServerLogin,
    ServerLoginParameters, ServerRegistration, ServerSetup,
};
use rand_core::{CryptoRng, CryptoRngCore, RngCore};
use sync::crypto::hkdf_sha256;
use sync::opaque::{Suite, OPAQUE_CONTEXT, SERVER_KEY_BYTES};
use uuid::Uuid;

use crate::constants::{DUMMY_ACCOUNT_LABEL, DUMMY_RECOVERY_LABEL, RECOVERY_AUTH_HASH_BYTES};

/// Any OS or test random source behind one concrete type, for the generic `opaque-ke` calls.
pub struct Rng<'source>(pub &'source mut dyn CryptoRngCore);

impl RngCore for Rng<'_> {
    fn next_u32(&mut self) -> u32 {
        self.0.next_u32()
    }

    fn next_u64(&mut self) -> u64 {
        self.0.next_u64()
    }

    fn fill_bytes(&mut self, dest: &mut [u8]) {
        self.0.fill_bytes(dest);
    }

    fn try_fill_bytes(&mut self, dest: &mut [u8]) -> Result<(), rand_core::Error> {
        self.0.try_fill_bytes(dest)
    }
}

impl CryptoRng for Rng<'_> {}

/// The server's OPAQUE secret: the OPRF seed and the static key pair. A Worker secret with an
/// offline copy kept by the owner (threat model §2); its public key is the app's pinned key.
pub struct OpaqueSetup(ServerSetup<Suite>);

impl std::fmt::Debug for OpaqueSetup {
    fn fmt(&self, formatter: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
        formatter.write_str("OpaqueSetup(<redacted>)")
    }
}

impl OpaqueSetup {
    /// A new random setup (the owner generates it once, offline).
    pub fn generate(rng: &mut dyn CryptoRngCore) -> Self {
        Self(ServerSetup::new(&mut Rng(rng)))
    }

    pub fn from_bytes(bytes: &[u8]) -> Option<Self> {
        ServerSetup::deserialize(bytes).ok().map(Self)
    }

    /// The serialized secret, for the owner's offline copy only.
    pub fn to_bytes(&self) -> Vec<u8> {
        self.0.serialize().to_vec()
    }

    /// The static public key the app pins (`PINNED_OPAQUE_SERVER_KEY`).
    pub fn public_key(&self) -> [u8; SERVER_KEY_BYTES] {
        self.0.keypair().public().serialize().into()
    }

    /// The stand-in account id of an unknown account name: stable per name and server, so a login
    /// for it looks and routes like a real one; only the server can tell it is not an account.
    pub fn dummy_account_id(&self, account_name: &str) -> Uuid {
        let mut bytes = [0u8; 16];
        let info = [DUMMY_ACCOUNT_LABEL.as_bytes(), account_name.as_bytes()].concat();
        if hkdf_sha256(&self.to_bytes(), None, &info, &mut bytes).is_err() {
            return Uuid::nil();
        }
        uuid::Builder::from_random_bytes(bytes).into_uuid()
    }

    /// The hash an unknown account's recovery is compared against, so both take the same work.
    pub fn dummy_recovery_hash(&self) -> [u8; RECOVERY_AUTH_HASH_BYTES] {
        let mut bytes = [0u8; RECOVERY_AUTH_HASH_BYTES];
        let _ignored = hkdf_sha256(&self.to_bytes(), None, DUMMY_RECOVERY_LABEL.as_bytes(), &mut bytes);
        bytes
    }

    /// The `registration_response` for `registration_request` under the credential identifier
    /// `account_name`; `None` for a malformed request.
    pub fn registration_response(&self, account_name: &str, request: &[u8]) -> Option<Vec<u8>> {
        let request = RegistrationRequest::<Suite>::deserialize(request).ok()?;
        let started = ServerRegistration::<Suite>::start(&self.0, request, account_name.as_bytes()).ok()?;
        Some(started.message.serialize().to_vec())
    }

    /// Starts a login against `password_file`, or against the dummy record when there is none:
    /// the state to keep and the `credential_response`. `None` for a malformed request.
    pub fn login_start(
        &self,
        rng: &mut dyn CryptoRngCore,
        password_file: Option<&[u8]>,
        account_name: &str,
        request: &[u8],
    ) -> Option<(Vec<u8>, Vec<u8>)> {
        let request = CredentialRequest::<Suite>::deserialize(request).ok()?;
        let record = match password_file {
            Some(bytes) => Some(ServerRegistration::<Suite>::deserialize(bytes).ok()?),
            None => None,
        };
        let parameters = ServerLoginParameters { context: Some(OPAQUE_CONTEXT), identifiers: Identifiers::default() };
        let started =
            ServerLogin::start(&mut Rng(rng), &self.0, record, request, account_name.as_bytes(), parameters).ok()?;
        Some((started.state.serialize().to_vec(), started.message.serialize().to_vec()))
    }
}

/// The password file of a `registration_upload`; `None` for a malformed upload.
pub fn password_file(upload: &[u8]) -> Option<Vec<u8>> {
    let upload = RegistrationUpload::<Suite>::deserialize(upload).ok()?;
    Some(ServerRegistration::<Suite>::finish(upload).serialize().to_vec())
}

/// Whether the client's `credential_finalization` proves the passphrase for the kept state.
pub fn login_finish(state: &[u8], finalization: &[u8]) -> bool {
    let Ok(state) = ServerLogin::<Suite>::deserialize(state) else {
        return false;
    };
    let Ok(finalization) = CredentialFinalization::<Suite>::deserialize(finalization) else {
        return false;
    };
    let parameters = ServerLoginParameters { context: Some(OPAQUE_CONTEXT), identifiers: Identifiers::default() };
    state.finish(finalization, parameters).is_ok()
}
