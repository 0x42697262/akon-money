//! Entity ids (`docs/sync-protocol.md` §1, §2): the canonical text form and the name-based ids of
//! settings and rates.

use sha1::{Digest, Sha1};
use uuid::{Builder, Uuid};

use crate::constants::{RATE_ID_PREFIX, RATE_ID_SEPARATOR, SETTING_ID_PREFIX, SYNC_UUID_NAMESPACE};

/// The frozen [`SYNC_UUID_NAMESPACE`].
pub fn namespace() -> Uuid {
    Uuid::try_parse(SYNC_UUID_NAMESPACE).unwrap_or(Uuid::nil())
}

/// UUIDv5(`SYNC_UUID_NAMESPACE`, `"setting:" + key`).
pub fn setting_id(key: &str) -> Uuid {
    name_based(&format!("{SETTING_ID_PREFIX}{key}"))
}

/// UUIDv5(`SYNC_UUID_NAMESPACE`, `"rate:" + from + "/" + to + "/" + rate_date`).
pub fn rate_id(from_code: &str, to_code: &str, rate_date: &str) -> Uuid {
    name_based(&format!("{RATE_ID_PREFIX}{from_code}{RATE_ID_SEPARATOR}{to_code}{RATE_ID_SEPARATOR}{rate_date}"))
}

/// Parses only the lowercase hyphenated text form.
pub fn parse_canonical(text: &str) -> Option<Uuid> {
    Uuid::try_parse(text).ok().filter(|id| id.hyphenated().to_string() == text)
}

fn name_based(name: &str) -> Uuid {
    let mut hasher = Sha1::new();
    hasher.update(namespace().as_bytes());
    hasher.update(name.as_bytes());
    let digest = hasher.finalize();
    let mut bytes = [0u8; 16];
    for (target, source) in bytes.iter_mut().zip(digest.iter()) {
        *target = *source;
    }
    Builder::from_sha1_bytes(bytes).into_uuid()
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn the_namespace_is_the_frozen_value() {
        assert_eq!(namespace().hyphenated().to_string(), SYNC_UUID_NAMESPACE);
    }

    #[test]
    fn name_based_ids_match_rfc_4122_version_5() {
        assert_eq!(setting_id("akon-money:theme-mode:v1").to_string(), "d2ccf2a9-b7ca-59d9-99bb-25e212bc3aca");
        assert_eq!(rate_id("USD", "PHP", "2026-11-14").to_string(), "30d9cecc-2ef1-5e8b-ae88-5642ff6a6710");
        assert_eq!(setting_id("").to_string(), "8f2ca4e0-5329-5cff-b3b2-431c507c9ab1");
        assert_eq!(setting_id("a").get_version_num(), 5);
    }

    #[test]
    fn only_the_lowercase_hyphenated_form_parses() {
        let text = "4f0c2c4e-6a59-4c1e-9d55-0f6c1d2b9a10";
        assert_eq!(parse_canonical(text).map(|id| id.to_string()), Some(text.to_string()));
        for other in [
            "4F0C2C4E-6A59-4C1E-9D55-0F6C1D2B9A10",
            "4f0c2c4e6a594c1e9d550f6c1d2b9a10",
            "{4f0c2c4e-6a59-4c1e-9d55-0f6c1d2b9a10}",
            "urn:uuid:4f0c2c4e-6a59-4c1e-9d55-0f6c1d2b9a10",
            "4f0c2c4e-6a59-4c1e-9d55-0f6c1d2b9a1",
            "",
        ] {
            assert_eq!(parse_canonical(other), None, "{other}");
        }
    }
}
