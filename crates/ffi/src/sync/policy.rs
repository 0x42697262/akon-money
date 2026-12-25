//! The pure parts of sync the screens need while the user types: the passphrase policy and meter
//! (§13) and the recovery key's offline check (§14.1). Secrets arrive as UTF-8 bytes, which Rust
//! wipes after use.

use store::error::{sync_code, ErrorCode};
use sync::error::SyncError;
use sync::passphrase::{self, Passphrase, Strength};
use sync::recovery::RecoveryKey;
use zeroize::Zeroizing;

use crate::error::FfiError;
use crate::sync::records::{PassphraseAssessmentOut, PassphraseStrengthOut};

pub(crate) fn strength_out(strength: Strength) -> PassphraseStrengthOut {
    match strength {
        Strength::Weak => PassphraseStrengthOut::Weak,
        Strength::Fair => PassphraseStrengthOut::Fair,
        Strength::Strong => PassphraseStrengthOut::Strong,
    }
}

/// The typed secret as text; bytes that are not UTF-8 never came from a text field.
pub(crate) fn secret_text(bytes: Vec<u8>) -> Result<Zeroizing<String>, FfiError> {
    let bytes = Zeroizing::new(bytes);
    std::str::from_utf8(&bytes)
        .map(|text| Zeroizing::new(text.to_string()))
        .map_err(|_| FfiError::invalid(ErrorCode::SyncCryptoFailed))
}

/// The policy's refusal of `passphrase` for `account_name` (in the order of §13: length, blocklist,
/// meter) and the meter itself, so the screen shows both as the user types.
#[uniffi::export]
pub fn assess_passphrase(passphrase: Vec<u8>, account_name: String) -> Result<PassphraseAssessmentOut, FfiError> {
    let typed = secret_text(passphrase)?;
    let name = passphrase::normalize_account_name(&account_name).unwrap_or_default();
    let assessment = passphrase::estimate(&Passphrase::normalize(&typed), &name);
    let refusal = passphrase::check(&typed, &name).err().map(sync_code);
    Ok(PassphraseAssessmentOut {
        refusal,
        strength: strength_out(assessment.strength),
        guesses_log10: assessment.guesses_log10,
        offline_seconds: assessment.offline_seconds,
    })
}

/// Checks a typed recovery key offline: a typo is `SyncRecoveryKeyTypo` before anything is sent.
#[uniffi::export]
pub fn check_recovery_key(recovery_key: Vec<u8>) -> Result<(), FfiError> {
    let typed = secret_text(recovery_key)?;
    RecoveryKey::parse(&typed).map(|_| ()).map_err(|error: SyncError| FfiError::invalid(sync_code(error)))
}

/// The account name as the server will see it (§2: NFC, lowercase), or `SyncAccountNameInvalid`.
#[uniffi::export]
pub fn normalize_account_name(account_name: String) -> Result<String, FfiError> {
    passphrase::normalize_account_name(&account_name).map_err(|error| FfiError::invalid(sync_code(error)))
}

#[cfg(test)]
mod tests {
    use super::*;

    fn code_of(result: Result<(), FfiError>) -> ErrorCode {
        match result {
            Err(FfiError::Validation { code, .. }) => code,
            other => panic!("expected a validation failure, got {other:?}"),
        }
    }

    #[test]
    fn a_short_passphrase_is_refused_with_its_minimum_and_still_gets_a_meter() {
        let assessed = assess_passphrase(b"short one".to_vec(), "juan".into()).unwrap();
        assert_eq!(assessed.refusal, Some(ErrorCode::SyncPassphraseTooShort { min: 12 }));
        assert_eq!(assessed.strength, PassphraseStrengthOut::Weak);
    }

    #[test]
    fn a_blocklisted_or_a_context_passphrase_is_refused_and_a_long_random_one_is_strong() {
        let listed = assess_passphrase(b"Akon Money 2026!!".to_vec(), "juan".into()).unwrap();
        assert_eq!(listed.refusal, Some(ErrorCode::SyncPassphraseBlocklisted));
        let strong = assess_passphrase(b"lighthouse keepers count waves at dusk".to_vec(), "juan".into()).unwrap();
        assert_eq!(strong.refusal, None);
        assert_eq!(strong.strength, PassphraseStrengthOut::Strong);
        assert!(strong.offline_seconds > 0.0);
    }

    #[test]
    fn a_recovery_key_with_a_typo_is_caught_offline_and_a_good_one_passes() {
        let key = RecoveryKey::generate().unwrap();
        let written = key.to_written();
        check_recovery_key(written.as_bytes().to_vec()).unwrap();
        let mut typo: Vec<u8> = written.as_bytes().to_vec();
        typo[0] = if typo[0] == b'A' { b'B' } else { b'A' };
        assert_eq!(code_of(check_recovery_key(typo)), ErrorCode::SyncRecoveryKeyTypo);
    }

    #[test]
    fn account_names_are_normalized_or_refused_with_their_bounds() {
        assert_eq!(normalize_account_name("Juan.DelaCruz".into()).unwrap(), "juan.delacruz");
        let refused = normalize_account_name("ab".into()).map(|_| ());
        assert_eq!(code_of(refused), ErrorCode::SyncAccountNameInvalid { min: 3, max: 64 });
    }

    #[test]
    fn secret_bytes_that_are_not_text_are_refused() {
        assert_eq!(code_of(check_recovery_key(vec![0xff, 0xfe])), ErrorCode::SyncCryptoFailed);
    }
}
