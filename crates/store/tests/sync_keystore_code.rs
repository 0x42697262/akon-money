//! Phase 5: a keystore that cannot seal reaches the user as `SyncKeystoreFailed`, never as a
//! generic storage failure, so the app can say that the phone's secure key storage failed.
#![allow(clippy::unwrap_used, clippy::expect_used)]

mod support;

use store::error::ErrorCode;
use store::sync::identity_file::IdentityStore;
use support::{scratch_dir, ACCOUNT, DEVICE_A};
use sync::crypto::SecretKey;
use sync::identity::{DeviceToken, IdentityFile, SealFailed, Sealer};
use sync::marks::Marks;
use zeroize::Zeroizing;

struct BrokenKeystore;

impl Sealer for BrokenKeystore {
    fn seal(&self, _plaintext: &[u8]) -> Result<Vec<u8>, SealFailed> {
        Err(SealFailed)
    }

    fn unseal(&self, _sealed: &[u8]) -> Result<Zeroizing<Vec<u8>>, SealFailed> {
        Err(SealFailed)
    }
}

fn identity() -> IdentityFile {
    IdentityFile {
        account_id: ACCOUNT,
        device_id: DEVICE_A,
        key_epoch: 1,
        device_token: DeviceToken::from_bytes([0x11; 32]),
        data_key: SecretKey::from_bytes([0x22; 32]),
    }
}

#[test]
fn a_keystore_that_cannot_seal_the_identity_or_the_marks_is_reported_as_a_keystore_failure() {
    let dir = scratch_dir("keystore-code");
    let files = IdentityStore::new(&dir, &BrokenKeystore);
    let written = files.write(&identity()).expect_err("nothing seals");
    assert_eq!(written.code(), ErrorCode::SyncKeystoreFailed);
    let raised = files.raise_marks(ACCOUNT, &Marks::default()).expect_err("nothing seals");
    assert_eq!(raised.code(), ErrorCode::SyncKeystoreFailed);
}
