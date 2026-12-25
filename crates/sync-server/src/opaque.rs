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

use subtle::ConstantTimeEq;

use crate::constants::{
    BOUND_NONCE_BYTES, BOUND_TAG_BYTES, DUMMY_ACCOUNT_LABEL, DUMMY_RECOVERY_LABEL, LOGIN_ID_ACCOUNT_BYTES,
    LOGIN_ID_TAG_LABEL, RECOVERY_AUTH_HASH_BYTES, STAND_IN_LOGIN_ID_TAG_LABEL, TOKEN_BYTES, TOKEN_TAG_LABEL,
};

/// What a `login_id` names: the account it routes to, its nonce, and whether it is the login of an
/// unknown name's stand-in (which finishes `LoginFailed` without calling any account).
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct OpenedLoginId {
    pub account_id: Uuid,
    pub nonce: Vec<u8>,
    pub stand_in: bool,
}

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

    /// The tag that binds `nonce` to `account_id` under the server secret; `None` only if the key
    /// derivation fails, which every caller treats as a refusal.
    fn bound_tag(&self, label: &str, account_id: Uuid, nonce: &[u8]) -> Option<[u8; BOUND_TAG_BYTES]> {
        let mut tag = [0u8; BOUND_TAG_BYTES];
        let info = [label.as_bytes(), account_id.as_bytes().as_slice(), nonce].concat();
        hkdf_sha256(&self.to_bytes(), None, &info, &mut tag).ok().map(|()| tag)
    }

    fn tag_matches(&self, label: &str, account_id: Uuid, nonce: &[u8], tag: &[u8]) -> bool {
        self.bound_tag(label, account_id, nonce).is_some_and(|expected| bool::from(expected.ct_eq(tag)))
    }

    /// A new device, reauth or recovery token of `account_id`.
    pub fn bound_token(&self, rng: &mut dyn CryptoRngCore, account_id: Uuid) -> Option<[u8; TOKEN_BYTES]> {
        let mut nonce = [0u8; BOUND_NONCE_BYTES];
        rng.fill_bytes(&mut nonce);
        let tag = self.bound_tag(TOKEN_TAG_LABEL, account_id, &nonce)?;
        let mut token = [0u8; TOKEN_BYTES];
        let (head, tail) = token.split_at_mut(BOUND_NONCE_BYTES);
        head.copy_from_slice(&nonce);
        tail.copy_from_slice(&tag);
        Some(token)
    }

    /// Whether `token` was issued by this server for `account_id` (not whether it is still valid:
    /// only the account knows that).
    pub fn is_bound_token(&self, account_id: Uuid, token: &[u8]) -> bool {
        token.len() == TOKEN_BYTES
            && token
                .split_at_checked(BOUND_NONCE_BYTES)
                .is_some_and(|(nonce, tag)| self.tag_matches(TOKEN_TAG_LABEL, account_id, nonce, tag))
    }

    /// The `login_id` of a login of `account_id` with `nonce`; `stand_in` for an unknown name.
    pub fn login_id(&self, account_id: Uuid, nonce: &[u8], stand_in: bool) -> Option<Vec<u8>> {
        let label = if stand_in { STAND_IN_LOGIN_ID_TAG_LABEL } else { LOGIN_ID_TAG_LABEL };
        let tag = self.bound_tag(label, account_id, nonce)?;
        Some([account_id.as_bytes().as_slice(), nonce, tag.as_slice()].concat())
    }

    /// What a `login_id` this server issued names; `None` for one it never issued.
    pub fn open_login_id(&self, login_id: &[u8]) -> Option<OpenedLoginId> {
        let (account, rest) = login_id.split_first_chunk::<LOGIN_ID_ACCOUNT_BYTES>()?;
        let (nonce, tag) = rest.split_at_checked(BOUND_NONCE_BYTES)?;
        if tag.len() != BOUND_TAG_BYTES {
            return None;
        }
        let account_id = Uuid::from_bytes(*account);
        let opened = |stand_in| Some(OpenedLoginId { account_id, nonce: nonce.to_vec(), stand_in });
        if self.tag_matches(LOGIN_ID_TAG_LABEL, account_id, nonce, tag) {
            return opened(false);
        }
        if self.tag_matches(STAND_IN_LOGIN_ID_TAG_LABEL, account_id, nonce, tag) {
            return opened(true);
        }
        None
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

#[cfg(test)]
mod tests {
    #![allow(clippy::unwrap_used, clippy::indexing_slicing)]

    use rand_core::OsRng;

    use super::*;

    const ACCOUNT: Uuid = Uuid::from_u128(0xa);
    const OTHER: Uuid = Uuid::from_u128(0xb);

    #[test]
    fn a_bound_token_with_any_one_byte_changed_is_refused() {
        let setup = OpaqueSetup::generate(&mut OsRng);
        let token = setup.bound_token(&mut OsRng, ACCOUNT).unwrap();
        assert!(setup.is_bound_token(ACCOUNT, &token));
        for index in 0..TOKEN_BYTES {
            let mut changed = token;
            changed[index] ^= 0x01;
            assert!(!setup.is_bound_token(ACCOUNT, &changed), "byte {index} changed");
        }
        assert!(!setup.is_bound_token(ACCOUNT, &token[..TOKEN_BYTES - 1]), "a short token");
    }

    #[test]
    fn a_bound_token_belongs_to_its_account_and_its_server_only() {
        let setup = OpaqueSetup::generate(&mut OsRng);
        let token = setup.bound_token(&mut OsRng, ACCOUNT).unwrap();
        assert!(!setup.is_bound_token(OTHER, &token), "another account's id");
        let other_server = OpaqueSetup::generate(&mut OsRng);
        assert!(!other_server.is_bound_token(ACCOUNT, &token), "another server secret");
    }

    #[test]
    fn a_login_id_with_any_one_byte_changed_is_refused() {
        let setup = OpaqueSetup::generate(&mut OsRng);
        let login_id = setup.login_id(ACCOUNT, &[3; BOUND_NONCE_BYTES], false).unwrap();
        assert!(setup.open_login_id(&login_id).is_some_and(|opened| !opened.stand_in));
        for index in 0..login_id.len() {
            let mut changed = login_id.clone();
            changed[index] ^= 0x01;
            assert_eq!(setup.open_login_id(&changed), None, "byte {index} changed");
        }
    }
}
