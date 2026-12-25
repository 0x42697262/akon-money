//! Test support for the OPAQUE tests: a real `opaque-ke` server in-process (the same crate the
//! client uses), a scripted random source and the RFC 9807 Appendix C.1.1 vector.
#![allow(dead_code, clippy::unwrap_used, clippy::expect_used, clippy::indexing_slicing)]

use std::collections::{HashMap, VecDeque};

use opaque_ke::ksf::Ksf;
use opaque_ke::{
    CredentialFinalization, CredentialRequest, Identifiers, RegistrationRequest, RegistrationUpload, ServerLogin,
    ServerLoginParameters, ServerRegistration, ServerSetup,
};
use rand_core::{CryptoRng, OsRng, RngCore};
use sync::opaque::{Argon2idKsf, ServerKey, SuiteWith, OPAQUE_CONTEXT};

pub fn hex(text: &str) -> Vec<u8> {
    (0..text.len()).step_by(2).map(|index| u8::from_str_radix(&text[index..index + 2], 16).unwrap()).collect()
}

/// Serves exactly the scripted bytes, in order; drawing past them fails the test.
pub struct ScriptedRng(VecDeque<u8>);

impl ScriptedRng {
    pub fn new(parts: &[&[u8]]) -> Self {
        Self(parts.iter().flat_map(|part| part.iter().copied()).collect())
    }

    pub fn is_empty(&self) -> bool {
        self.0.is_empty()
    }
}

impl RngCore for ScriptedRng {
    fn next_u32(&mut self) -> u32 {
        let mut bytes = [0; 4];
        self.fill_bytes(&mut bytes);
        u32::from_le_bytes(bytes)
    }

    fn next_u64(&mut self) -> u64 {
        let mut bytes = [0; 8];
        self.fill_bytes(&mut bytes);
        u64::from_le_bytes(bytes)
    }

    fn fill_bytes(&mut self, dest: &mut [u8]) {
        for byte in dest {
            *byte = self.0.pop_front().expect("the script ran out of random bytes");
        }
    }

    fn try_fill_bytes(&mut self, dest: &mut [u8]) -> Result<(), rand_core::Error> {
        self.fill_bytes(dest);
        Ok(())
    }
}

impl CryptoRng for ScriptedRng {}

/// An in-process OPAQUE server with password files by account name.
pub struct TestServer<K: Ksf = Argon2idKsf> {
    setup: ServerSetup<SuiteWith<K>>,
    records: HashMap<Vec<u8>, ServerRegistration<SuiteWith<K>>>,
}

impl TestServer<Argon2idKsf> {
    pub fn new() -> Self {
        Self { setup: ServerSetup::new(&mut OsRng), records: HashMap::new() }
    }
}

impl<K: Ksf> TestServer<K> {
    /// A server with a random setup for any key stretching.
    pub fn with_random_setup() -> Self {
        Self { setup: ServerSetup::new(&mut OsRng), records: HashMap::new() }
    }

    pub fn from_vector(vector: &Rfc9807Vector) -> Self {
        let mut bytes = vector.oprf_seed.clone();
        bytes.extend_from_slice(&vector.server_private_key);
        bytes.extend_from_slice(&vector.server_public_key);
        Self { setup: ServerSetup::deserialize(&bytes).unwrap(), records: HashMap::new() }
    }

    pub fn key(&self) -> ServerKey {
        ServerKey(self.setup.keypair().public().serialize().into())
    }

    pub fn register_start(&self, name: &[u8], request: &[u8]) -> Vec<u8> {
        let request = RegistrationRequest::deserialize(request).unwrap();
        ServerRegistration::<SuiteWith<K>>::start(&self.setup, request, name).unwrap().message.serialize().to_vec()
    }

    pub fn register_finish(&mut self, name: &[u8], upload: &[u8]) {
        let upload = RegistrationUpload::deserialize(upload).unwrap();
        self.records.insert(name.to_vec(), ServerRegistration::finish(upload));
    }

    pub fn login_start(&self, name: &[u8], request: &[u8]) -> (ServerLogin<SuiteWith<K>>, Vec<u8>) {
        self.login_start_with_context(&mut OsRng, name, request, OPAQUE_CONTEXT)
    }

    pub fn login_start_with_context<R: RngCore + CryptoRng>(
        &self,
        rng: &mut R,
        name: &[u8],
        request: &[u8],
        context: &[u8],
    ) -> (ServerLogin<SuiteWith<K>>, Vec<u8>) {
        let request = CredentialRequest::deserialize(request).unwrap();
        let parameters = ServerLoginParameters { context: Some(context), identifiers: Identifiers::default() };
        let started =
            ServerLogin::start(rng, &self.setup, self.records.get(name).cloned(), request, name, parameters).unwrap();
        (started.state, started.message.serialize().to_vec())
    }

    pub fn login_finish(&self, state: ServerLogin<SuiteWith<K>>, finalization: &[u8]) -> Result<Vec<u8>, String> {
        self.login_finish_with_context(state, finalization, OPAQUE_CONTEXT)
    }

    pub fn login_finish_with_context(
        &self,
        state: ServerLogin<SuiteWith<K>>,
        finalization: &[u8],
        context: &[u8],
    ) -> Result<Vec<u8>, String> {
        let finalization = CredentialFinalization::deserialize(finalization).map_err(|error| error.to_string())?;
        let parameters = ServerLoginParameters { context: Some(context), identifiers: Identifiers::default() };
        state.finish(finalization, parameters).map(|done| done.session_key.to_vec()).map_err(|error| error.to_string())
    }
}

/// RFC 9807 Appendix C.1.1, "OPAQUE-3DH Real Test Vector 1" (ristretto255-SHA512, identity KSF).
pub struct Rfc9807Vector {
    pub context: Vec<u8>,
    pub oprf_seed: Vec<u8>,
    pub credential_identifier: Vec<u8>,
    pub password: Vec<u8>,
    pub envelope_nonce: Vec<u8>,
    pub masking_nonce: Vec<u8>,
    pub server_private_key: Vec<u8>,
    pub server_public_key: Vec<u8>,
    pub server_nonce: Vec<u8>,
    pub client_nonce: Vec<u8>,
    pub client_keyshare_seed: Vec<u8>,
    pub server_keyshare_seed: Vec<u8>,
    pub blind_registration: Vec<u8>,
    pub blind_login: Vec<u8>,
    pub registration_request: Vec<u8>,
    pub registration_response: Vec<u8>,
    pub registration_upload: Vec<u8>,
    pub ke1: Vec<u8>,
    pub ke2: Vec<u8>,
    pub ke3: Vec<u8>,
    pub export_key: Vec<u8>,
    pub session_key: Vec<u8>,
}

pub fn rfc_9807_c_1_1() -> Rfc9807Vector {
    Rfc9807Vector {
        context: hex("4f50415155452d504f43"),
        oprf_seed: hex("f433d0227b0b9dd54f7c4422b600e764e47fb503f1f9a0f0a47c6606b054a7fdc65347f1a08f277e22358bbabe26f823fca82c7848e9a75661f4ec5d5c1989ef"),
        credential_identifier: hex("31323334"),
        password: hex("436f7272656374486f72736542617474657279537461706c65"),
        envelope_nonce: hex("ac13171b2f17bc2c74997f0fce1e1f35bec6b91fe2e12dbd323d23ba7a38dfec"),
        masking_nonce: hex("38fe59af0df2c79f57b8780278f5ae47355fe1f817119041951c80f612fdfc6d"),
        server_private_key: hex("47451a85372f8b3537e249d7b54188091fb18edde78094b43e2ba42b5eb89f0d"),
        server_public_key: hex("b2fe7af9f48cc502d016729d2fe25cdd433f2c4bc904660b2a382c9b79df1a78"),
        server_nonce: hex("71cd9960ecef2fe0d0f7494986fa3d8b2bb01963537e60efb13981e138e3d4a1"),
        client_nonce: hex("da7e07376d6d6f034cfa9bb537d11b8c6b4238c334333d1f0aebb380cae6a6cc"),
        client_keyshare_seed: hex("82850a697b42a505f5b68fcdafce8c31f0af2b581f063cf1091933541936304b"),
        server_keyshare_seed: hex("05a4f54206eef1ba2f615bc0aa285cb22f26d1153b5b40a1e85ff80da12f982f"),
        blind_registration: hex("76cfbfe758db884bebb33582331ba9f159720ca8784a2a070a265d9c2d6abe01"),
        blind_login: hex("6ecc102d2e7a7cf49617aad7bbe188556792d4acd60a1a8a8d2b65d4b0790308"),
        registration_request: hex("5059ff249eb1551b7ce4991f3336205bde44a105a032e747d21bf382e75f7a71"),
        registration_response: hex("7408a268083e03abc7097fc05b587834539065e86fb0c7b6342fcf5e01e5b019b2fe7af9f48cc502d016729d2fe25cdd433f2c4bc904660b2a382c9b79df1a78"),
        registration_upload: hex("76a845464c68a5d2f7e442436bb1424953b17d3e2e289ccbaccafb57ac5c36751ac5844383c7708077dea41cbefe2fa15724f449e535dd7dd562e66f5ecfb95864eadddec9db5874959905117dad40a4524111849799281fefe3c51fa82785c5ac13171b2f17bc2c74997f0fce1e1f35bec6b91fe2e12dbd323d23ba7a38dfec634b0f5b96109c198a8027da51854c35bee90d1e1c781806d07d49b76de6a28b8d9e9b6c93b9f8b64d16dddd9c5bfb5fea48ee8fd2f75012a8b308605cdd8ba5"),
        ke1: hex("c4dedb0ba6ed5d965d6f250fbe554cd45cba5dfcce3ce836e4aee778aa3cd44dda7e07376d6d6f034cfa9bb537d11b8c6b4238c334333d1f0aebb380cae6a6cc6e29bee50701498605b2c085d7b241ca15ba5c32027dd21ba420b94ce60da326"),
        ke2: hex("7e308140890bcde30cbcea28b01ea1ecfbd077cff62c4def8efa075aabcbb47138fe59af0df2c79f57b8780278f5ae47355fe1f817119041951c80f612fdfc6dd6ec60bcdb26dc455ddf3e718f1020490c192d70dfc7e403981179d8073d1146a4f9aa1ced4e4cd984c657eb3b54ced3848326f70331953d91b02535af44d9fedc80188ca46743c52786e0382f95ad85c08f6afcd1ccfbff95e2bdeb015b166c6b20b92f832cc6df01e0b86a7efd92c1c804ff865781fa93f2f20b446c8371b671cd9960ecef2fe0d0f7494986fa3d8b2bb01963537e60efb13981e138e3d4a1c4f62198a9d6fa9170c42c3c71f1971b29eb1d5d0bd733e40816c91f7912cc4a660c48dae03e57aaa38f3d0cffcfc21852ebc8b405d15bd6744945ba1a93438a162b6111699d98a16bb55b7bdddfe0fc5608b23da246e7bd73b47369169c5c90"),
        ke3: hex("4455df4f810ac31a6748835888564b536e6da5d9944dfea9e34defb9575fe5e2661ef61d2ae3929bcf57e53d464113d364365eb7d1a57b629707ca48da18e442"),
        export_key: hex("1ef15b4fa99e8a852412450ab78713aad30d21fa6966c9b8c9fb3262a970dc62950d4dd4ed62598229b1b72794fc0335199d9f7fcc6eaedde92cc04870e63f16"),
        session_key: hex("42afde6f5aca0cfa5c163763fbad55e73a41db6b41bc87b8e7b62214a8eedc6731fa3cb857d657ab9b3764b89a84e91ebcb4785166fbb02cedfcbdfda215b96f"),
    }
}
