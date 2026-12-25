//! The op envelope (`docs/sync-protocol.md` §5): the 90-byte header, which is the AEAD associated
//! data byte for byte, and [`AeadSealer`], which seals the padded body with XChaCha20-Poly1305 under
//! `K_op[key_epoch]`. [`PlaintextTestSealer`] stays for the phase-2 tests and simulations only,
//! behind the `plaintext-test-envelope` feature, and never encrypts anything.

use uuid::Uuid;

use crate::crypto::{random_bytes, xchacha_open, xchacha_seal};
use crate::keys::EpochKeys;
use crate::padding::is_bucket;

/// Bytes of the binary header, which is also the AEAD associated data.
pub const HEADER_BYTES: usize = 90;
/// Bytes of the AEAD tag counted in `body_len`.
pub const TAG_BYTES: usize = 16;
/// Bytes of the XChaCha20 nonce.
pub const NONCE_BYTES: usize = 24;

/// The authenticated plaintext header of one op.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub struct OpHeader {
    pub format_version: u16,
    pub account_id: Uuid,
    pub op_id: Uuid,
    pub device_id: Uuid,
    pub device_seq: u64,
    pub key_epoch: u32,
}

/// Seals a padded body into an envelope and opens it again: [`AeadSealer`] in the app,
/// [`PlaintextTestSealer`] in the phase-2 tests.
pub trait Sealer {
    fn seal(&self, header: &OpHeader, padded_body: &[u8]) -> Option<Vec<u8>>;
    fn open(&self, envelope: &[u8]) -> Option<(OpHeader, Vec<u8>)>;
}

/// The 90-byte header for a body of `body_len` bytes (ciphertext plus tag) and `nonce`.
pub fn encode_header(header: &OpHeader, body_len: u32, nonce: &[u8; NONCE_BYTES]) -> Vec<u8> {
    let mut bytes = Vec::with_capacity(HEADER_BYTES);
    bytes.extend_from_slice(&header.format_version.to_be_bytes());
    bytes.extend_from_slice(header.account_id.as_bytes());
    bytes.extend_from_slice(header.op_id.as_bytes());
    bytes.extend_from_slice(header.device_id.as_bytes());
    bytes.extend_from_slice(&header.device_seq.to_be_bytes());
    bytes.extend_from_slice(&header.key_epoch.to_be_bytes());
    bytes.extend_from_slice(&body_len.to_be_bytes());
    bytes.extend_from_slice(nonce);
    bytes
}

/// The header, `body_len` and nonce of an envelope, or `None` when it is shorter than a header.
pub fn decode_header(envelope: &[u8]) -> Option<(OpHeader, u32, [u8; NONCE_BYTES])> {
    let (format_version, rest) = envelope.split_first_chunk::<2>()?;
    let (account_id, rest) = rest.split_first_chunk::<16>()?;
    let (op_id, rest) = rest.split_first_chunk::<16>()?;
    let (device_id, rest) = rest.split_first_chunk::<16>()?;
    let (device_seq, rest) = rest.split_first_chunk::<8>()?;
    let (key_epoch, rest) = rest.split_first_chunk::<4>()?;
    let (body_len, rest) = rest.split_first_chunk::<4>()?;
    let (nonce, _) = rest.split_first_chunk::<NONCE_BYTES>()?;
    let header = OpHeader {
        format_version: u16::from_be_bytes(*format_version),
        account_id: Uuid::from_bytes(*account_id),
        op_id: Uuid::from_bytes(*op_id),
        device_id: Uuid::from_bytes(*device_id),
        device_seq: u64::from_be_bytes(*device_seq),
        key_epoch: u32::from_be_bytes(*key_epoch),
    };
    Some((header, u32::from_be_bytes(*body_len), *nonce))
}

/// The real sealer: XChaCha20-Poly1305 under `K_op` of one key epoch, a fresh random nonce per
/// seal, and the header as AAD. It seals and opens only envelopes of its own epoch.
#[derive(Debug, Clone)]
pub struct AeadSealer {
    keys: EpochKeys,
}

impl AeadSealer {
    pub fn new(keys: EpochKeys) -> Self {
        Self { keys }
    }

    pub fn epoch(&self) -> u32 {
        self.keys.epoch
    }

    /// [`Sealer::seal`] with an explicit nonce, for the frozen vectors.
    pub fn seal_with_nonce(&self, header: &OpHeader, padded_body: &[u8], nonce: &[u8; NONCE_BYTES]) -> Option<Vec<u8>> {
        if header.key_epoch != self.keys.epoch || !is_bucket(padded_body.len()) {
            return None;
        }
        let body_len = u32::try_from(padded_body.len().checked_add(TAG_BYTES)?).ok()?;
        let mut envelope = encode_header(header, body_len, nonce);
        let ciphertext = xchacha_seal(&self.keys.op, nonce, &envelope, padded_body).ok()?;
        envelope.extend_from_slice(&ciphertext);
        Some(envelope)
    }
}

impl Sealer for AeadSealer {
    fn seal(&self, header: &OpHeader, padded_body: &[u8]) -> Option<Vec<u8>> {
        self.seal_with_nonce(header, padded_body, &random_bytes().ok()?)
    }

    fn open(&self, envelope: &[u8]) -> Option<(OpHeader, Vec<u8>)> {
        let (header, body_len, nonce) = decode_header(envelope)?;
        let (aad, ciphertext) = envelope.split_at_checked(HEADER_BYTES)?;
        let body_len = usize::try_from(body_len).ok()?;
        if header.key_epoch != self.keys.epoch
            || ciphertext.len() != body_len
            || !is_bucket(body_len.checked_sub(TAG_BYTES)?)
        {
            return None;
        }
        let padded = xchacha_open(&self.keys.op, &nonce, aad, ciphertext)?;
        Some((header, padded.to_vec()))
    }
}

/// TEST ONLY, NOT ENCRYPTION: writes the padded body in the clear after the header, with a zero
/// nonce and a zero tag, so phase-2 simulations exercise the envelope layout without crypto.
#[cfg(any(test, feature = "plaintext-test-envelope"))]
pub struct PlaintextTestSealer;

#[cfg(any(test, feature = "plaintext-test-envelope"))]
impl Sealer for PlaintextTestSealer {
    fn seal(&self, header: &OpHeader, padded_body: &[u8]) -> Option<Vec<u8>> {
        let body_len = u32::try_from(padded_body.len().checked_add(TAG_BYTES)?).ok()?;
        let mut envelope = encode_header(header, body_len, &[0; NONCE_BYTES]);
        envelope.extend_from_slice(padded_body);
        envelope.extend_from_slice(&[0; TAG_BYTES]);
        Some(envelope)
    }

    fn open(&self, envelope: &[u8]) -> Option<(OpHeader, Vec<u8>)> {
        let (header, body_len, _) = decode_header(envelope)?;
        let body = envelope.get(HEADER_BYTES..)?;
        if body.len() != usize::try_from(body_len).ok()? {
            return None;
        }
        let (padded, tag) = body.split_at_checked(body.len().checked_sub(TAG_BYTES)?)?;
        tag.iter().all(|byte| *byte == 0).then(|| (header, padded.to_vec()))
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::padding::pad;

    fn header() -> OpHeader {
        OpHeader {
            format_version: 1,
            account_id: Uuid::from_u128(0x0102_0304_0506_0708_090a_0b0c_0d0e_0f10),
            op_id: Uuid::from_u128(0x1112_1314_1516_1718_191a_1b1c_1d1e_1f20),
            device_id: Uuid::from_u128(0x2122_2324_2526_2728_292a_2b2c_2d2e_2f30),
            device_seq: 0x3132_3334_3536_3738,
            key_epoch: 0x4142_4344,
        }
    }

    #[test]
    fn the_header_layout_matches_the_frozen_vector() {
        let nonce: [u8; NONCE_BYTES] = std::array::from_fn(|index| 0x60 + index as u8);
        let encoded = encode_header(&header(), 0x0000_0410, &nonce);
        let mut expected = vec![0x00, 0x01];
        expected.extend(0x01..=0x10u8);
        expected.extend(0x11..=0x20u8);
        expected.extend(0x21..=0x30u8);
        expected.extend(0x31..=0x38u8);
        expected.extend(0x41..=0x44u8);
        expected.extend([0x00, 0x00, 0x04, 0x10]);
        expected.extend(0x60..0x78u8);
        assert_eq!(encoded.len(), HEADER_BYTES);
        assert_eq!(encoded, expected);
        assert_eq!(decode_header(&encoded), Some((header(), 0x0410, nonce)));
        assert_eq!(decode_header(&encoded[..HEADER_BYTES - 1]), None);
    }

    fn sealer(epoch: u32) -> AeadSealer {
        AeadSealer::new(EpochKeys::derive(epoch, &crate::crypto::SecretKey::from_bytes([0x5a; 32])).unwrap())
    }

    fn epoch_header() -> OpHeader {
        OpHeader { key_epoch: 1, ..header() }
    }

    #[test]
    fn the_aead_sealer_round_trips_with_a_fresh_nonce_and_keeps_the_padding_class() {
        let padded = pad(br#"{"kind":"tag"}"#).unwrap();
        let envelope = sealer(1).seal(&epoch_header(), &padded).unwrap();
        let (decoded, body_len, nonce) = decode_header(&envelope).unwrap();
        assert_eq!(decoded, epoch_header());
        assert_eq!(body_len as usize, padded.len() + TAG_BYTES);
        assert_eq!(envelope.len(), HEADER_BYTES + padded.len() + TAG_BYTES);
        assert_ne!(nonce, [0; NONCE_BYTES]);
        assert_ne!(&envelope[HEADER_BYTES..HEADER_BYTES + 16], &padded[..16], "the body is encrypted");
        assert_eq!(sealer(1).open(&envelope), Some((epoch_header(), padded.clone())));
        let again = sealer(1).seal(&epoch_header(), &padded).unwrap();
        assert_ne!(again, envelope, "a retried op is sealed under a new nonce");
    }

    #[test]
    fn one_flipped_bit_in_any_header_field_or_the_body_fails_to_open() {
        let padded = pad(br#"{"kind":"tag"}"#).unwrap();
        let envelope = sealer(1).seal(&epoch_header(), &padded).unwrap();
        for index in 0..envelope.len() {
            let mut flipped = envelope.clone();
            flipped[index] ^= 0x01;
            assert_eq!(sealer(1).open(&flipped), None, "byte {index}");
        }
        let mut truncated = envelope.clone();
        truncated.pop();
        assert_eq!(sealer(1).open(&truncated), None);
        let mut extended = envelope.clone();
        extended.push(0);
        assert_eq!(sealer(1).open(&extended), None);
    }

    #[test]
    fn swapped_bodies_a_moved_epoch_and_a_plaintext_body_fail_to_open() {
        let padded = pad(br#"{"kind":"tag"}"#).unwrap();
        let first = sealer(1).seal(&epoch_header(), &padded).unwrap();
        let second = sealer(1).seal(&OpHeader { device_seq: 9, ..epoch_header() }, &padded).unwrap();
        let mut swapped = first[..HEADER_BYTES].to_vec();
        swapped.extend_from_slice(&second[HEADER_BYTES..]);
        assert_eq!(sealer(1).open(&swapped), None);
        assert_eq!(sealer(2).open(&first), None, "another epoch's key");
        let moved = OpHeader { key_epoch: 2, ..epoch_header() };
        assert_eq!(sealer(1).seal(&moved, &padded), None, "a sealer seals only its own epoch");
        let plaintext = PlaintextTestSealer.seal(&epoch_header(), &padded).unwrap();
        assert_eq!(sealer(1).open(&plaintext), None, "no plaintext downgrade");
    }

    #[test]
    fn the_aead_sealer_refuses_a_body_outside_the_padding_classes() {
        assert_eq!(sealer(1).seal(&epoch_header(), b"not padded"), None);
        assert_eq!(sealer(1).seal(&epoch_header(), &[0; 1_000]), None);
    }

    #[test]
    fn the_plaintext_test_sealer_round_trips_and_keeps_the_padding_class() {
        let padded = pad(br#"{"kind":"tag"}"#).unwrap();
        let envelope = PlaintextTestSealer.seal(&header(), &padded).unwrap();
        let (_, body_len, _) = decode_header(&envelope).unwrap();
        assert_eq!(body_len as usize - TAG_BYTES, padded.len());
        assert_eq!(PlaintextTestSealer.open(&envelope), Some((header(), padded.clone())));
        let mut truncated = envelope.clone();
        truncated.pop();
        assert_eq!(PlaintextTestSealer.open(&truncated), None);
    }
}
