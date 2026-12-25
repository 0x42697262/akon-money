//! The plaintext snapshot document (`docs/sync-protocol.md` §11). Chunking and encryption are
//! phase 3; phase 2 builds and loads the document.

use std::collections::BTreeMap;

use serde::{Deserialize, Serialize};
use serde_json::Value;

use crate::constants::{MAX_HELD_INVALID, SNAPSHOT_FORMAT};
use crate::hlc::Hlc;
use crate::padding::unpad;

/// One register row: a §4 payload with the format version it was written under.
#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
pub struct SnapshotEntity {
    pub format_version: u16,
    pub payload: Value,
}

/// One op a device could not apply: deferred (no `validation_version`) or an invalid value (the
/// `VALIDATION_VERSION` it failed under). `body` is the padded plaintext body in lowercase hex.
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct HeldEntry {
    pub op_id: String,
    pub device_id: String,
    pub format_version: u16,
    pub body: String,
    pub validation_version: Option<i64>,
}

/// The snapshot document.
#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
pub struct Snapshot {
    pub snapshot_format: u32,
    pub account_id: String,
    pub key_epoch: u32,
    pub base_seq: u64,
    pub device_seqs: BTreeMap<String, u64>,
    pub entities: Vec<SnapshotEntity>,
    pub held: Vec<HeldEntry>,
}

/// Why a snapshot document cannot be loaded.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum SnapshotError {
    /// A `snapshot_format` this app does not know: update first (`SyncAppTooOld`).
    AppTooOld,
    Malformed,
}

/// The document as UTF-8 JSON.
pub fn encode(snapshot: &Snapshot) -> String {
    serde_json::to_value(snapshot).map(|value| value.to_string()).unwrap_or_default()
}

/// Reads a document; an unknown `snapshot_format` is [`SnapshotError::AppTooOld`].
pub fn decode(text: &str) -> Result<Snapshot, SnapshotError> {
    let value: Value = serde_json::from_str(text).map_err(|_| SnapshotError::Malformed)?;
    let format = value.get(SNAPSHOT_FORMAT_FIELD).and_then(Value::as_u64).ok_or(SnapshotError::Malformed)?;
    if format != u64::from(SNAPSHOT_FORMAT) {
        return Err(if format > u64::from(SNAPSHOT_FORMAT) {
            SnapshotError::AppTooOld
        } else {
            SnapshotError::Malformed
        });
    }
    serde_json::from_value(value).map_err(|_| SnapshotError::Malformed)
}

const SNAPSHOT_FORMAT_FIELD: &str = "snapshot_format";

/// The `held` list a snapshot carries (§11): every deferred entry; invalid-value entries only up to
/// [`MAX_HELD_INVALID`], dropping the oldest HLC first, and none at a key rotation.
pub fn bound_held(held: Vec<HeldEntry>, rotation: bool) -> Vec<HeldEntry> {
    let (deferred, mut invalid): (Vec<HeldEntry>, Vec<HeldEntry>) =
        held.into_iter().partition(|entry| entry.validation_version.is_none());
    if rotation {
        return deferred;
    }
    invalid.sort_by_key(|entry| std::cmp::Reverse(held_hlc(entry)));
    invalid.truncate(MAX_HELD_INVALID);
    deferred.into_iter().chain(invalid).collect()
}

/// The HLC inside a held entry's body, when it has one.
pub fn held_hlc(entry: &HeldEntry) -> Option<Hlc> {
    let body = hex_decode(&entry.body)?;
    let json: Value = serde_json::from_slice(unpad(&body)?).ok()?;
    Hlc::parse(json.get(crate::payload::fields::HLC)?.as_str()?)
}

/// Lowercase hex of `bytes`.
pub fn hex_encode(bytes: &[u8]) -> String {
    bytes.iter().map(|byte| format!("{byte:02x}")).collect()
}

/// Bytes of lowercase or uppercase hex text.
pub fn hex_decode(text: &str) -> Option<Vec<u8>> {
    let digits: Option<Vec<u8>> =
        text.chars().map(|digit| digit.to_digit(16).and_then(|value| u8::try_from(value).ok())).collect();
    let digits = digits?;
    if !digits.len().is_multiple_of(2) {
        return None;
    }
    digits
        .chunks(2)
        .map(|pair| match pair {
            [high, low] => high.checked_mul(16)?.checked_add(*low),
            _ => None,
        })
        .collect()
}

#[cfg(test)]
mod tests {
    use serde_json::json;
    use uuid::Uuid;

    use super::*;
    use crate::padding::pad;

    fn snapshot() -> Snapshot {
        Snapshot {
            snapshot_format: SNAPSHOT_FORMAT,
            account_id: "4f0c2c4e-6a59-4c1e-9d55-0f6c1d2b9a10".into(),
            key_epoch: 1,
            base_seq: 42,
            device_seqs: BTreeMap::from([("00000000-0000-4000-8000-000000000001".into(), 7)]),
            entities: vec![SnapshotEntity { format_version: 1, payload: json!({"kind": "tag", "future": [1]}) }],
            held: vec![HeldEntry {
                op_id: "00000000-0000-4000-8000-0000000000aa".into(),
                device_id: "00000000-0000-4000-8000-000000000001".into(),
                format_version: 2,
                body: "00".into(),
                validation_version: None,
            }],
        }
    }

    #[test]
    fn a_document_round_trips_with_unknown_payload_fields() {
        let text = encode(&snapshot());
        assert!(text.contains("\"snapshot_format\":1"));
        assert_eq!(decode(&text), Ok(snapshot()));
    }

    #[test]
    fn an_unknown_snapshot_format_needs_an_app_update() {
        let mut newer = snapshot();
        newer.snapshot_format = SNAPSHOT_FORMAT + 1;
        assert_eq!(decode(&encode(&newer)), Err(SnapshotError::AppTooOld));
        assert_eq!(decode(r#"{"snapshot_format":2}"#), Err(SnapshotError::AppTooOld));
        assert_eq!(decode("not json"), Err(SnapshotError::Malformed));
        assert_eq!(decode(r#"{"snapshot_format":1}"#), Err(SnapshotError::Malformed));
    }

    fn invalid(ms: u64) -> HeldEntry {
        let hlc = Hlc::new(ms, 0, Uuid::from_u128(1)).unwrap();
        let body = pad(json!({"hlc": hlc.text()}).to_string().as_bytes()).unwrap();
        HeldEntry {
            op_id: Uuid::from_u128(u128::from(ms)).to_string(),
            device_id: Uuid::from_u128(1).to_string(),
            format_version: 1,
            body: hex_encode(&body),
            validation_version: Some(1),
        }
    }

    fn deferred(index: u128) -> HeldEntry {
        HeldEntry {
            op_id: Uuid::from_u128(index).to_string(),
            device_id: Uuid::from_u128(1).to_string(),
            format_version: 9,
            body: "ff".into(),
            validation_version: None,
        }
    }

    #[test]
    fn held_invalid_entries_are_capped_oldest_first_and_deferred_ones_always_kept() {
        let mut held: Vec<HeldEntry> = (0..(MAX_HELD_INVALID as u64 + 3)).map(|ms| invalid(ms + 100)).collect();
        held.push(deferred(1));
        held.push(deferred(2));
        let bounded = bound_held(held.clone(), false);
        assert_eq!(bounded.iter().filter(|entry| entry.validation_version.is_none()).count(), 2);
        let kept: Vec<u64> = bounded.iter().filter_map(|entry| held_hlc(entry).map(|hlc| hlc.ms())).collect();
        assert_eq!(kept.len(), MAX_HELD_INVALID);
        assert_eq!(kept.iter().min(), Some(&103));
        let rotated = bound_held(held, true);
        assert_eq!(rotated, vec![deferred(1), deferred(2)]);
    }

    #[test]
    fn hex_round_trips() {
        assert_eq!(hex_encode(&[0, 15, 255]), "000fff");
        assert_eq!(hex_decode("000fff"), Some(vec![0, 15, 255]));
        assert_eq!(hex_decode("0"), None);
        assert_eq!(hex_decode("zz"), None);
    }
}
