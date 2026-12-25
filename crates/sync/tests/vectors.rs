//! Our own frozen vectors (`docs/sync-protocol.md` §19.2): every key derivation label, `W_p` and
//! `W_r` with their versions, the recovery key's written form and checksum, an envelope, the
//! payload JSON of each kind, the snapshot chunk AAD and Argon2id at the protocol's parameters.
//! They were generated once into `tests/fixtures/sync/vectors.json` and are judged like the
//! analytics goldens: a change to any of them is a protocol change. `AKON_WRITE_SYNC_VECTORS=1`
//! writes the file only when it does not exist yet.
#![allow(clippy::unwrap_used, clippy::expect_used, clippy::indexing_slicing)]

use std::collections::BTreeMap;

use opaque_ke::generic_array::GenericArray;
use opaque_ke::ksf::Ksf;
use serde_json::{json, Map, Value};
use sync::crypto::SecretKey;
use sync::envelope::{AeadSealer, OpHeader};
use sync::hlc::Hlc;
use sync::ids::{rate_id, setting_id};
use sync::keys::{seal_wrap_with_nonce, EpochKeys, ExportKey, WrapKind, WrapVersion};
use sync::kind::EntityKind;
use sync::opaque::Argon2idKsf;
use sync::payload::Payload;
use sync::recovery::{checksum, RecoveryKey};
use sync::snapshot_crypto::{chunk_aad, SnapshotPlace};
use sync::Uuid;

const ACCOUNT: Uuid = Uuid::from_u128(0x4f0c_2c4e_6a59_4c1e_9d55_0f6c_1d2b_9a10);
const DEVICE: Uuid = Uuid::from_u128(0x6b1f_0c9e_2d4a_4f7e_8a1b_2c3d_4e5f_6071);
const ENTITY: Uuid = Uuid::from_u128(0x0a0b_0c0d_0e0f_4011_8213_1415_1617_1819);
const TAG: Uuid = Uuid::from_u128(0x1a1b_1c1d_1e1f_4021_8223_2425_2627_2829);

fn path() -> std::path::PathBuf {
    std::path::Path::new(env!("CARGO_MANIFEST_DIR")).join("../../tests/fixtures/sync/vectors.json")
}

fn hex(bytes: &[u8]) -> String {
    bytes.iter().map(|byte| format!("{byte:02x}")).collect()
}

fn counting<const N: usize>(start: u8) -> [u8; N] {
    std::array::from_fn(|index| start.wrapping_add(index as u8))
}

fn state(value: Value) -> Map<String, Value> {
    value.as_object().unwrap().clone()
}

fn computed() -> BTreeMap<String, String> {
    let data_key = SecretKey::from_bytes(counting(0x00));
    let export_key = ExportKey::from_bytes(&counting::<64>(0x40));
    let recovery = RecoveryKey::from_bytes(counting(0x80));
    let nonce: [u8; 24] = counting(0xa0);
    let keys = EpochKeys::derive(1, &data_key).unwrap();
    let mut out = BTreeMap::new();
    let mut put = |name: &str, value: String| {
        out.insert(name.to_string(), value);
    };
    put("input/dk", hex(data_key.expose()));
    put("input/export_key", hex(export_key.expose()));
    put("input/recovery_key", hex(recovery.expose()));
    put("input/nonce", hex(&nonce));
    put("key/op", hex(keys.op.expose()));
    put("key/snapshot", hex(keys.snapshot.expose()));
    put("key/device_name", hex(keys.device_name.expose()));
    put("key/wrap_passphrase", hex(export_key.wrap_key().unwrap().expose()));
    put("key/wrap_recovery", hex(recovery.wrap_key().unwrap().expose()));
    put("key/auth_recovery", hex(recovery.auth().unwrap().expose()));
    put("key/auth_recovery_sha256", hex(&recovery.auth_hash().unwrap()));
    let w_p = seal_wrap_with_nonce(
        WrapKind::Passphrase,
        &export_key.wrap_key().unwrap(),
        ACCOUNT,
        1,
        WrapVersion { version: 2, generation: 3 },
        &data_key,
        &nonce,
    )
    .unwrap();
    put("wrap/w_p_epoch1_version2_generation3", hex(&w_p));
    let w_r = seal_wrap_with_nonce(
        WrapKind::Recovery,
        &recovery.wrap_key().unwrap(),
        ACCOUNT,
        1,
        WrapVersion { version: 4, generation: 0 },
        &data_key,
        &nonce,
    )
    .unwrap();
    put("wrap/w_r_epoch1_version4", hex(&w_r));
    put("recovery/written", recovery.to_written().to_string());
    put("recovery/checksum", hex(&checksum(recovery.expose())));
    let hlc = Hlc::new(0x0193_f1e2_a3b4, 7, DEVICE).unwrap();
    let payloads = [
        (
            "expense",
            Payload::upsert(
                EntityKind::Expense,
                ENTITY,
                hlc,
                state(json!({
                    "amount_minor": 12345, "currency_code": "USD", "currency_exponent": 2,
                    "main_amount_minor": 701234, "main_currency_code": "PHP", "exchange_rate": "56.8045",
                    "rate_source": "frankfurter", "rate_date": "2026-07-07", "notes": "Lunch",
                    "spent_at": "2026-07-07T12:00:00+08:00", "created_at": "2026-07-07T04:00:01.000Z",
                    "updated_at": "2026-07-07T04:00:01.000Z", "tags": [TAG.hyphenated().to_string()]
                })),
            ),
        ),
        (
            "tag",
            Payload::upsert(
                EntityKind::Tag,
                TAG,
                hlc,
                state(json!({
                    "number": 102, "name": "Coffee", "color": "#795548", "category": "Food",
                    "is_transfer": false, "created_at": "2026-01-02T03:04:05.000Z", "updated_at": "2026-01-02T03:04:05.000Z"
                })),
            ),
        ),
        (
            "setting",
            Payload::upsert(
                EntityKind::Setting,
                setting_id("akon-money:main-currency:v1"),
                hlc,
                state(json!({
                    "key": "akon-money:main-currency:v1", "version": 1, "value": "PHP",
                    "updated_at": "2026-01-02T03:04:05.000Z"
                })),
            ),
        ),
        (
            "rate",
            Payload::upsert(
                EntityKind::Rate,
                rate_id("USD", "PHP", "2026-07-07"),
                hlc,
                state(json!({
                    "from_code": "USD", "to_code": "PHP", "rate_date": "2026-07-07", "rate": "56.8045",
                    "source": "frankfurter", "fetched_at": "2026-07-07T04:00:00.000Z"
                })),
            ),
        ),
        ("tombstone", Payload::tombstone(EntityKind::Expense, ENTITY, hlc)),
    ];
    let mut first_body = Vec::new();
    for (name, payload) in payloads {
        let json = payload.to_json();
        if first_body.is_empty() {
            first_body = sync::padding::pad(json.as_bytes()).unwrap();
        }
        put(&format!("payload/{name}"), json);
    }
    let header = OpHeader {
        format_version: 1,
        account_id: ACCOUNT,
        op_id: ENTITY,
        device_id: DEVICE,
        device_seq: 9,
        key_epoch: 1,
    };
    let envelope = AeadSealer::new(keys.clone()).seal_with_nonce(&header, &first_body, &nonce).unwrap();
    put("envelope/expense_epoch1", hex(&envelope));
    let place = SnapshotPlace { account_id: ACCOUNT, snapshot_id: TAG, key_epoch: 1, base_seq: 41 };
    put("snapshot/chunk_aad_index2_count5", hex(&chunk_aad(&place, 2, 5)));
    let stretched = Argon2idKsf
        .hash(GenericArray::<u8, opaque_ke::generic_array::typenum::U64>::clone_from_slice(&counting::<64>(0xc0)))
        .unwrap();
    put("argon2id/m65536_t3_p4_zero_salt_64_bytes", hex(&stretched));
    out
}

#[test]
fn every_frozen_vector_is_unchanged() {
    let computed = computed();
    let path = path();
    if !path.exists() && std::env::var_os("AKON_WRITE_SYNC_VECTORS").is_some() {
        std::fs::create_dir_all(path.parent().unwrap()).unwrap();
        let text = serde_json::to_string_pretty(&computed).unwrap();
        std::fs::write(&path, format!("{text}\n")).unwrap();
    }
    let text = std::fs::read_to_string(&path)
        .unwrap_or_else(|_| panic!("{} is missing; generate it once with AKON_WRITE_SYNC_VECTORS=1", path.display()));
    let frozen: BTreeMap<String, String> = serde_json::from_str(&text).unwrap();
    assert_eq!(frozen.keys().collect::<Vec<_>>(), computed.keys().collect::<Vec<_>>());
    for (name, value) in &frozen {
        assert_eq!(&computed[name], value, "{name}");
    }
}
