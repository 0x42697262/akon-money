//! The op payload, the plaintext body of an op (`docs/sync-protocol.md` §4). `state` is kept as a
//! JSON object so fields this app does not know survive (§12).

use serde_json::{Map, Value};
use uuid::Uuid;

use crate::hlc::Hlc;
use crate::kind::EntityKind;

/// Top-level payload fields.
pub mod fields {
    pub const KIND: &str = "kind";
    pub const ID: &str = "id";
    pub const HLC: &str = "hlc";
    pub const DELETED: &str = "deleted";
    pub const STATE: &str = "state";
}

/// `state` field names per kind; they follow the v7 columns (§4).
pub mod state {
    pub const AMOUNT_MINOR: &str = "amount_minor";
    pub const CURRENCY_CODE: &str = "currency_code";
    pub const CURRENCY_EXPONENT: &str = "currency_exponent";
    pub const MAIN_AMOUNT_MINOR: &str = "main_amount_minor";
    pub const MAIN_CURRENCY_CODE: &str = "main_currency_code";
    pub const EXCHANGE_RATE: &str = "exchange_rate";
    pub const RATE_SOURCE: &str = "rate_source";
    pub const RATE_DATE: &str = "rate_date";
    pub const NOTES: &str = "notes";
    pub const SPENT_AT: &str = "spent_at";
    pub const CREATED_AT: &str = "created_at";
    pub const UPDATED_AT: &str = "updated_at";
    pub const TAGS: &str = "tags";
    pub const NUMBER: &str = "number";
    pub const NAME: &str = "name";
    pub const COLOR: &str = "color";
    pub const CATEGORY: &str = "category";
    pub const IS_TRANSFER: &str = "is_transfer";
    pub const KEY: &str = "key";
    pub const VERSION: &str = "version";
    pub const VALUE: &str = "value";
    pub const FROM_CODE: &str = "from_code";
    pub const TO_CODE: &str = "to_code";
    pub const RATE: &str = "rate";
    pub const SOURCE: &str = "source";
    pub const FETCHED_AT: &str = "fetched_at";
}

/// One entity state or tombstone. `state` is `None` exactly for a tombstone.
#[derive(Debug, Clone, PartialEq)]
pub struct Payload {
    pub kind: EntityKind,
    pub id: Uuid,
    pub hlc: Hlc,
    pub state: Option<Map<String, Value>>,
}

impl Payload {
    pub fn upsert(kind: EntityKind, id: Uuid, hlc: Hlc, state: Map<String, Value>) -> Self {
        Self { kind, id, hlc, state: Some(state) }
    }

    pub fn tombstone(kind: EntityKind, id: Uuid, hlc: Hlc) -> Self {
        Self { kind, id, hlc, state: None }
    }

    pub fn is_tombstone(&self) -> bool {
        self.state.is_none()
    }

    /// The same state stamped with another HLC.
    pub fn restamped(&self, hlc: Hlc) -> Self {
        Self { hlc, ..self.clone() }
    }

    /// The JSON object of §4.
    pub fn to_value(&self) -> Value {
        let mut object = Map::new();
        object.insert(fields::KIND.into(), Value::from(self.kind.as_str()));
        object.insert(fields::ID.into(), Value::from(self.id.hyphenated().to_string()));
        object.insert(fields::HLC.into(), Value::from(self.hlc.text()));
        object.insert(fields::DELETED.into(), Value::Bool(self.is_tombstone()));
        object.insert(fields::STATE.into(), self.state.clone().map_or(Value::Null, Value::Object));
        Value::Object(object)
    }

    /// The compact JSON text of §4, with object keys in byte order, so every device writes the same
    /// text for the same payload.
    pub fn to_json(&self) -> String {
        self.to_value().to_string()
    }

    /// Reads a payload this device stored itself (in its register, outbox or a snapshot it wrote):
    /// the §4 shape only, without the value rules.
    pub fn parse_stored(json: &str) -> Option<Self> {
        let Value::Object(mut object) = serde_json::from_str::<Value>(json).ok()? else {
            return None;
        };
        let kind = EntityKind::parse(object.get(fields::KIND)?.as_str()?)?;
        let id = crate::ids::parse_canonical(object.get(fields::ID)?.as_str()?)?;
        let hlc = Hlc::parse(object.get(fields::HLC)?.as_str()?)?;
        let deleted = object.get(fields::DELETED)?.as_bool()?;
        let state = match (deleted, object.remove(fields::STATE)?) {
            (true, Value::Null) => None,
            (false, Value::Object(state)) => Some(state),
            _ => return None,
        };
        Some(Self { kind, id, hlc, state })
    }

    /// A text field of `state`.
    pub fn text(&self, field: &str) -> Option<&str> {
        self.state.as_ref()?.get(field)?.as_str()
    }

    /// An integer field of `state`.
    pub fn integer(&self, field: &str) -> Option<i64> {
        self.state.as_ref()?.get(field)?.as_i64()
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    const DEVICE: Uuid = Uuid::from_u128(0x6b1f0c9e_2d4a_4f7e_8a1b_2c3d4e5f6071);
    const ID: Uuid = Uuid::from_u128(0x4f0c2c4e_6a59_4c1e_9d55_0f6c1d2b9a10);

    #[test]
    fn a_tombstone_has_a_null_state_and_keys_are_in_byte_order() {
        let hlc = Hlc::new(0x0193_f1e2_a3b4, 0, DEVICE).unwrap();
        let payload = Payload::tombstone(EntityKind::Expense, ID, hlc);
        assert_eq!(
            payload.to_json(),
            r#"{"deleted":true,"hlc":"0193f1e2a3b4-0000-6b1f0c9e2d4a4f7e8a1b2c3d4e5f6071","id":"4f0c2c4e-6a59-4c1e-9d55-0f6c1d2b9a10","kind":"expense","state":null}"#
        );
    }

    #[test]
    fn a_stored_payload_parses_back_to_the_same_value() {
        let hlc = Hlc::new(1, 2, DEVICE).unwrap();
        let mut state = Map::new();
        state.insert(state::NAME.into(), Value::from("Coffee"));
        let upsert = Payload::upsert(EntityKind::Tag, ID, hlc, state);
        assert_eq!(Payload::parse_stored(&upsert.to_json()), Some(upsert));
        let tombstone = Payload::tombstone(EntityKind::Rate, ID, hlc);
        assert_eq!(Payload::parse_stored(&tombstone.to_json()), Some(tombstone));
        assert_eq!(Payload::parse_stored("{}"), None);
    }

    #[test]
    fn an_upsert_keeps_every_state_field_including_unknown_ones() {
        let hlc = Hlc::new(1, 2, DEVICE).unwrap();
        let mut state = Map::new();
        state.insert(state::NAME.into(), Value::from("Coffee"));
        state.insert("future_field".into(), Value::from(7));
        let payload = Payload::upsert(EntityKind::Tag, ID, hlc, state);
        let value = payload.to_value();
        assert_eq!(value[fields::DELETED], Value::Bool(false));
        assert_eq!(value[fields::STATE]["future_field"], Value::from(7));
        assert_eq!(value[fields::KIND], Value::from("tag"));
        assert_eq!(payload.text(state::NAME), Some("Coffee"));
    }
}
