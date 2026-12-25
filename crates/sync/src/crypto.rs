//! The crypto primitives every sync key and wrap is built from (`docs/sync-protocol.md` §6, §18):
//! XChaCha20-Poly1305 from `chacha20poly1305`, HKDF-SHA256 from `hkdf` and `sha2`, Argon2id from
//! `argon2`, and the OS random generator through `rand_core`. No primitive is written here; this
//! module only fixes how they are called and keeps every secret in a type that is wiped on drop and
//! never printed.

use argon2::{Algorithm, Argon2, AssociatedData, ParamsBuilder, Version};
use chacha20poly1305::aead::{Aead, KeyInit, Nonce, Payload};
use chacha20poly1305::{AeadInOut, XChaCha20Poly1305};
use hkdf::Hkdf;
use rand_core::{OsRng, RngCore};
use sha2::Sha256;
use uuid::Uuid;
use zeroize::{Zeroize, ZeroizeOnDrop, Zeroizing};

use crate::error::SyncError;

/// Bytes of every symmetric key and of DK (§6).
pub const KEY_BYTES: usize = 32;
/// Bytes of an XChaCha20-Poly1305 nonce.
pub const XNONCE_BYTES: usize = 24;
/// Bytes of the Poly1305 tag after every ciphertext.
pub const AEAD_TAG_BYTES: usize = 16;

/// A 32-byte secret: DK, a derived key, the recovery key. Wiped on drop; `Debug` prints no byte.
#[derive(Clone, Zeroize, ZeroizeOnDrop)]
pub struct SecretKey([u8; KEY_BYTES]);

impl SecretKey {
    pub fn from_bytes(bytes: [u8; KEY_BYTES]) -> Self {
        Self(bytes)
    }

    /// 32 fresh bytes from the OS random generator.
    pub fn random() -> Result<Self, SyncError> {
        random_bytes().map(Self)
    }

    /// The raw bytes, for the one call that needs them.
    pub fn expose(&self) -> &[u8; KEY_BYTES] {
        &self.0
    }
}

impl std::fmt::Debug for SecretKey {
    fn fmt(&self, formatter: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
        formatter.write_str("SecretKey(<redacted>)")
    }
}

/// `N` bytes from the OS random generator; a generator failure is [`SyncError::CryptoFailed`],
/// never a panic.
pub fn random_bytes<const N: usize>() -> Result<[u8; N], SyncError> {
    let mut bytes = [0u8; N];
    OsRng.try_fill_bytes(&mut bytes).map_err(|_| SyncError::CryptoFailed)?;
    Ok(bytes)
}

/// A random UUIDv4 (account, device, op ids; §2).
pub fn random_uuid() -> Result<Uuid, SyncError> {
    random_bytes::<16>().map(|bytes| uuid::Builder::from_random_bytes(bytes).into_uuid())
}

/// HKDF-SHA256 (RFC 5869) of `ikm` with `salt` and `info` into `okm`.
pub fn hkdf_sha256(ikm: &[u8], salt: Option<&[u8]>, info: &[u8], okm: &mut [u8]) -> Result<(), SyncError> {
    Hkdf::<Sha256>::new(salt, ikm).expand(info, okm).map_err(|_| SyncError::CryptoFailed)
}

/// A key derived from `ikm` with no salt and the label as `info` (§6).
pub fn derive_key(ikm: &[u8], label: &str) -> Result<SecretKey, SyncError> {
    let mut okm = Zeroizing::new([0u8; KEY_BYTES]);
    hkdf_sha256(ikm, None, label.as_bytes(), okm.as_mut())?;
    Ok(SecretKey::from_bytes(*okm))
}

/// Seals `plaintext` under any RustCrypto AEAD; the tag follows the ciphertext.
pub fn aead_seal<A: KeyInit + AeadInOut>(
    key: &[u8],
    nonce: &[u8],
    aad: &[u8],
    plaintext: &[u8],
) -> Result<Vec<u8>, SyncError> {
    let cipher = A::new_from_slice(key).map_err(|_| SyncError::CryptoFailed)?;
    let nonce = Nonce::<A>::try_from(nonce).map_err(|_| SyncError::CryptoFailed)?;
    cipher.encrypt(&nonce, Payload { msg: plaintext, aad }).map_err(|_| SyncError::CryptoFailed)
}

/// Opens what [`aead_seal`] sealed; `None` for any change to the key, nonce, AAD or ciphertext.
pub fn aead_open<A: KeyInit + AeadInOut>(
    key: &[u8],
    nonce: &[u8],
    aad: &[u8],
    ciphertext: &[u8],
) -> Option<Zeroizing<Vec<u8>>> {
    let cipher = A::new_from_slice(key).ok()?;
    let nonce = Nonce::<A>::try_from(nonce).ok()?;
    cipher.decrypt(&nonce, Payload { msg: ciphertext, aad }).ok().map(Zeroizing::new)
}

/// XChaCha20-Poly1305 with an explicit nonce; every caller but the known-answer tests passes a
/// fresh random nonce ([`random_bytes`]).
pub fn xchacha_seal(
    key: &SecretKey,
    nonce: &[u8; XNONCE_BYTES],
    aad: &[u8],
    plaintext: &[u8],
) -> Result<Vec<u8>, SyncError> {
    aead_seal::<XChaCha20Poly1305>(key.expose(), nonce, aad, plaintext)
}

/// Opens an XChaCha20-Poly1305 ciphertext; `None` when it does not authenticate.
pub fn xchacha_open(
    key: &SecretKey,
    nonce: &[u8; XNONCE_BYTES],
    aad: &[u8],
    ciphertext: &[u8],
) -> Option<Zeroizing<Vec<u8>>> {
    aead_open::<XChaCha20Poly1305>(key.expose(), nonce, aad, ciphertext)
}

/// Argon2id cost parameters.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub struct Argon2Cost {
    pub memory_kib: u32,
    pub iterations: u32,
    pub lanes: u32,
}

/// Argon2id version 0x13 (RFC 9106) of `password` into `out`, with an optional secret and
/// associated data.
pub fn argon2id(
    cost: Argon2Cost,
    password: &[u8],
    salt: &[u8],
    secret: Option<&[u8]>,
    associated_data: Option<&[u8]>,
    out: &mut [u8],
) -> Result<(), SyncError> {
    let mut builder = ParamsBuilder::new();
    builder.m_cost(cost.memory_kib).t_cost(cost.iterations).p_cost(cost.lanes).output_len(out.len());
    if let Some(data) = associated_data {
        builder.data(AssociatedData::new(data).map_err(|_| SyncError::CryptoFailed)?);
    }
    let params = builder.build().map_err(|_| SyncError::CryptoFailed)?;
    let hasher = match secret {
        Some(secret) => Argon2::new_with_secret(secret, Algorithm::Argon2id, Version::V0x13, params)
            .map_err(|_| SyncError::CryptoFailed)?,
        None => Argon2::new(Algorithm::Argon2id, Version::V0x13, params),
    };
    hasher.hash_password_into(password, salt, out).map_err(|_| SyncError::CryptoFailed)
}

#[cfg(test)]
mod tests {
    use chacha20poly1305::ChaCha20Poly1305;

    use super::*;

    fn hex(text: &str) -> Vec<u8> {
        let clean: String = text.chars().filter(|character| character.is_ascii_hexdigit()).collect();
        (0..clean.len()).step_by(2).map(|index| u8::from_str_radix(&clean[index..index + 2], 16).unwrap()).collect()
    }

    const SUNSCREEN: &str = "4c616469657320616e642047656e746c656d656e206f662074686520636c6173
        73206f66202739393a204966204920636f756c64206f6666657220796f75206f
        6e6c79206f6e652074697020666f7220746865206675747572652c2073756e73
        637265656e20776f756c642062652069742e";
    const AAD: &str = "50515253c0c1c2c3c4c5c6c7";
    const KEY: &str = "808182838485868788898a8b8c8d8e8f909192939495969798999a9b9c9d9e9f";

    #[test]
    fn chacha20_poly1305_matches_rfc_8439_section_2_8_2() {
        let nonce = hex("07000000 4041424344454647");
        let expected = hex("d31a8d34648e60db7b86afbc53ef7ec2a4aded51296e08fea9e2b5a736ee62d6
             3dbea45e8ca9671282fafb69da92728b1a71de0a9e060b2905d6a5b67ecd3b36
             92ddbd7f2d778b8c9803aee328091b58fab324e4fad675945585808b4831d7bc
             3ff4def08e4b7a9de576d26586cec64b6116
             1ae10b594f09e26a7e902ecbd0600691");
        let sealed = aead_seal::<ChaCha20Poly1305>(&hex(KEY), &nonce, &hex(AAD), &hex(SUNSCREEN)).unwrap();
        assert_eq!(sealed, expected);
        let opened = aead_open::<ChaCha20Poly1305>(&hex(KEY), &nonce, &hex(AAD), &sealed).unwrap();
        assert_eq!(*opened, hex(SUNSCREEN));
    }

    #[test]
    fn xchacha20_poly1305_matches_draft_irtf_cfrg_xchacha_03_appendix_a_3_1() {
        let key = SecretKey::from_bytes(hex(KEY).try_into().unwrap());
        let nonce: [u8; XNONCE_BYTES] = hex("404142434445464748494a4b4c4d4e4f5051525354555657").try_into().unwrap();
        let expected = hex("bd6d179d3e83d43b9576579493c0e939572a1700252bfaccbed2902c21396cbb
             731c7f1b0b4aa6440bf3a82f4eda7e39ae64c6708c54c216cb96b72e1213b452
             2f8c9ba40db5d945b11b69b982c1bb9e3f3fac2bc369488f76b2383565d3fff9
             21f9664c97637da9768812f615c68b13b52e
             c0875924c1c7987947deafd8780acf49");
        let sealed = xchacha_seal(&key, &nonce, &hex(AAD), &hex(SUNSCREEN)).unwrap();
        assert_eq!(sealed, expected);
        assert_eq!(*xchacha_open(&key, &nonce, &hex(AAD), &sealed).unwrap(), hex(SUNSCREEN));
    }

    #[test]
    fn xchacha_open_refuses_any_flipped_bit_in_the_key_nonce_aad_or_ciphertext() {
        let key = SecretKey::from_bytes([7; KEY_BYTES]);
        let nonce = [9; XNONCE_BYTES];
        let sealed = xchacha_seal(&key, &nonce, b"aad", b"plaintext").unwrap();
        assert!(xchacha_open(&key, &nonce, b"aad", &sealed).is_some());
        for index in 0..sealed.len() {
            let mut flipped = sealed.clone();
            flipped[index] ^= 1;
            assert!(xchacha_open(&key, &nonce, b"aad", &flipped).is_none(), "byte {index}");
        }
        let mut other_nonce = nonce;
        other_nonce[0] ^= 1;
        assert!(xchacha_open(&key, &other_nonce, b"aad", &sealed).is_none());
        assert!(xchacha_open(&key, &nonce, b"aae", &sealed).is_none());
        assert!(xchacha_open(&SecretKey::from_bytes([8; KEY_BYTES]), &nonce, b"aad", &sealed).is_none());
        assert!(xchacha_open(&key, &nonce, b"aad", &sealed[..AEAD_TAG_BYTES - 1]).is_none());
    }

    #[test]
    fn a_wrong_key_or_nonce_length_is_an_error_not_a_panic() {
        assert_eq!(aead_seal::<XChaCha20Poly1305>(&[0; 31], &[0; 24], b"", b""), Err(SyncError::CryptoFailed));
        assert_eq!(aead_seal::<XChaCha20Poly1305>(&[0; 32], &[0; 12], b"", b""), Err(SyncError::CryptoFailed));
        assert!(aead_open::<XChaCha20Poly1305>(&[0; 32], &[0; 23], b"", &[0; 16]).is_none());
    }

    #[test]
    fn hkdf_sha256_matches_rfc_5869_appendix_a_1_to_a_3() {
        let cases = [
            (
                "0b0b0b0b0b0b0b0b0b0b0b0b0b0b0b0b0b0b0b0b0b0b",
                Some("000102030405060708090a0b0c"),
                "f0f1f2f3f4f5f6f7f8f9",
                "3cb25f25faacd57a90434f64d0362f2a2d2d0a90cf1a5a4c5db02d56ecc4c5bf34007208d5b887185865",
            ),
            (
                "000102030405060708090a0b0c0d0e0f101112131415161718191a1b1c1d1e1f
                 202122232425262728292a2b2c2d2e2f303132333435363738393a3b3c3d3e3f
                 404142434445464748494a4b4c4d4e4f",
                Some(
                    "606162636465666768696a6b6c6d6e6f707172737475767778797a7b7c7d7e7f
                     808182838485868788898a8b8c8d8e8f909192939495969798999a9b9c9d9e9f
                     a0a1a2a3a4a5a6a7a8a9aaabacadaeaf",
                ),
                "b0b1b2b3b4b5b6b7b8b9babbbcbdbebfc0c1c2c3c4c5c6c7c8c9cacbcccdcecf
                 d0d1d2d3d4d5d6d7d8d9dadbdcdddedfe0e1e2e3e4e5e6e7e8e9eaebecedeeef
                 f0f1f2f3f4f5f6f7f8f9fafbfcfdfeff",
                "b11e398dc80327a1c8e7f78c596a49344f012eda2d4efad8a050cc4c19afa97c
                 59045a99cac7827271cb41c65e590e09da3275600c2f09b8367793a9aca3db71
                 cc30c58179ec3e87c14c01d5c1f3434f1d87",
            ),
            (
                "0b0b0b0b0b0b0b0b0b0b0b0b0b0b0b0b0b0b0b0b0b0b",
                None,
                "",
                "8da4e775a563c18f715f802a063c5a31b8a11f5c5ee1879ec3454e5f3c738d2d9d201395faa4b61a96c8",
            ),
        ];
        for (ikm, salt, info, okm) in cases {
            let expected = hex(okm);
            let mut out = vec![0; expected.len()];
            let salt = salt.map(hex);
            hkdf_sha256(&hex(ikm), salt.as_deref(), &hex(info), &mut out).unwrap();
            assert_eq!(out, expected);
        }
    }

    #[test]
    fn hkdf_refuses_an_output_longer_than_255_blocks() {
        let mut out = vec![0; 255 * 32 + 1];
        assert_eq!(hkdf_sha256(b"ikm", None, b"info", &mut out), Err(SyncError::CryptoFailed));
    }

    #[test]
    fn argon2id_matches_rfc_9106_section_5_3() {
        let cost = Argon2Cost { memory_kib: 32, iterations: 3, lanes: 4 };
        let mut out = [0u8; 32];
        argon2id(cost, &[1; 32], &[2; 16], Some(&[3; 8]), Some(&[4; 12]), &mut out).unwrap();
        assert_eq!(out.to_vec(), hex("0d640df58d78766c08c037a34a8b53c9d01ef0452d75b65eb52520e96b01e659"));
    }

    #[test]
    fn random_bytes_and_ids_are_fresh() {
        let first: [u8; 32] = random_bytes().unwrap();
        let second: [u8; 32] = random_bytes().unwrap();
        assert_ne!(first, second);
        let id = random_uuid().unwrap();
        assert_eq!(id.get_version_num(), 4);
        assert_ne!(id, random_uuid().unwrap());
    }

    #[test]
    fn a_secret_key_prints_no_byte() {
        let key = SecretKey::from_bytes([0xab; KEY_BYTES]);
        let printed = format!("{key:?} {key:#?}");
        assert!(!printed.to_lowercase().contains("ab, "));
        assert!(!printed.contains("171"));
        assert_eq!(printed, "SecretKey(<redacted>) SecretKey(<redacted>)");
    }
}
