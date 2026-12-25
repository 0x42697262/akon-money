//! Op body padding (`docs/sync-protocol.md` §4): `u32_be(len) || json || zero bytes`, padded to the
//! smallest bucket of 1,024 · 2^k bytes up to [`MAX_OP_PLAINTEXT_BYTES`].

use crate::constants::{MAX_OP_PLAINTEXT_BYTES, PAD_BUCKET_MIN, PAD_LENGTH_PREFIX_BYTES};

/// The bucket a body of `json_len` bytes pads to, or `None` when it would exceed the largest.
pub fn bucket_for(json_len: usize) -> Option<usize> {
    let needed = json_len.checked_add(PAD_LENGTH_PREFIX_BYTES)?;
    buckets().find(|bucket| *bucket >= needed)
}

fn buckets() -> impl Iterator<Item = usize> {
    std::iter::successors(Some(PAD_BUCKET_MIN), |bucket| bucket.checked_mul(2))
        .take_while(|bucket| *bucket <= MAX_OP_PLAINTEXT_BYTES)
}

/// Whether `len` is one of the padding buckets.
pub fn is_bucket(len: usize) -> bool {
    buckets().any(|bucket| bucket == len)
}

/// The padded body, or `None` when it would exceed [`MAX_OP_PLAINTEXT_BYTES`].
pub fn pad(json: &[u8]) -> Option<Vec<u8>> {
    let bucket = bucket_for(json.len())?;
    let prefix = u32::try_from(json.len()).ok()?.to_be_bytes();
    let mut body = Vec::with_capacity(bucket);
    body.extend_from_slice(&prefix);
    body.extend_from_slice(json);
    body.resize(bucket, 0);
    Some(body)
}

/// The JSON inside a padded body; `None` for a wrong length, a length prefix that does not fit, or
/// non-zero padding.
pub fn unpad(body: &[u8]) -> Option<&[u8]> {
    if !is_bucket(body.len()) {
        return None;
    }
    let (prefix, rest) = body.split_first_chunk::<PAD_LENGTH_PREFIX_BYTES>()?;
    let len = usize::try_from(u32::from_be_bytes(*prefix)).ok()?;
    let (json, padding) = rest.split_at_checked(len)?;
    padding.iter().all(|byte| *byte == 0).then_some(json)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn small_bodies_share_the_1024_byte_floor() {
        assert_eq!(bucket_for(0), Some(PAD_BUCKET_MIN));
        assert_eq!(bucket_for(PAD_BUCKET_MIN - PAD_LENGTH_PREFIX_BYTES), Some(PAD_BUCKET_MIN));
        assert_eq!(bucket_for(PAD_BUCKET_MIN - PAD_LENGTH_PREFIX_BYTES + 1), Some(2 * PAD_BUCKET_MIN));
        assert_eq!(bucket_for(MAX_OP_PLAINTEXT_BYTES - PAD_LENGTH_PREFIX_BYTES), Some(MAX_OP_PLAINTEXT_BYTES));
        assert_eq!(bucket_for(MAX_OP_PLAINTEXT_BYTES - PAD_LENGTH_PREFIX_BYTES + 1), None);
    }

    #[test]
    fn the_buckets_are_the_fixed_powers_of_two() {
        let buckets: Vec<usize> = (0..=MAX_OP_PLAINTEXT_BYTES).filter(|len| is_bucket(*len)).collect();
        assert_eq!(buckets, vec![1_024, 2_048, 4_096, 8_192, 16_384, 32_768, 65_536]);
    }

    #[test]
    fn pad_and_unpad_round_trip_with_a_big_endian_length() {
        let json = br#"{"kind":"tag"}"#;
        let padded = pad(json).unwrap();
        assert_eq!(padded.len(), PAD_BUCKET_MIN);
        assert_eq!(padded[..4], (json.len() as u32).to_be_bytes());
        assert_eq!(&padded[4..4 + json.len()], json);
        assert!(padded[4 + json.len()..].iter().all(|byte| *byte == 0));
        assert_eq!(unpad(&padded), Some(&json[..]));
    }

    #[test]
    fn unpad_refuses_bad_padding_and_lengths() {
        let json = br#"{"kind":"tag"}"#;
        let padded = pad(json).unwrap();
        let mut nonzero = padded.clone();
        *nonzero.last_mut().unwrap() = 1;
        assert_eq!(unpad(&nonzero), None);
        assert_eq!(unpad(&padded[..PAD_BUCKET_MIN - 1]), None);
        let mut long = padded.clone();
        long[..4].copy_from_slice(&(PAD_BUCKET_MIN as u32).to_be_bytes());
        assert_eq!(unpad(&long), None);
        assert_eq!(unpad(&[]), None);
        assert_eq!(pad(&vec![b' '; MAX_OP_PLAINTEXT_BYTES]), None);
    }
}
