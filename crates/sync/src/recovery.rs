//! The recovery key (`docs/sync-protocol.md` §6, §14.1): 32 random bytes plus a 2-byte checksum,
//! written in Crockford base32 as 55 characters in 11 groups of 5. The checksum and the zero spare
//! bits catch typos offline (`SyncRecoveryKeyTypo`); `auth_r` and `K_wrap_r` derive from the key.

use sha2::{Digest, Sha256};
use zeroize::Zeroizing;

use crate::constants::{RECOVERY_CHECKSUM_BYTES, RECOVERY_KEY_BYTES};
use crate::crypto::{derive_key, SecretKey, KEY_BYTES};
use crate::error::SyncError;
use crate::keys::{LABEL_AUTH_RECOVERY, LABEL_WRAP_RECOVERY};

/// The checksum's hash prefix (§14.1).
pub const LABEL_RECOVERY_CHECKSUM: &str = "akon-money/v1/recovery-checksum";
/// The Crockford base32 alphabet.
const ALPHABET: &[u8; 32] = b"0123456789ABCDEFGHJKMNPQRSTVWXYZ";
/// Characters of the written key, groups and characters per group.
pub const RECOVERY_KEY_CHARS: usize = 55;
pub const RECOVERY_KEY_GROUPS: usize = 11;
pub const RECOVERY_GROUP_CHARS: usize = 5;
/// The separator printed between groups.
pub const RECOVERY_GROUP_SEPARATOR: char = '-';
/// Bits per base32 character, and bits per byte.
const BITS_PER_CHAR: u32 = 5;
const BITS_PER_BYTE: u32 = 8;
const CHAR_MASK: u32 = 0x1f;
const BYTE_MASK: u32 = 0xff;
/// Key plus checksum bytes.
const ENCODED_BYTES: usize = RECOVERY_KEY_BYTES + RECOVERY_CHECKSUM_BYTES;

/// The recovery key `RK`. Wiped on drop; never printed.
#[derive(Clone, zeroize::Zeroize, zeroize::ZeroizeOnDrop)]
pub struct RecoveryKey(SecretKey);

impl std::fmt::Debug for RecoveryKey {
    fn fmt(&self, formatter: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
        formatter.write_str("RecoveryKey(<redacted>)")
    }
}

impl RecoveryKey {
    /// 32 fresh random bytes.
    pub fn generate() -> Result<Self, SyncError> {
        SecretKey::random().map(Self)
    }

    pub fn from_bytes(bytes: [u8; KEY_BYTES]) -> Self {
        Self(SecretKey::from_bytes(bytes))
    }

    pub fn expose(&self) -> &[u8; KEY_BYTES] {
        self.0.expose()
    }

    /// The written form: 55 characters in 11 groups of 5, joined by [`RECOVERY_GROUP_SEPARATOR`].
    pub fn to_written(&self) -> Zeroizing<String> {
        let plain = self.plain_chars();
        let mut written = Zeroizing::new(String::with_capacity(RECOVERY_KEY_CHARS.saturating_add(RECOVERY_KEY_GROUPS)));
        for (index, character) in plain.chars().enumerate() {
            if index > 0 && index.is_multiple_of(RECOVERY_GROUP_CHARS) {
                written.push(RECOVERY_GROUP_SEPARATOR);
            }
            written.push(character);
        }
        written
    }

    /// The last group, which the user types back to confirm the key (§14.1, C2).
    pub fn last_group(&self) -> Zeroizing<String> {
        let plain = self.plain_chars();
        Zeroizing::new(plain.chars().skip(RECOVERY_KEY_CHARS.saturating_sub(RECOVERY_GROUP_CHARS)).collect())
    }

    /// Whether `typed` is the last group, after the input normalization of [`RecoveryKey::parse`].
    pub fn confirms_last_group(&self, typed: &str) -> bool {
        let typed = normalized(typed);
        let expected = self.last_group();
        typed.as_bytes() == expected.as_bytes()
    }

    /// The 55 characters without separators.
    fn plain_chars(&self) -> Zeroizing<String> {
        let mut bytes = Zeroizing::new([0u8; ENCODED_BYTES]);
        let (key, sum) = bytes.split_at_mut(RECOVERY_KEY_BYTES);
        key.copy_from_slice(self.expose());
        sum.copy_from_slice(&checksum(self.expose()));
        let mut plain = Zeroizing::new(String::with_capacity(RECOVERY_KEY_CHARS));
        let mut buffer: u32 = 0;
        let mut bits: u32 = 0;
        for byte in bytes.iter() {
            buffer = (buffer << BITS_PER_BYTE) | u32::from(*byte);
            bits = bits.saturating_add(BITS_PER_BYTE);
            while bits >= BITS_PER_CHAR {
                bits = bits.saturating_sub(BITS_PER_CHAR);
                push_char(&mut plain, (buffer >> bits) & CHAR_MASK);
            }
            buffer &= (1u32 << bits).saturating_sub(1);
        }
        if bits > 0 {
            push_char(&mut plain, (buffer << BITS_PER_CHAR.saturating_sub(bits)) & CHAR_MASK);
        }
        plain
    }

    /// Reads a typed key: case, spaces and hyphens are ignored and `I`, `L` → `1`, `O` → `0`. A
    /// wrong length, a character outside the alphabet, non-zero spare bits or a checksum mismatch
    /// is [`SyncError::RecoveryKeyTypo`].
    pub fn parse(typed: &str) -> Result<Self, SyncError> {
        let typo = SyncError::RecoveryKeyTypo;
        let plain = normalized(typed);
        if plain.chars().count() != RECOVERY_KEY_CHARS {
            return Err(typo);
        }
        let mut bytes = Zeroizing::new(Vec::with_capacity(ENCODED_BYTES));
        let mut buffer: u32 = 0;
        let mut bits: u32 = 0;
        for character in plain.bytes() {
            let value = ALPHABET.iter().position(|letter| *letter == character).ok_or(typo)?;
            buffer = (buffer << BITS_PER_CHAR) | u32::try_from(value).map_err(|_| typo)?;
            bits = bits.saturating_add(BITS_PER_CHAR);
            if bits >= BITS_PER_BYTE {
                bits = bits.saturating_sub(BITS_PER_BYTE);
                bytes.push(u8::try_from((buffer >> bits) & BYTE_MASK).map_err(|_| typo)?);
            }
            buffer &= (1u32 << bits).saturating_sub(1);
        }
        if buffer != 0 || bytes.len() != ENCODED_BYTES {
            return Err(typo);
        }
        let (key, sum) = bytes.split_at_checked(RECOVERY_KEY_BYTES).ok_or(typo)?;
        let key: [u8; KEY_BYTES] = key.try_into().map_err(|_| typo)?;
        let recovery = Self::from_bytes(key);
        let mut key = key;
        zeroize::Zeroize::zeroize(&mut key);
        if checksum(recovery.expose()).as_slice() != sum {
            return Err(typo);
        }
        Ok(recovery)
    }

    /// `K_wrap_r` (§6).
    pub fn wrap_key(&self) -> Result<SecretKey, SyncError> {
        derive_key(self.expose(), LABEL_WRAP_RECOVERY)
    }

    /// `auth_r` (§6), sent to the server at recovery.
    pub fn auth(&self) -> Result<SecretKey, SyncError> {
        derive_key(self.expose(), LABEL_AUTH_RECOVERY)
    }

    /// SHA-256(`auth_r`), which the server stores (§6).
    pub fn auth_hash(&self) -> Result<[u8; 32], SyncError> {
        Ok(Sha256::digest(self.auth()?.expose()).into())
    }
}

/// The 2-byte checksum of a key (§14.1).
pub fn checksum(key: &[u8; KEY_BYTES]) -> [u8; RECOVERY_CHECKSUM_BYTES] {
    let mut hasher = Sha256::new();
    hasher.update(LABEL_RECOVERY_CHECKSUM.as_bytes());
    hasher.update(key);
    let digest = hasher.finalize();
    let mut sum = [0u8; RECOVERY_CHECKSUM_BYTES];
    for (target, source) in sum.iter_mut().zip(digest.iter()) {
        *target = *source;
    }
    sum
}

fn push_char(plain: &mut String, value: u32) {
    let letter = usize::try_from(value).ok().and_then(|index| ALPHABET.get(index)).copied().unwrap_or(b'0');
    plain.push(char::from(letter));
}

/// Uppercase, without spaces and hyphens, `I` and `L` read as `1` and `O` as `0`.
fn normalized(typed: &str) -> Zeroizing<String> {
    Zeroizing::new(
        typed
            .chars()
            .filter(|character| !character.is_whitespace() && *character != RECOVERY_GROUP_SEPARATOR)
            .map(|character| match character.to_ascii_uppercase() {
                'I' | 'L' => '1',
                'O' => '0',
                other => other,
            })
            .collect(),
    )
}

#[cfg(test)]
mod tests {
    use super::*;

    fn key() -> RecoveryKey {
        RecoveryKey::from_bytes(std::array::from_fn(|index| (index as u8).wrapping_mul(37).wrapping_add(11)))
    }

    #[test]
    fn the_written_key_is_55_crockford_characters_in_11_groups_of_5() {
        let written = key().to_written();
        let groups: Vec<&str> = written.split(RECOVERY_GROUP_SEPARATOR).collect();
        assert_eq!(groups.len(), RECOVERY_KEY_GROUPS);
        assert!(groups.iter().all(|group| group.len() == RECOVERY_GROUP_CHARS));
        assert!(written
            .chars()
            .filter(|character| *character != '-')
            .all(|character| ALPHABET.contains(&(character as u8))));
        assert_eq!(*key().last_group(), *groups[10]);
        assert_eq!(RecoveryKey::parse(&written).unwrap().expose(), key().expose());
    }

    #[test]
    fn the_checksum_is_the_first_two_bytes_of_the_labelled_sha_256() {
        let mut hasher = Sha256::new();
        hasher.update(LABEL_RECOVERY_CHECKSUM.as_bytes());
        hasher.update(key().expose());
        let digest = hasher.finalize();
        assert_eq!(checksum(key().expose()), [digest[0], digest[1]]);
    }

    #[test]
    fn input_ignores_case_spaces_and_hyphens_and_maps_i_l_and_o() {
        let written = key().to_written().replace('-', "");
        let lower = written.to_lowercase();
        let spaced: String = lower.chars().flat_map(|character| [character, ' ']).collect();
        assert_eq!(RecoveryKey::parse(&spaced).unwrap().expose(), key().expose());
        let ambiguous = written.replace('1', "l").replace('0', "O");
        assert_eq!(RecoveryKey::parse(&ambiguous).unwrap().expose(), key().expose());
        let ambiguous = written.replace('1', "I").replace('0', "o");
        assert_eq!(RecoveryKey::parse(&ambiguous).unwrap().expose(), key().expose());
        assert!(key().confirms_last_group(&key().last_group().to_lowercase()));
        assert!(!key().confirms_last_group("00000"));
    }

    #[test]
    fn a_substituted_character_a_wrong_length_or_an_unknown_character_is_a_typo() {
        let written = key().to_written().replace('-', "");
        for (position, original) in written.char_indices() {
            let replacement = if original == 'A' { 'B' } else { 'A' };
            let mut typo = written.clone();
            typo.replace_range(position..position + 1, &replacement.to_string());
            assert_eq!(RecoveryKey::parse(&typo).map(|_| ()), Err(SyncError::RecoveryKeyTypo), "position {position}");
        }
        assert_eq!(RecoveryKey::parse(&written[..54]).map(|_| ()), Err(SyncError::RecoveryKeyTypo));
        assert_eq!(RecoveryKey::parse(&format!("{written}0")).map(|_| ()), Err(SyncError::RecoveryKeyTypo));
        let with_u = format!("U{}", &written[1..]);
        assert_eq!(RecoveryKey::parse(&with_u).map(|_| ()), Err(SyncError::RecoveryKeyTypo));
        assert_eq!(RecoveryKey::parse("").map(|_| ()), Err(SyncError::RecoveryKeyTypo));
        assert_eq!(RecoveryKey::parse(&"é".repeat(55)).map(|_| ()), Err(SyncError::RecoveryKeyTypo));
    }

    #[test]
    fn non_zero_spare_bits_are_a_typo() {
        let written = key().to_written().replace('-', "");
        let last = written.chars().last().unwrap();
        let value = ALPHABET.iter().position(|letter| *letter == last as u8).unwrap();
        assert_eq!(value & 0b111, 0, "the last 3 bits are spare");
        for spare in 1..8 {
            let changed = ALPHABET[value | spare] as char;
            let typo = format!("{}{changed}", &written[..54]);
            assert_eq!(RecoveryKey::parse(&typo).map(|_| ()), Err(SyncError::RecoveryKeyTypo));
        }
    }

    #[test]
    fn auth_r_and_the_wrap_key_are_distinct_labelled_derivations() {
        let auth = key().auth().unwrap();
        let wrap = key().wrap_key().unwrap();
        assert_ne!(auth.expose(), wrap.expose());
        assert_ne!(auth.expose(), key().expose());
        let expected: [u8; 32] = Sha256::digest(auth.expose()).into();
        assert_eq!(key().auth_hash().unwrap(), expected);
    }

    #[test]
    fn a_generated_key_is_fresh_and_prints_no_byte() {
        let first = RecoveryKey::generate().unwrap();
        assert_ne!(first.expose(), RecoveryKey::generate().unwrap().expose());
        assert_eq!(format!("{first:?}"), "RecoveryKey(<redacted>)");
    }
}
