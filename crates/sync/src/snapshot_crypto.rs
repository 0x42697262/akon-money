//! Snapshot encryption (`docs/sync-protocol.md` §11): the UTF-8 document is split into chunks of
//! [`SNAPSHOT_CHUNK_BYTES`], each sealed with XChaCha20-Poly1305 under `K_snap[e]` with AAD =
//! `snapshot_format` ‖ `account_id` ‖ `snapshot_id` ‖ `key_epoch` ‖ `base_seq` ‖ u32 chunk index ‖
//! u32 chunk count, so the server cannot reorder, drop or swap chunks undetected. A chunk is
//! `nonce ‖ ciphertext`.

use uuid::Uuid;

use crate::constants::{SNAPSHOT_CHUNK_BYTES, SNAPSHOT_FORMAT};
use crate::crypto::{random_bytes, xchacha_open, xchacha_seal, XNONCE_BYTES};
use crate::error::{SyncError, TamperCheck};
use crate::keys::EpochKeys;
use crate::snapshot::{decode, Snapshot, SnapshotError};

/// Where a snapshot sits on the server: the values its chunks are bound to.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub struct SnapshotPlace {
    pub account_id: Uuid,
    pub snapshot_id: Uuid,
    pub key_epoch: u32,
    pub base_seq: u64,
}

/// The AAD of chunk `index` of `count`.
pub fn chunk_aad(place: &SnapshotPlace, index: u32, count: u32) -> Vec<u8> {
    let mut aad = SNAPSHOT_FORMAT.to_be_bytes().to_vec();
    aad.extend_from_slice(place.account_id.as_bytes());
    aad.extend_from_slice(place.snapshot_id.as_bytes());
    aad.extend_from_slice(&place.key_epoch.to_be_bytes());
    aad.extend_from_slice(&place.base_seq.to_be_bytes());
    aad.extend_from_slice(&index.to_be_bytes());
    aad.extend_from_slice(&count.to_be_bytes());
    aad
}

/// Seals a document into chunks of at most `chunk_bytes` plaintext bytes (at least one chunk).
pub fn seal_document(
    keys: &EpochKeys,
    place: &SnapshotPlace,
    document: &[u8],
    chunk_bytes: usize,
) -> Result<Vec<Vec<u8>>, SyncError> {
    if chunk_bytes == 0 || keys.epoch != place.key_epoch {
        return Err(SyncError::CryptoFailed);
    }
    let pieces: Vec<&[u8]> = if document.is_empty() { vec![document] } else { document.chunks(chunk_bytes).collect() };
    let count = u32::try_from(pieces.len()).map_err(|_| SyncError::CryptoFailed)?;
    let mut chunks = Vec::with_capacity(pieces.len());
    for (index, piece) in (0u32..).zip(pieces) {
        let nonce: [u8; XNONCE_BYTES] = random_bytes()?;
        let mut chunk = nonce.to_vec();
        chunk.extend_from_slice(&xchacha_seal(&keys.snapshot, &nonce, &chunk_aad(place, index, count), piece)?);
        chunks.push(chunk);
    }
    Ok(chunks)
}

/// [`seal_document`] at the protocol's chunk size.
pub fn seal_snapshot(keys: &EpochKeys, place: &SnapshotPlace, snapshot: &Snapshot) -> Result<Vec<Vec<u8>>, SyncError> {
    seal_document(keys, place, crate::snapshot::encode(snapshot).as_bytes(), SNAPSHOT_CHUNK_BYTES)
}

/// Opens every chunk in order and joins them; any reordered, dropped, added, swapped or altered
/// chunk is [`TamperCheck::Aead`].
pub fn open_document(keys: &EpochKeys, place: &SnapshotPlace, chunks: &[Vec<u8>]) -> Result<Vec<u8>, SyncError> {
    let tampered = SyncError::TamperSuspected { check: TamperCheck::Aead };
    let count = u32::try_from(chunks.len()).map_err(|_| tampered)?;
    if count == 0 || keys.epoch != place.key_epoch {
        return Err(tampered);
    }
    let mut document = Vec::new();
    for (index, chunk) in (0u32..).zip(chunks) {
        let (nonce, ciphertext) = chunk.split_first_chunk::<XNONCE_BYTES>().ok_or(tampered)?;
        let piece = xchacha_open(&keys.snapshot, nonce, &chunk_aad(place, index, count), ciphertext).ok_or(tampered)?;
        document.extend_from_slice(&piece);
    }
    Ok(document)
}

/// Opens and decodes a snapshot. A document whose own account, epoch or `base_seq` differs from
/// the place its chunks are bound to is [`TamperCheck::Header`]; an unknown `snapshot_format` is
/// [`SyncError::AppTooOld`].
pub fn open_snapshot(keys: &EpochKeys, place: &SnapshotPlace, chunks: &[Vec<u8>]) -> Result<Snapshot, SyncError> {
    let document = open_document(keys, place, chunks)?;
    let text = std::str::from_utf8(&document).map_err(|_| SyncError::TamperSuspected { check: TamperCheck::Aead })?;
    let snapshot = decode(text).map_err(|error| match error {
        SnapshotError::AppTooOld => SyncError::AppTooOld,
        SnapshotError::Malformed => SyncError::TamperSuspected { check: TamperCheck::Header },
    })?;
    let matches = crate::ids::parse_canonical(&snapshot.account_id) == Some(place.account_id)
        && snapshot.key_epoch == place.key_epoch
        && snapshot.base_seq == place.base_seq;
    if !matches {
        return Err(SyncError::TamperSuspected { check: TamperCheck::Header });
    }
    Ok(snapshot)
}

#[cfg(test)]
mod tests {
    use std::collections::BTreeMap;

    use super::*;
    use crate::crypto::SecretKey;

    fn keys(epoch: u32) -> EpochKeys {
        EpochKeys::derive(epoch, &SecretKey::from_bytes([0x5b; 32])).unwrap()
    }

    fn place() -> SnapshotPlace {
        SnapshotPlace {
            account_id: Uuid::from_u128(0x4f0c_2c4e_6a59_4c1e_9d55_0f6c_1d2b_9a10),
            snapshot_id: Uuid::from_u128(0x5000_0000_0000_4000_8000_0000_0000_0001),
            key_epoch: 2,
            base_seq: 41,
        }
    }

    fn aead() -> SyncError {
        SyncError::TamperSuspected { check: TamperCheck::Aead }
    }

    #[test]
    fn the_chunk_aad_follows_section_11_byte_for_byte() {
        let mut expected = SNAPSHOT_FORMAT.to_be_bytes().to_vec();
        expected.extend_from_slice(place().account_id.as_bytes());
        expected.extend_from_slice(place().snapshot_id.as_bytes());
        expected.extend_from_slice(&2u32.to_be_bytes());
        expected.extend_from_slice(&41u64.to_be_bytes());
        expected.extend_from_slice(&3u32.to_be_bytes());
        expected.extend_from_slice(&5u32.to_be_bytes());
        assert_eq!(chunk_aad(&place(), 3, 5), expected);
        assert_eq!(expected.len(), 4 + 16 + 16 + 4 + 8 + 4 + 4);
    }

    #[test]
    fn a_document_round_trips_through_several_chunks_and_an_empty_one_through_one() {
        let document: Vec<u8> = (0..=255u8).cycle().take(1_000).collect();
        let chunks = seal_document(&keys(2), &place(), &document, 300).unwrap();
        assert_eq!(chunks.len(), 4);
        assert_eq!(chunks[0].len(), XNONCE_BYTES + 300 + 16);
        assert_eq!(open_document(&keys(2), &place(), &chunks).unwrap(), document);
        let empty = seal_document(&keys(2), &place(), b"", 300).unwrap();
        assert_eq!(empty.len(), 1);
        assert_eq!(open_document(&keys(2), &place(), &empty).unwrap(), b"");
        assert_eq!(seal_document(&keys(2), &place(), b"x", 0), Err(SyncError::CryptoFailed));
    }

    #[test]
    fn every_chunk_gets_its_own_fresh_nonce() {
        let document: Vec<u8> = (0..=255u8).cycle().take(1_000).collect();
        let first = seal_document(&keys(2), &place(), &document, 300).unwrap();
        let second = seal_document(&keys(2), &place(), &document, 300).unwrap();
        for (one, two) in first.iter().zip(&second) {
            assert_ne!(one[..XNONCE_BYTES], two[..XNONCE_BYTES], "sealing the same document twice reuses no nonce");
            assert_ne!(one, two);
        }
        let nonces: std::collections::BTreeSet<&[u8]> = first.iter().map(|chunk| &chunk[..XNONCE_BYTES]).collect();
        assert_eq!(nonces.len(), first.len(), "the chunks of one document have pairwise distinct nonces");
    }

    #[test]
    fn reordered_dropped_added_or_swapped_chunks_fail_the_chunk_aead() {
        let document: Vec<u8> = (0..=255u8).cycle().take(1_000).collect();
        let chunks = seal_document(&keys(2), &place(), &document, 300).unwrap();
        let mut reordered = chunks.clone();
        reordered.swap(0, 1);
        assert_eq!(open_document(&keys(2), &place(), &reordered), Err(aead()));
        assert_eq!(open_document(&keys(2), &place(), &chunks[..3]), Err(aead()));
        let mut added = chunks.clone();
        added.push(chunks[3].clone());
        assert_eq!(open_document(&keys(2), &place(), &added), Err(aead()));
        let other = SnapshotPlace { snapshot_id: Uuid::from_u128(7), ..place() };
        let foreign = seal_document(&keys(2), &other, &document, 300).unwrap();
        let mut swapped = chunks.clone();
        swapped[2] = foreign[2].clone();
        assert_eq!(open_document(&keys(2), &place(), &swapped), Err(aead()));
        assert_eq!(open_document(&keys(3), &place(), &chunks), Err(aead()), "keys of another epoch");
        let other_dk = EpochKeys::derive(2, &SecretKey::from_bytes([0x5c; 32])).unwrap();
        assert_eq!(open_document(&other_dk, &place(), &chunks), Err(aead()), "another DK");
        for field in [
            SnapshotPlace { base_seq: 40, ..place() },
            SnapshotPlace { key_epoch: 1, ..place() },
            SnapshotPlace { account_id: Uuid::from_u128(9), ..place() },
        ] {
            assert_eq!(open_document(&keys(2), &field, &chunks), Err(aead()));
        }
        let mut flipped = chunks.clone();
        flipped[1][40] ^= 1;
        assert_eq!(open_document(&keys(2), &place(), &flipped), Err(aead()));
        assert_eq!(open_document(&keys(2), &place(), &[]), Err(aead()));
    }

    fn snapshot(account_id: Uuid, key_epoch: u32, base_seq: u64) -> Snapshot {
        Snapshot {
            snapshot_format: SNAPSHOT_FORMAT,
            account_id: account_id.hyphenated().to_string(),
            key_epoch,
            base_seq,
            device_seqs: BTreeMap::new(),
            entities: Vec::new(),
            held: Vec::new(),
        }
    }

    #[test]
    fn a_snapshot_opens_only_when_its_document_matches_its_place() {
        let place = place();
        let good = snapshot(place.account_id, 2, 41);
        let chunks = seal_snapshot(&keys(2), &place, &good).unwrap();
        assert_eq!(open_snapshot(&keys(2), &place, &chunks), Ok(good));
        let header = SyncError::TamperSuspected { check: TamperCheck::Header };
        for wrong in
            [snapshot(Uuid::from_u128(9), 2, 41), snapshot(place.account_id, 1, 41), snapshot(place.account_id, 2, 40)]
        {
            let chunks = seal_snapshot(&keys(2), &place, &wrong).unwrap();
            assert_eq!(open_snapshot(&keys(2), &place, &chunks), Err(header));
        }
        let mut newer = snapshot(place.account_id, 2, 41);
        newer.snapshot_format = SNAPSHOT_FORMAT + 1;
        let chunks = seal_snapshot(&keys(2), &place, &newer).unwrap();
        assert_eq!(open_snapshot(&keys(2), &place, &chunks), Err(SyncError::AppTooOld));
    }
}
