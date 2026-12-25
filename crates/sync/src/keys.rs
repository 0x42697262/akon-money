//! The key hierarchy (`docs/sync-protocol.md` §6): one random DK per key epoch, the sub-keys HKDF
//! derives from it, and the two wraps of DK the server stores, `W_p` (under a key from the OPAQUE
//! `export_key`) and `W_r` (under a key from the recovery key), each with its own version and, for
//! `W_p`, the passphrase generation, all bound in the AAD.

use uuid::Uuid;
use zeroize::Zeroizing;

use crate::crypto::{derive_key, random_bytes, xchacha_open, xchacha_seal, SecretKey, KEY_BYTES, XNONCE_BYTES};
use crate::error::{SyncError, TamperCheck};

/// HKDF labels (§6); each is also the `info` of its derivation, so no two keys share one.
pub const LABEL_OP: &str = "akon-money/v1/op";
pub const LABEL_SNAPSHOT: &str = "akon-money/v1/snapshot";
pub const LABEL_DEVICE_NAME: &str = "akon-money/v1/device-name";
pub const LABEL_WRAP_PASSPHRASE: &str = "akon-money/v1/wrap/passphrase";
pub const LABEL_WRAP_RECOVERY: &str = "akon-money/v1/wrap/recovery";
pub const LABEL_AUTH_RECOVERY: &str = "akon-money/v1/auth/recovery";

/// Bytes of the big-endian `u32` fields of a wrap (version, generation).
const WRAP_U32_BYTES: usize = 4;

/// The keys of one key epoch, derived from its DK.
#[derive(Debug, Clone)]
pub struct EpochKeys {
    pub epoch: u32,
    pub op: SecretKey,
    pub snapshot: SecretKey,
    pub device_name: SecretKey,
}

impl EpochKeys {
    /// `K_op[e]`, `K_snap[e]` and `K_name[e]` from `DK[e]` (§6).
    pub fn derive(epoch: u32, data_key: &SecretKey) -> Result<Self, SyncError> {
        let ikm = data_key.expose();
        Ok(Self {
            epoch,
            op: derive_key(ikm, LABEL_OP)?,
            snapshot: derive_key(ikm, LABEL_SNAPSHOT)?,
            device_name: derive_key(ikm, LABEL_DEVICE_NAME)?,
        })
    }
}

/// The OPAQUE `export_key` (64 bytes for the SHA-512 suite). Wiped on drop; never printed.
#[derive(Clone, zeroize::Zeroize, zeroize::ZeroizeOnDrop)]
pub struct ExportKey(Zeroizing<Vec<u8>>);

impl ExportKey {
    pub fn from_bytes(bytes: &[u8]) -> Self {
        Self(Zeroizing::new(bytes.to_vec()))
    }

    pub fn expose(&self) -> &[u8] {
        &self.0
    }

    /// `K_wrap_p` (§6).
    pub fn wrap_key(&self) -> Result<SecretKey, SyncError> {
        derive_key(self.expose(), LABEL_WRAP_PASSPHRASE)
    }
}

impl std::fmt::Debug for ExportKey {
    fn fmt(&self, formatter: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
        formatter.write_str("ExportKey(<redacted>)")
    }
}

/// The version fields a wrap carries in the clear (and binds in its AAD).
#[derive(Debug, Clone, Copy, PartialEq, Eq, PartialOrd, Ord)]
pub struct WrapVersion {
    pub version: u32,
    /// The passphrase generation (`W_p` only; `0` for `W_r`, which has none).
    pub generation: u32,
}

/// Which wrap: the label and whether the blob carries a generation.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum WrapKind {
    Passphrase,
    Recovery,
}

impl WrapKind {
    fn label(self) -> &'static str {
        match self {
            Self::Passphrase => LABEL_WRAP_PASSPHRASE,
            Self::Recovery => LABEL_WRAP_RECOVERY,
        }
    }

    fn has_generation(self) -> bool {
        self == Self::Passphrase
    }
}

/// The AAD of a wrap: label ‖ `account_id` ‖ u32 `key_epoch` ‖ u32 `version`, then u32
/// `passphrase_generation` for `W_p` (§6).
pub fn wrap_aad(kind: WrapKind, account_id: Uuid, key_epoch: u32, version: WrapVersion) -> Vec<u8> {
    let mut aad = kind.label().as_bytes().to_vec();
    aad.extend_from_slice(account_id.as_bytes());
    aad.extend_from_slice(&key_epoch.to_be_bytes());
    aad.extend_from_slice(&version.version.to_be_bytes());
    if kind.has_generation() {
        aad.extend_from_slice(&version.generation.to_be_bytes());
    }
    aad
}

/// Seals DK into a wrap blob under `wrap_key`: `u32 version ‖ [u32 generation ‖] nonce ‖
/// ciphertext`, with a fresh random nonce.
pub fn seal_wrap(
    kind: WrapKind,
    wrap_key: &SecretKey,
    account_id: Uuid,
    key_epoch: u32,
    version: WrapVersion,
    data_key: &SecretKey,
) -> Result<Vec<u8>, SyncError> {
    seal_wrap_with_nonce(kind, wrap_key, account_id, key_epoch, version, data_key, &random_bytes()?)
}

/// [`seal_wrap`] with an explicit nonce, for the frozen vectors.
pub fn seal_wrap_with_nonce(
    kind: WrapKind,
    wrap_key: &SecretKey,
    account_id: Uuid,
    key_epoch: u32,
    version: WrapVersion,
    data_key: &SecretKey,
    nonce: &[u8; XNONCE_BYTES],
) -> Result<Vec<u8>, SyncError> {
    let aad = wrap_aad(kind, account_id, key_epoch, version);
    let ciphertext = xchacha_seal(wrap_key, nonce, &aad, data_key.expose())?;
    let mut blob = version.version.to_be_bytes().to_vec();
    if kind.has_generation() {
        blob.extend_from_slice(&version.generation.to_be_bytes());
    }
    blob.extend_from_slice(nonce);
    blob.extend_from_slice(&ciphertext);
    Ok(blob)
}

/// The version fields of a wrap blob, read without the key (for the rollback check that runs
/// before any wrap is used); `None` when the blob is too short.
pub fn read_wrap_version(kind: WrapKind, blob: &[u8]) -> Option<WrapVersion> {
    split_wrap(kind, blob).map(|(version, _, _)| version)
}

fn split_wrap(kind: WrapKind, blob: &[u8]) -> Option<(WrapVersion, [u8; XNONCE_BYTES], &[u8])> {
    let (version, rest) = blob.split_first_chunk::<WRAP_U32_BYTES>()?;
    let (generation, rest) = if kind.has_generation() {
        let (generation, rest) = rest.split_first_chunk::<WRAP_U32_BYTES>()?;
        (u32::from_be_bytes(*generation), rest)
    } else {
        (0, rest)
    };
    let (nonce, ciphertext) = rest.split_first_chunk::<XNONCE_BYTES>()?;
    Some((WrapVersion { version: u32::from_be_bytes(*version), generation }, *nonce, ciphertext))
}

/// Opens a wrap blob; any change to the blob, the account, the epoch, the version or the
/// generation fails as [`TamperCheck::Aead`] (the server answered for an authenticated account).
pub fn open_wrap(
    kind: WrapKind,
    wrap_key: &SecretKey,
    account_id: Uuid,
    key_epoch: u32,
    blob: &[u8],
) -> Result<(WrapVersion, SecretKey), SyncError> {
    let tampered = SyncError::TamperSuspected { check: TamperCheck::Aead };
    let (version, nonce, ciphertext) = split_wrap(kind, blob).ok_or(tampered)?;
    let aad = wrap_aad(kind, account_id, key_epoch, version);
    let plaintext = xchacha_open(wrap_key, &nonce, &aad, ciphertext).ok_or(tampered)?;
    let bytes: [u8; KEY_BYTES] = plaintext.as_slice().try_into().map_err(|_| tampered)?;
    let data_key = SecretKey::from_bytes(bytes);
    let mut bytes = bytes;
    zeroize::Zeroize::zeroize(&mut bytes);
    Ok((version, data_key))
}

#[cfg(test)]
mod tests {
    use super::*;

    const ACCOUNT: Uuid = Uuid::from_u128(0x4f0c_2c4e_6a59_4c1e_9d55_0f6c_1d2b_9a10);
    const OTHER: Uuid = Uuid::from_u128(0x7777_0000_0000_4000_8000_0000_0000_0001);

    fn dk() -> SecretKey {
        SecretKey::from_bytes([0x11; KEY_BYTES])
    }

    fn wv(version: u32, generation: u32) -> WrapVersion {
        WrapVersion { version, generation }
    }

    #[test]
    fn every_sub_key_differs_and_depends_only_on_dk() {
        let keys = EpochKeys::derive(3, &dk()).unwrap();
        let all = [keys.op.expose(), keys.snapshot.expose(), keys.device_name.expose()];
        for (index, key) in all.iter().enumerate() {
            assert_ne!(**key, *dk().expose());
            for other in &all[index + 1..] {
                assert_ne!(key, other);
            }
        }
        let again = EpochKeys::derive(3, &dk()).unwrap();
        assert_eq!(again.op.expose(), keys.op.expose());
        assert_eq!(keys.epoch, 3);
        let other = EpochKeys::derive(3, &SecretKey::from_bytes([0x12; KEY_BYTES])).unwrap();
        assert_ne!(other.op.expose(), keys.op.expose());
    }

    #[test]
    fn the_wrap_aad_is_label_account_epoch_version_and_for_w_p_the_generation() {
        let mut expected = LABEL_WRAP_RECOVERY.as_bytes().to_vec();
        expected.extend_from_slice(ACCOUNT.as_bytes());
        expected.extend_from_slice(&7u32.to_be_bytes());
        expected.extend_from_slice(&2u32.to_be_bytes());
        assert_eq!(wrap_aad(WrapKind::Recovery, ACCOUNT, 7, wv(2, 0)), expected);
        let mut expected = LABEL_WRAP_PASSPHRASE.as_bytes().to_vec();
        expected.extend_from_slice(ACCOUNT.as_bytes());
        expected.extend_from_slice(&7u32.to_be_bytes());
        expected.extend_from_slice(&2u32.to_be_bytes());
        expected.extend_from_slice(&5u32.to_be_bytes());
        assert_eq!(wrap_aad(WrapKind::Passphrase, ACCOUNT, 7, wv(2, 5)), expected);
    }

    #[test]
    fn wraps_round_trip_and_carry_their_versions_in_the_clear() {
        let key = SecretKey::from_bytes([0x22; KEY_BYTES]);
        let w_p = seal_wrap(WrapKind::Passphrase, &key, ACCOUNT, 1, wv(3, 2), &dk()).unwrap();
        assert_eq!(w_p.len(), 4 + 4 + 24 + 32 + 16);
        assert_eq!(read_wrap_version(WrapKind::Passphrase, &w_p), Some(wv(3, 2)));
        let (version, opened) = open_wrap(WrapKind::Passphrase, &key, ACCOUNT, 1, &w_p).unwrap();
        assert_eq!((version, opened.expose()), (wv(3, 2), dk().expose()));
        let w_r = seal_wrap(WrapKind::Recovery, &key, ACCOUNT, 1, wv(1, 0), &dk()).unwrap();
        assert_eq!(w_r.len(), 4 + 24 + 32 + 16);
        assert_eq!(read_wrap_version(WrapKind::Recovery, &w_r), Some(wv(1, 0)));
        assert_eq!(open_wrap(WrapKind::Recovery, &key, ACCOUNT, 1, &w_r).unwrap().0, wv(1, 0));
        assert_ne!(seal_wrap(WrapKind::Recovery, &key, ACCOUNT, 1, wv(1, 0), &dk()).unwrap(), w_r, "fresh nonce");
    }

    #[test]
    fn a_wrap_with_an_altered_version_generation_account_epoch_or_kind_does_not_open() {
        let key = SecretKey::from_bytes([0x22; KEY_BYTES]);
        let aead = Err(SyncError::TamperSuspected { check: TamperCheck::Aead });
        let w_p = seal_wrap(WrapKind::Passphrase, &key, ACCOUNT, 1, wv(3, 2), &dk()).unwrap();
        for index in 0..8 {
            let mut altered = w_p.clone();
            altered[index] ^= 1;
            assert_eq!(open_wrap(WrapKind::Passphrase, &key, ACCOUNT, 1, &altered).map(|opened| opened.0), aead);
        }
        assert_eq!(open_wrap(WrapKind::Passphrase, &key, OTHER, 1, &w_p).map(|opened| opened.0), aead);
        assert_eq!(open_wrap(WrapKind::Passphrase, &key, ACCOUNT, 2, &w_p).map(|opened| opened.0), aead);
        assert_eq!(open_wrap(WrapKind::Recovery, &key, ACCOUNT, 1, &w_p).map(|opened| opened.0), aead);
        assert_eq!(open_wrap(WrapKind::Passphrase, &key, ACCOUNT, 1, &w_p[..20]).map(|opened| opened.0), aead);
        assert_eq!(read_wrap_version(WrapKind::Passphrase, &w_p[..7]), None);
    }

    #[test]
    fn recovery_after_a_passphrase_change_opens_w_r_at_version_1_while_w_p_is_at_version_2() {
        let export = ExportKey::from_bytes(&[0x33; 64]);
        let new_export = ExportKey::from_bytes(&[0x34; 64]);
        let recovery_wrap_key = SecretKey::from_bytes([0x44; KEY_BYTES]);
        let w_r = seal_wrap(WrapKind::Recovery, &recovery_wrap_key, ACCOUNT, 1, wv(1, 0), &dk()).unwrap();
        let _w_p1 = seal_wrap(WrapKind::Passphrase, &export.wrap_key().unwrap(), ACCOUNT, 1, wv(1, 1), &dk()).unwrap();
        let w_p2 =
            seal_wrap(WrapKind::Passphrase, &new_export.wrap_key().unwrap(), ACCOUNT, 1, wv(2, 2), &dk()).unwrap();
        let (version, from_recovery) = open_wrap(WrapKind::Recovery, &recovery_wrap_key, ACCOUNT, 1, &w_r).unwrap();
        assert_eq!(version, wv(1, 0));
        assert_eq!(from_recovery.expose(), dk().expose());
        assert!(open_wrap(WrapKind::Passphrase, &export.wrap_key().unwrap(), ACCOUNT, 1, &w_p2).is_err());
    }

    #[test]
    fn the_export_key_prints_no_byte() {
        assert_eq!(format!("{:?}", ExportKey::from_bytes(&[0xab; 64])), "ExportKey(<redacted>)");
    }
}
