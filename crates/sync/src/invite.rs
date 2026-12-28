//! Invite codes (`docs/sync-protocol.md` §15 "Registration", ADR 0031): one-time codes a server's
//! owner mints for a sign-up on a server whose registration is `invite`. A code is 20 Crockford
//! base32 characters (100 random bits), written in 4 groups of 5. Input is read like a recovery
//! key: case, spaces and hyphens are ignored and `I`, `L` → `1`, `O` → `0`. The server stores only
//! [`InviteCode::hash`], never the code; the app sends the canonical form in `x-akon-invite`.

use sha2::{Digest, Sha256};
use zeroize::Zeroizing;

use crate::crypto::random_bytes;
use crate::error::SyncError;

/// The hash prefix of a stored invite.
pub const LABEL_INVITE: &str = "akon-money/v1/invite";
/// Characters of a code, groups and characters per group.
pub const INVITE_CODE_CHARS: usize = 20;
pub const INVITE_GROUP_CHARS: usize = 5;
/// The separator printed between groups.
pub const INVITE_GROUP_SEPARATOR: char = '-';
/// The Crockford base32 alphabet.
const ALPHABET: &[u8; 32] = b"0123456789ABCDEFGHJKMNPQRSTVWXYZ";
/// A random byte's low 5 bits pick a character (256 is a multiple of 32, so each is equally likely).
const CHAR_MASK: u8 = 0x1f;

/// One invite code in its canonical form (20 uppercase characters, no separators). Wiped on drop;
/// never printed by `Debug`.
#[derive(Clone, PartialEq, Eq)]
pub struct InviteCode(Zeroizing<String>);

impl std::fmt::Debug for InviteCode {
    fn fmt(&self, formatter: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
        formatter.write_str("InviteCode(<redacted>)")
    }
}

impl InviteCode {
    /// A fresh code from the OS random generator.
    pub fn generate() -> Result<Self, SyncError> {
        let bytes = Zeroizing::new(random_bytes::<INVITE_CODE_CHARS>()?);
        let mut canonical = Zeroizing::new(String::with_capacity(INVITE_CODE_CHARS));
        for byte in bytes.iter() {
            let letter = ALPHABET.get(usize::from(byte & CHAR_MASK)).copied().unwrap_or(b'0');
            canonical.push(char::from(letter));
        }
        Ok(Self(canonical))
    }

    /// Reads a typed or sent code; `None` when it is not a code (a wrong length or a character
    /// outside the alphabet).
    pub fn parse(typed: &str) -> Option<Self> {
        let canonical: Zeroizing<String> = Zeroizing::new(
            typed
                .chars()
                .filter(|character| !character.is_whitespace() && *character != INVITE_GROUP_SEPARATOR)
                .map(|character| match character.to_ascii_uppercase() {
                    'I' | 'L' => '1',
                    'O' => '0',
                    other => other,
                })
                .collect(),
        );
        let valid = canonical.chars().count() == INVITE_CODE_CHARS
            && canonical.bytes().all(|character| ALPHABET.contains(&character));
        valid.then_some(Self(canonical))
    }

    /// The canonical form the app sends.
    pub fn canonical(&self) -> &str {
        &self.0
    }

    /// The written form: 4 groups of 5, joined by [`INVITE_GROUP_SEPARATOR`].
    pub fn to_written(&self) -> Zeroizing<String> {
        let mut written = Zeroizing::new(String::with_capacity(INVITE_CODE_CHARS.saturating_add(INVITE_GROUP_CHARS)));
        for (index, character) in self.0.chars().enumerate() {
            if index > 0 && index.is_multiple_of(INVITE_GROUP_CHARS) {
                written.push(INVITE_GROUP_SEPARATOR);
            }
            written.push(character);
        }
        written
    }

    /// What the server stores: SHA-256([`LABEL_INVITE`] ‖ the canonical code).
    pub fn hash(&self) -> [u8; 32] {
        let mut hasher = Sha256::new();
        hasher.update(LABEL_INVITE.as_bytes());
        hasher.update(self.0.as_bytes());
        hasher.finalize().into()
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn a_generated_code_is_20_crockford_characters_written_in_4_groups_of_5() {
        let code = InviteCode::generate().unwrap();
        assert_eq!(code.canonical().len(), INVITE_CODE_CHARS);
        assert!(code.canonical().bytes().all(|character| ALPHABET.contains(&character)));
        let written = code.to_written();
        let groups: Vec<&str> = written.split(INVITE_GROUP_SEPARATOR).collect();
        assert_eq!(groups.len(), 4);
        assert!(groups.iter().all(|group| group.len() == INVITE_GROUP_CHARS));
        assert_ne!(code, InviteCode::generate().unwrap());
    }

    #[test]
    fn input_ignores_case_spaces_and_hyphens_and_maps_i_l_and_o() {
        let code = InviteCode::parse("0123456789ABCDEFGHJK").unwrap();
        assert_eq!(InviteCode::parse(" o1z34-5678 9abcd-efghj k ").unwrap().canonical(), "01Z3456789ABCDEFGHJK");
        assert_eq!(InviteCode::parse("OI23456789abcdefghjk"), InviteCode::parse("0123456789ABCDEFGHJK"));
        assert_eq!(InviteCode::parse("0L23456789ABCDEFGHJK"), Some(code.clone()));
        assert_eq!(InviteCode::parse(&code.to_written()), Some(code));
    }

    #[test]
    fn a_wrong_length_or_a_character_outside_the_alphabet_is_not_a_code() {
        assert_eq!(InviteCode::parse(""), None);
        assert_eq!(InviteCode::parse("0123456789ABCDEFGHJ"), None);
        assert_eq!(InviteCode::parse("0123456789ABCDEFGHJKM"), None);
        assert_eq!(InviteCode::parse("0123456789ABCDEFGHJU"), None);
        assert_eq!(InviteCode::parse("0123456789ABCDEFGHJ!"), None);
    }

    #[test]
    fn the_stored_hash_is_the_labelled_sha_256_of_the_canonical_code() {
        let code = InviteCode::parse("0123456789abcdefghjk").unwrap();
        let mut hasher = Sha256::new();
        hasher.update(b"akon-money/v1/invite0123456789ABCDEFGHJK");
        let expected: [u8; 32] = hasher.finalize().into();
        assert_eq!(code.hash(), expected);
        assert_ne!(code.hash(), InviteCode::parse("0123456789ABCDEFGHJM").unwrap().hash());
    }

    #[test]
    fn debug_prints_no_character_of_the_code() {
        let code = InviteCode::parse("ZZZZZZZZZZZZZZZZZZZZ").unwrap();
        assert!(!format!("{code:?}").contains('Z'));
    }
}
