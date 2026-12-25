//! The op envelope header (`docs/sync-protocol.md` §5) and the seam the phase-3 AEAD plugs into.
//! Phase 2 has no crypto: [`PlaintextTestSealer`] exists only for tests and simulations, behind the
//! `plaintext-test-envelope` feature, and never encrypts anything.

use uuid::Uuid;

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

/// Seals a padded body into an envelope and opens it again. Phase 3 implements it with
/// XChaCha20-Poly1305; phase 2 tests use [`PlaintextTestSealer`].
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
