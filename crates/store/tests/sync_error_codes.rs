#![allow(clippy::unwrap_used, clippy::expect_used)]

use store::error::{ErrorCode, StoreError};
use sync::error::{SyncError, TamperCheck};
use sync::kind::EntityKind;

fn code_of(error: SyncError) -> ErrorCode {
    StoreError::Sync(error).code()
}

#[test]
fn every_sync_failure_reaches_the_user_as_its_own_code_with_its_values() {
    let cases = [
        (SyncError::ClockPoisoned, ErrorCode::SyncClockPoisoned),
        (SyncError::DeviceClockWrong, ErrorCode::SyncDeviceClockWrong),
        (
            SyncError::ValueTooLarge { kind: EntityKind::Setting },
            ErrorCode::SyncValueTooLarge { kind: EntityKind::Setting },
        ),
        (SyncError::AppTooOld, ErrorCode::SyncAppTooOld),
        (
            SyncError::TamperSuspected { check: TamperCheck::Rollback },
            ErrorCode::SyncTamperSuspected { check: TamperCheck::Rollback },
        ),
        (SyncError::KeyEpochChanged, ErrorCode::SyncKeyEpochChanged),
        (SyncError::CryptoFailed, ErrorCode::SyncCryptoFailed),
        (SyncError::RecoveryKeyTypo, ErrorCode::SyncRecoveryKeyTypo),
        (SyncError::PassphraseTooShort { min: 12 }, ErrorCode::SyncPassphraseTooShort { min: 12 }),
        (SyncError::PassphraseTooLong { max: 256 }, ErrorCode::SyncPassphraseTooLong { max: 256 }),
        (SyncError::PassphraseBlocklisted, ErrorCode::SyncPassphraseBlocklisted),
        (SyncError::PassphraseWeak, ErrorCode::SyncPassphraseWeak),
        (SyncError::AccountNameInvalid { min: 3, max: 64 }, ErrorCode::SyncAccountNameInvalid { min: 3, max: 64 }),
        (SyncError::LoginFailed, ErrorCode::SyncLoginFailed),
        (SyncError::ServerKeyMismatch, ErrorCode::SyncServerKeyMismatch),
        (SyncError::ResetPassphraseReused, ErrorCode::SyncResetPassphraseReused),
        (SyncError::ResetKeepNeedsConfirmation, ErrorCode::SyncResetKeepNeedsConfirmation),
    ];
    for (error, expected) in cases {
        assert_eq!(code_of(error), expected, "{}", error.code_name());
    }
}
