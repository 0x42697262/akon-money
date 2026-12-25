//! The sealed identity file and the marks file (`docs/sync-protocol.md` §8, §14.7): what they
//! hold and how they are encoded. Sealing is a [`Sealer`]: AndroidKeyStore in the app (phase 5,
//! Kotlin, through the FFI), [`TestKeystoreSealer`] in tests. Neither file is ever in the database,
//! so no `.db` backup carries a device's identity, DK or token.

use std::collections::BTreeMap;

use uuid::Uuid;
use zeroize::Zeroizing;

use crate::crypto::{SecretKey, KEY_BYTES};
use crate::marks::Marks;

/// Bytes of a device token (§14.6).
pub const DEVICE_TOKEN_BYTES: usize = 32;
/// Plaintext tags and format of the two files.
const IDENTITY_MAGIC: &[u8; 4] = b"AKID";
const MARKS_MAGIC: &[u8; 4] = b"AKHW";
const FILE_FORMAT: u16 = 1;

/// Seals and unseals a file's plaintext with a key bound to this device. A blob sealed on another
/// device, or altered, does not unseal.
pub trait Sealer {
    fn seal(&self, plaintext: &[u8]) -> Result<Vec<u8>, SealFailed>;
    fn unseal(&self, sealed: &[u8]) -> Result<Zeroizing<Vec<u8>>, SealFailed>;
}

/// Sealing or unsealing failed (a key the OS invalidated, a blob from another device, a
/// transient keystore error). Carries nothing.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub struct SealFailed;

/// The device token. Wiped on drop; never printed.
#[derive(Clone, zeroize::Zeroize, zeroize::ZeroizeOnDrop)]
pub struct DeviceToken(Zeroizing<[u8; DEVICE_TOKEN_BYTES]>);

impl DeviceToken {
    pub fn from_bytes(bytes: [u8; DEVICE_TOKEN_BYTES]) -> Self {
        Self(Zeroizing::new(bytes))
    }

    pub fn expose(&self) -> &[u8; DEVICE_TOKEN_BYTES] {
        &self.0
    }
}

impl std::fmt::Debug for DeviceToken {
    fn fmt(&self, formatter: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
        formatter.write_str("DeviceToken(<redacted>)")
    }
}

/// The identity file (`sync-identity`, §14.7): the account, this device's id and token, and the
/// current epoch's DK.
#[derive(Debug, Clone)]
pub struct IdentityFile {
    pub account_id: Uuid,
    pub device_id: Uuid,
    pub key_epoch: u32,
    pub device_token: DeviceToken,
    pub data_key: SecretKey,
}

impl IdentityFile {
    /// The plaintext before sealing: magic, format, ids, epoch, token, DK.
    pub fn encode(&self) -> Zeroizing<Vec<u8>> {
        let mut bytes = Zeroizing::new(Vec::with_capacity(IDENTITY_BYTES));
        bytes.extend_from_slice(IDENTITY_MAGIC);
        bytes.extend_from_slice(&FILE_FORMAT.to_be_bytes());
        bytes.extend_from_slice(self.account_id.as_bytes());
        bytes.extend_from_slice(self.device_id.as_bytes());
        bytes.extend_from_slice(&self.key_epoch.to_be_bytes());
        bytes.extend_from_slice(self.device_token.expose());
        bytes.extend_from_slice(self.data_key.expose());
        bytes
    }

    /// Reads a plaintext; `None` for a wrong magic, format or length.
    pub fn decode(plaintext: &[u8]) -> Option<Self> {
        let rest = header(plaintext, IDENTITY_MAGIC)?;
        let (account_id, rest) = rest.split_first_chunk::<16>()?;
        let (device_id, rest) = rest.split_first_chunk::<16>()?;
        let (key_epoch, rest) = rest.split_first_chunk::<4>()?;
        let (token, rest) = rest.split_first_chunk::<DEVICE_TOKEN_BYTES>()?;
        let (data_key, rest) = rest.split_first_chunk::<KEY_BYTES>()?;
        rest.is_empty().then(|| Self {
            account_id: Uuid::from_bytes(*account_id),
            device_id: Uuid::from_bytes(*device_id),
            key_epoch: u32::from_be_bytes(*key_epoch),
            device_token: DeviceToken::from_bytes(*token),
            data_key: SecretKey::from_bytes(*data_key),
        })
    }
}

/// The marks file: the marks of every account this device has seen, kept across sign-out.
#[derive(Debug, Default, Clone, PartialEq, Eq)]
pub struct MarksFile {
    pub accounts: BTreeMap<Uuid, Marks>,
}

impl MarksFile {
    pub fn marks(&self, account_id: Uuid) -> Marks {
        self.accounts.get(&account_id).copied().unwrap_or_default()
    }

    /// Raises the stored marks of `account_id` to at least `marks`.
    pub fn raise(&mut self, account_id: Uuid, marks: &Marks) {
        let merged = self.marks(account_id).merged(marks);
        self.accounts.insert(account_id, merged);
    }

    pub fn encode(&self) -> Vec<u8> {
        let mut bytes = MARKS_MAGIC.to_vec();
        bytes.extend_from_slice(&FILE_FORMAT.to_be_bytes());
        bytes.extend_from_slice(&u32::try_from(self.accounts.len()).unwrap_or(u32::MAX).to_be_bytes());
        for (account_id, marks) in &self.accounts {
            bytes.extend_from_slice(account_id.as_bytes());
            bytes.extend_from_slice(&marks.key_epoch.to_be_bytes());
            bytes.extend_from_slice(&marks.wrap_p.0.to_be_bytes());
            bytes.extend_from_slice(&marks.wrap_p.1.to_be_bytes());
            bytes.extend_from_slice(&marks.passphrase_generation.to_be_bytes());
            bytes.extend_from_slice(&marks.head_seq.to_be_bytes());
            bytes.extend_from_slice(&marks.snapshot_base_seq.to_be_bytes());
        }
        bytes
    }

    pub fn decode(plaintext: &[u8]) -> Option<Self> {
        let rest = header(plaintext, MARKS_MAGIC)?;
        let (count, mut rest) = rest.split_first_chunk::<4>()?;
        let mut accounts = BTreeMap::new();
        for _ in 0..u32::from_be_bytes(*count) {
            let (account_id, tail) = rest.split_first_chunk::<16>()?;
            let (key_epoch, tail) = tail.split_first_chunk::<4>()?;
            let (wrap_epoch, tail) = tail.split_first_chunk::<4>()?;
            let (wrap_version, tail) = tail.split_first_chunk::<4>()?;
            let (generation, tail) = tail.split_first_chunk::<4>()?;
            let (head_seq, tail) = tail.split_first_chunk::<8>()?;
            let (snapshot_base_seq, tail) = tail.split_first_chunk::<8>()?;
            let marks = Marks {
                key_epoch: u32::from_be_bytes(*key_epoch),
                wrap_p: (u32::from_be_bytes(*wrap_epoch), u32::from_be_bytes(*wrap_version)),
                passphrase_generation: u32::from_be_bytes(*generation),
                head_seq: u64::from_be_bytes(*head_seq),
                snapshot_base_seq: u64::from_be_bytes(*snapshot_base_seq),
            };
            accounts.insert(Uuid::from_bytes(*account_id), marks);
            rest = tail;
        }
        rest.is_empty().then_some(Self { accounts })
    }
}

/// Plaintext bytes of the identity file.
const IDENTITY_BYTES: usize = 106;

/// The bytes after a matching magic and format.
fn header<'bytes>(plaintext: &'bytes [u8], magic: &[u8; 4]) -> Option<&'bytes [u8]> {
    let (found, rest) = plaintext.split_first_chunk::<4>()?;
    let (format, rest) = rest.split_first_chunk::<2>()?;
    (found == magic && u16::from_be_bytes(*format) == FILE_FORMAT).then_some(rest)
}

/// TEST ONLY, NOT ANDROIDKEYSTORE: seals with XChaCha20-Poly1305 under a key held in memory, so
/// tests can run the identity state machine and see that another device's blob does not open.
#[cfg(any(test, feature = "test-keystore"))]
pub struct TestKeystoreSealer {
    pub device_key: SecretKey,
}

#[cfg(any(test, feature = "test-keystore"))]
impl Sealer for TestKeystoreSealer {
    fn seal(&self, plaintext: &[u8]) -> Result<Vec<u8>, SealFailed> {
        let nonce: [u8; crate::crypto::XNONCE_BYTES] = crate::crypto::random_bytes().map_err(|_| SealFailed)?;
        let mut sealed = nonce.to_vec();
        let ciphertext = crate::crypto::xchacha_seal(&self.device_key, &nonce, b"test-keystore", plaintext)
            .map_err(|_| SealFailed)?;
        sealed.extend_from_slice(&ciphertext);
        Ok(sealed)
    }

    fn unseal(&self, sealed: &[u8]) -> Result<Zeroizing<Vec<u8>>, SealFailed> {
        let (nonce, ciphertext) = sealed.split_first_chunk::<{ crate::crypto::XNONCE_BYTES }>().ok_or(SealFailed)?;
        crate::crypto::xchacha_open(&self.device_key, nonce, b"test-keystore", ciphertext).ok_or(SealFailed)
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn identity() -> IdentityFile {
        IdentityFile {
            account_id: Uuid::from_u128(0x4f0c_2c4e_6a59_4c1e_9d55_0f6c_1d2b_9a10),
            device_id: Uuid::from_u128(0x0000_0000_0000_4000_8000_0000_0000_000a),
            key_epoch: 3,
            device_token: DeviceToken::from_bytes([0xd7; DEVICE_TOKEN_BYTES]),
            data_key: SecretKey::from_bytes([0xd8; KEY_BYTES]),
        }
    }

    fn phone() -> TestKeystoreSealer {
        TestKeystoreSealer { device_key: SecretKey::from_bytes([1; KEY_BYTES]) }
    }

    fn tablet() -> TestKeystoreSealer {
        TestKeystoreSealer { device_key: SecretKey::from_bytes([2; KEY_BYTES]) }
    }

    #[test]
    fn the_identity_file_round_trips_through_sealing() {
        let sealed = phone().seal(&identity().encode()).unwrap();
        let opened = IdentityFile::decode(&phone().unseal(&sealed).unwrap()).unwrap();
        assert_eq!(
            (opened.account_id, opened.device_id, opened.key_epoch),
            (identity().account_id, identity().device_id, 3)
        );
        assert_eq!(opened.device_token.expose(), identity().device_token.expose());
        assert_eq!(opened.data_key.expose(), identity().data_key.expose());
        assert_eq!(identity().encode().len(), 4 + 2 + 16 + 16 + 4 + 32 + 32);
    }

    #[test]
    fn a_blob_sealed_on_another_device_or_altered_does_not_open() {
        let sealed = phone().seal(&identity().encode()).unwrap();
        assert_eq!(tablet().unseal(&sealed).map(|_| ()), Err(SealFailed));
        let mut altered = sealed.clone();
        altered[30] ^= 1;
        assert_eq!(phone().unseal(&altered).map(|_| ()), Err(SealFailed));
    }

    #[test]
    fn a_plaintext_with_a_wrong_magic_format_or_length_does_not_decode() {
        let plaintext = identity().encode();
        assert!(IdentityFile::decode(&plaintext).is_some());
        assert!(IdentityFile::decode(&plaintext[..plaintext.len() - 1]).is_none());
        let mut longer = plaintext.to_vec();
        longer.push(0);
        assert!(IdentityFile::decode(&longer).is_none());
        let mut magic = plaintext.to_vec();
        magic[0] = b'X';
        assert!(IdentityFile::decode(&magic).is_none());
        let mut format = plaintext.to_vec();
        format[5] = 2;
        assert!(IdentityFile::decode(&format).is_none());
        assert!(IdentityFile::decode(&[]).is_none());
    }

    #[test]
    fn the_marks_file_round_trips_through_sealing_and_only_raises() {
        let first = Uuid::from_u128(1);
        let second = Uuid::from_u128(2);
        let mut file = MarksFile::default();
        let marks =
            Marks { key_epoch: 2, wrap_p: (2, 3), passphrase_generation: 2, head_seq: 40, snapshot_base_seq: 30 };
        file.raise(first, &marks);
        file.raise(second, &Marks { key_epoch: 1, head_seq: 7, ..Marks::default() });
        file.raise(first, &Marks { key_epoch: 2, head_seq: 10, ..Marks::default() });
        assert_eq!(file.marks(first), marks, "a lower head never lowers a mark");
        let sealed = phone().seal(&file.encode()).unwrap();
        let opened = MarksFile::decode(&phone().unseal(&sealed).unwrap()).unwrap();
        assert_eq!(opened, file);
        assert_eq!(opened.marks(Uuid::from_u128(3)), Marks::default());
        assert!(MarksFile::decode(&file.encode()[..10]).is_none());
        assert_eq!(MarksFile::decode(&MarksFile::default().encode()), Some(MarksFile::default()));
    }

    #[test]
    fn the_identity_prints_neither_dk_nor_the_token() {
        let printed = format!("{:?}", identity());
        assert!(printed.contains("SecretKey(<redacted>)") && printed.contains("DeviceToken(<redacted>)"));
        assert!(!printed.contains("215") && !printed.contains("216"), "{printed}");
    }
}
