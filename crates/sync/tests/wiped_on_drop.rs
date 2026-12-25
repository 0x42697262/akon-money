//! Every type that holds a secret wipes it on drop (gate A round 1, L4): the bound is checked at
//! compile time, so removing `ZeroizeOnDrop` from any of them fails the build of the tests.
#![allow(clippy::unwrap_used)]

use opaque_ke::{ClientLogin, ClientRegistration};
use sync::crypto::SecretKey;
use sync::identity::DeviceToken;
use sync::keys::ExportKey;
use sync::opaque::Suite;
use sync::passphrase::Passphrase;
use sync::recovery::RecoveryKey;
use zeroize::ZeroizeOnDrop;

fn wiped_on_drop<T: ZeroizeOnDrop>() -> &'static str {
    std::any::type_name::<T>()
}

#[test]
fn every_secret_holding_type_is_zeroize_on_drop() {
    let checked = [
        wiped_on_drop::<SecretKey>(),
        wiped_on_drop::<RecoveryKey>(),
        wiped_on_drop::<ExportKey>(),
        wiped_on_drop::<Passphrase>(),
        wiped_on_drop::<DeviceToken>(),
        wiped_on_drop::<ClientRegistration<Suite>>(),
        wiped_on_drop::<ClientLogin<Suite>>(),
    ];
    assert_eq!(checked.len(), 7);
}
