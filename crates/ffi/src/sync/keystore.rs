//! The device keystore seam (§14.7): Kotlin seals and unseals with an AndroidKeyStore key, Rust
//! decides what is sealed. The plaintext (the identity file holds DK and the device token) crosses
//! only for the length of one seal or unseal call. Wiping is best effort: Kotlin wipes the array it
//! seals, Rust keeps what it unseals in `Zeroizing`, but the array an unseal returns and the
//! `RustBuffer` copies UniFFI makes on the way are freed without being zeroed.

use std::sync::Arc;

use sync::identity::{SealFailed, Sealer};
use zeroize::Zeroizing;

/// A seal or unseal the keystore refused (a key the OS invalidated, a transient error). Carries
/// nothing.
#[derive(Debug, thiserror::Error, uniffi::Error)]
pub enum KeystoreFailure {
    #[error("the keystore refused")]
    Refused,
}

impl From<uniffi::UnexpectedUniFFICallbackError> for KeystoreFailure {
    fn from(_: uniffi::UnexpectedUniFFICallbackError) -> Self {
        Self::Refused
    }
}

/// Implemented in Kotlin with AndroidKeyStore (AES-256-GCM, no user-authentication requirement so
/// background sync works, O-15).
#[uniffi::export(with_foreign)]
pub trait KeystoreSealer: Send + Sync {
    fn seal(&self, plaintext: Vec<u8>) -> Result<Vec<u8>, KeystoreFailure>;
    fn unseal(&self, sealed: Vec<u8>) -> Result<Vec<u8>, KeystoreFailure>;
}

/// The Rust [`Sealer`] over the Kotlin keystore.
pub(crate) struct ForeignSealer(pub(crate) Arc<dyn KeystoreSealer>);

impl Sealer for ForeignSealer {
    fn seal(&self, plaintext: &[u8]) -> Result<Vec<u8>, SealFailed> {
        self.0.seal(plaintext.to_vec()).map_err(|_| SealFailed)
    }

    fn unseal(&self, sealed: &[u8]) -> Result<Zeroizing<Vec<u8>>, SealFailed> {
        self.0.unseal(sealed.to_vec()).map(Zeroizing::new).map_err(|_| SealFailed)
    }
}
