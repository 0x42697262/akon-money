//! Validation of a decrypted op (`docs/sync-protocol.md` §7.3, §12): every op has exactly one of
//! four outcomes. The value rules are the ones a `.db` restore accepts; the store supplies them
//! through [`ValueRules`], so this crate stays free of the currency table.

use serde_json::{Map, Value};
use uuid::Uuid;

use crate::constants::{FORMAT_VERSION, HLC_MS_REJECT_AT};
use crate::hlc::Hlc;
use crate::ids::{parse_canonical, rate_id, setting_id};
use crate::kind::EntityKind;
use crate::padding::unpad;
use crate::payload::{fields, state, Payload};

/// The value rules of a `.db` restore (`store::read::backup_values`).
pub trait ValueRules {
    fn currency_known(&self, code: &str) -> bool;
    fn rate_source_known(&self, source: &str) -> bool;
    fn exponent_known(&self, exponent: i64) -> bool;
    fn iso_date(&self, text: &str) -> bool;
    /// Whether a setting's value passes the rule for its key (the main currency must be known).
    fn setting_value_valid(&self, key: &str, value: &str) -> bool;
}

/// Why an op is kept in `sync_pending` (§12).
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum DeferReason {
    NewerFormat,
    UnknownKind,
}

/// Why an op is malformed (§7.3); stored as a code only.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum Malformed {
    FormatVersion,
    Padding,
    NotJson,
    Shape,
    HlcCeiling,
    HlcDevice,
    IdRule,
}

/// Which value rule an invalid-value op fails (§7.3).
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum ValueProblem {
    Currency,
    Exponent,
    RateSource,
    RateDate,
    TagReference,
    TagNumber,
    SettingValue,
}

/// The one outcome of a decrypted op.
#[derive(Debug, Clone, PartialEq)]
pub enum Outcome {
    Applied(Payload),
    Deferred(DeferReason),
    InvalidValue { payload: Payload, problem: ValueProblem },
    Malformed(Malformed),
}

impl DeferReason {
    pub fn code(self) -> &'static str {
        match self {
            Self::NewerFormat => "NewerFormat",
            Self::UnknownKind => "UnknownKind",
        }
    }
}

impl Malformed {
    pub fn code(self) -> &'static str {
        match self {
            Self::FormatVersion => "MalformedFormatVersion",
            Self::Padding => "MalformedPadding",
            Self::NotJson => "MalformedNotJson",
            Self::Shape => "MalformedShape",
            Self::HlcCeiling => "MalformedHlcCeiling",
            Self::HlcDevice => "MalformedHlcDevice",
            Self::IdRule => "MalformedIdRule",
        }
    }
}

impl ValueProblem {
    pub fn code(self) -> &'static str {
        match self {
            Self::Currency => "InvalidCurrency",
            Self::Exponent => "InvalidExponent",
            Self::RateSource => "InvalidRateSource",
            Self::RateDate => "InvalidRateDate",
            Self::TagReference => "InvalidTagReference",
            Self::TagNumber => "InvalidTagNumber",
            Self::SettingValue => "InvalidSettingValue",
        }
    }
}

/// Classifies a padded plaintext body written under `format_version` by `author` (the header's
/// device; `None` for a snapshot entity, which has no header).
pub fn classify_body(format_version: u16, author: Option<Uuid>, body: &[u8], rules: &dyn ValueRules) -> Outcome {
    classify_body_up_to(FORMAT_VERSION, format_version, author, body, rules)
}

/// [`classify_body`] for an app that reads formats up to `max_format`; tests use it to simulate the
/// app update that makes deferred ops readable.
pub fn classify_body_up_to(
    max_format: u16,
    format_version: u16,
    author: Option<Uuid>,
    body: &[u8],
    rules: &dyn ValueRules,
) -> Outcome {
    if format_version > max_format {
        return Outcome::Deferred(DeferReason::NewerFormat);
    }
    let Some(json) = unpad(body) else {
        return Outcome::Malformed(Malformed::Padding);
    };
    match std::str::from_utf8(json) {
        Ok(json) => classify_json_up_to(max_format, format_version, author, json, rules),
        Err(_) => Outcome::Malformed(Malformed::NotJson),
    }
}

/// Classifies the JSON of a payload (§7.3), after padding was checked.
pub fn classify_json(format_version: u16, author: Option<Uuid>, json: &str, rules: &dyn ValueRules) -> Outcome {
    classify_json_up_to(FORMAT_VERSION, format_version, author, json, rules)
}

/// [`classify_json`] for an app that reads formats up to `max_format`.
pub fn classify_json_up_to(
    max_format: u16,
    format_version: u16,
    author: Option<Uuid>,
    json: &str,
    rules: &dyn ValueRules,
) -> Outcome {
    if format_version > max_format {
        return Outcome::Deferred(DeferReason::NewerFormat);
    }
    if format_version == 0 {
        return Outcome::Malformed(Malformed::FormatVersion);
    }
    let Ok(value) = serde_json::from_str::<Value>(json) else {
        return Outcome::Malformed(Malformed::NotJson);
    };
    match parse(value, author) {
        Err(Parsed::Deferred(reason)) => Outcome::Deferred(reason),
        Err(Parsed::Malformed(reason)) => Outcome::Malformed(reason),
        Ok(payload) => match payload.state.as_ref().and_then(|state| value_problem(payload.kind, state, rules)) {
            Some(problem) => Outcome::InvalidValue { payload, problem },
            None => Outcome::Applied(payload),
        },
    }
}

enum Parsed {
    Deferred(DeferReason),
    Malformed(Malformed),
}

fn parse(value: Value, author: Option<Uuid>) -> Result<Payload, Parsed> {
    let shape = Parsed::Malformed(Malformed::Shape);
    let Value::Object(mut object) = value else {
        return Err(shape);
    };
    let kind_text = object.get(fields::KIND).and_then(Value::as_str).ok_or(Parsed::Malformed(Malformed::Shape))?;
    let kind = EntityKind::parse(kind_text).ok_or(Parsed::Deferred(DeferReason::UnknownKind))?;
    let id = object
        .get(fields::ID)
        .and_then(Value::as_str)
        .and_then(parse_canonical)
        .ok_or(Parsed::Malformed(Malformed::Shape))?;
    let hlc = object
        .get(fields::HLC)
        .and_then(Value::as_str)
        .and_then(Hlc::parse)
        .ok_or(Parsed::Malformed(Malformed::Shape))?;
    if hlc.ms() >= HLC_MS_REJECT_AT {
        return Err(Parsed::Malformed(Malformed::HlcCeiling));
    }
    if author.is_some_and(|author| author != hlc.device()) {
        return Err(Parsed::Malformed(Malformed::HlcDevice));
    }
    let deleted = object.get(fields::DELETED).and_then(Value::as_bool).ok_or(Parsed::Malformed(Malformed::Shape))?;
    let state = match (deleted, object.remove(fields::STATE)) {
        (true, Some(Value::Null)) => None,
        (false, Some(Value::Object(state))) if shaped(kind, &state) => Some(state),
        _ => return Err(shape),
    };
    if let Some(state) = &state {
        if !follows_id_rule(kind, id, state) {
            return Err(Parsed::Malformed(Malformed::IdRule));
        }
    }
    Ok(Payload { kind, id, hlc, state })
}

fn text<'state>(state: &'state Map<String, Value>, field: &str) -> &'state str {
    state.get(field).and_then(Value::as_str).unwrap_or_default()
}

fn follows_id_rule(kind: EntityKind, id: Uuid, state: &Map<String, Value>) -> bool {
    match kind {
        EntityKind::Setting => setting_id(text(state, state::KEY)) == id,
        EntityKind::Rate => {
            rate_id(text(state, state::FROM_CODE), text(state, state::TO_CODE), text(state, state::RATE_DATE)) == id
        }
        EntityKind::Expense | EntityKind::Tag => true,
    }
}

fn value_problem(kind: EntityKind, state: &Map<String, Value>, rules: &dyn ValueRules) -> Option<ValueProblem> {
    match kind {
        EntityKind::Expense => expense_problem(state, rules),
        EntityKind::Tag => {
            let number = state.get(state::NUMBER).and_then(Value::as_i64).unwrap_or(-1);
            (number < 0).then_some(ValueProblem::TagNumber)
        }
        EntityKind::Setting => (!rules.setting_value_valid(text(state, state::KEY), text(state, state::VALUE)))
            .then_some(ValueProblem::SettingValue),
        EntityKind::Rate => rate_problem(state, rules),
    }
}

fn expense_problem(state: &Map<String, Value>, rules: &dyn ValueRules) -> Option<ValueProblem> {
    let exponent = state.get(state::CURRENCY_EXPONENT).and_then(Value::as_i64).unwrap_or(-1);
    let rate_date = text(state, state::RATE_DATE);
    if !rules.currency_known(text(state, state::CURRENCY_CODE)) {
        Some(ValueProblem::Currency)
    } else if !rules.exponent_known(exponent) {
        Some(ValueProblem::Exponent)
    } else if !rules.currency_known(text(state, state::MAIN_CURRENCY_CODE)) {
        Some(ValueProblem::Currency)
    } else if !rules.rate_source_known(text(state, state::RATE_SOURCE)) {
        Some(ValueProblem::RateSource)
    } else if !(rate_date.trim().is_empty() || rules.iso_date(rate_date)) {
        Some(ValueProblem::RateDate)
    } else if !tag_list_ok(state) {
        Some(ValueProblem::TagReference)
    } else {
        None
    }
}

fn tag_list_ok(state: &Map<String, Value>) -> bool {
    let Some(tags) = state.get(state::TAGS).and_then(Value::as_array) else {
        return false;
    };
    let ids: Option<Vec<&str>> =
        tags.iter().map(|tag| tag.as_str().filter(|text| parse_canonical(text).is_some())).collect();
    ids.is_some_and(|ids| ids.windows(2).all(|pair| matches!(pair, [left, right] if left < right)))
}

fn rate_problem(state: &Map<String, Value>, rules: &dyn ValueRules) -> Option<ValueProblem> {
    if !rules.currency_known(text(state, state::FROM_CODE)) || !rules.currency_known(text(state, state::TO_CODE)) {
        Some(ValueProblem::Currency)
    } else if !rules.iso_date(text(state, state::RATE_DATE)) {
        Some(ValueProblem::RateDate)
    } else if !rules.rate_source_known(text(state, state::SOURCE)) {
        Some(ValueProblem::RateSource)
    } else {
        None
    }
}

#[derive(Clone, Copy)]
enum FieldType {
    Integer,
    Text,
    Bool,
    TextList,
}

fn expected_fields(kind: EntityKind) -> &'static [(&'static str, FieldType)] {
    match kind {
        EntityKind::Expense => &[
            (state::AMOUNT_MINOR, FieldType::Integer),
            (state::CURRENCY_CODE, FieldType::Text),
            (state::CURRENCY_EXPONENT, FieldType::Integer),
            (state::MAIN_AMOUNT_MINOR, FieldType::Integer),
            (state::MAIN_CURRENCY_CODE, FieldType::Text),
            (state::EXCHANGE_RATE, FieldType::Text),
            (state::RATE_SOURCE, FieldType::Text),
            (state::RATE_DATE, FieldType::Text),
            (state::NOTES, FieldType::Text),
            (state::SPENT_AT, FieldType::Text),
            (state::CREATED_AT, FieldType::Text),
            (state::UPDATED_AT, FieldType::Text),
            (state::TAGS, FieldType::TextList),
        ],
        EntityKind::Tag => &[
            (state::NUMBER, FieldType::Integer),
            (state::NAME, FieldType::Text),
            (state::COLOR, FieldType::Text),
            (state::CATEGORY, FieldType::Text),
            (state::IS_TRANSFER, FieldType::Bool),
            (state::CREATED_AT, FieldType::Text),
            (state::UPDATED_AT, FieldType::Text),
        ],
        EntityKind::Setting => &[
            (state::KEY, FieldType::Text),
            (state::VERSION, FieldType::Integer),
            (state::VALUE, FieldType::Text),
            (state::UPDATED_AT, FieldType::Text),
        ],
        EntityKind::Rate => &[
            (state::FROM_CODE, FieldType::Text),
            (state::TO_CODE, FieldType::Text),
            (state::RATE_DATE, FieldType::Text),
            (state::RATE, FieldType::Text),
            (state::SOURCE, FieldType::Text),
            (state::FETCHED_AT, FieldType::Text),
        ],
    }
}

fn has_type(value: &Value, expected: FieldType) -> bool {
    match expected {
        FieldType::Integer => value.as_i64().is_some(),
        FieldType::Text => value.is_string(),
        FieldType::Bool => value.is_boolean(),
        FieldType::TextList => value.as_array().is_some_and(|items| items.iter().all(Value::is_string)),
    }
}

fn shaped(kind: EntityKind, state: &Map<String, Value>) -> bool {
    expected_fields(kind)
        .iter()
        .all(|(field, expected)| state.get(*field).is_some_and(|value| has_type(value, *expected)))
}

#[cfg(test)]
pub(crate) mod tests {
    use serde_json::json;

    use super::*;
    use crate::padding::pad;

    pub(crate) struct TestRules;

    impl ValueRules for TestRules {
        fn currency_known(&self, code: &str) -> bool {
            ["PHP", "USD", "EUR", "JPY"].contains(&code.trim().to_ascii_uppercase().as_str())
        }
        fn rate_source_known(&self, source: &str) -> bool {
            ["same", "ecb", "ecb_provisional", "manual"].contains(&source.trim().to_ascii_lowercase().as_str())
        }
        fn exponent_known(&self, exponent: i64) -> bool {
            (0..=18).contains(&exponent)
        }
        fn iso_date(&self, text: &str) -> bool {
            let text = text.trim();
            text.len() == 10 && text.as_bytes()[4] == b'-' && text.as_bytes()[7] == b'-'
        }
        fn setting_value_valid(&self, key: &str, value: &str) -> bool {
            key != "akon-money:main-currency:v1" || self.currency_known(value)
        }
    }

    pub(crate) const AUTHOR: Uuid = Uuid::from_u128(0x6b1f0c9e_2d4a_4f7e_8a1b_2c3d4e5f6071);
    const OTHER: Uuid = Uuid::from_u128(0x0000_0000_0000_4000_8000_0000_0000_0001);
    const ID: &str = "4f0c2c4e-6a59-4c1e-9d55-0f6c1d2b9a10";
    const TAG_A: &str = "00000000-0000-4000-8000-00000000000a";
    const TAG_B: &str = "00000000-0000-4000-8000-00000000000b";

    fn hlc_text(device: Uuid) -> String {
        Hlc::new(1_765_000_000_000, 0, device).unwrap().text()
    }

    pub(crate) fn expense_state() -> Value {
        json!({
            "amount_minor": 24500, "currency_code": "PHP", "currency_exponent": 2, "main_amount_minor": 24500,
            "main_currency_code": "PHP", "exchange_rate": "1", "rate_source": "same", "rate_date": "",
            "notes": "jeepney", "spent_at": "2026-07-07T12:00:00+08:00", "created_at": "2026-07-07T04:00:00+00:00",
            "updated_at": "2026-07-07T04:00:00+00:00", "tags": [TAG_A, TAG_B]
        })
    }

    fn tag_state() -> Value {
        json!({"number": 4, "name": "Cats", "color": "#FF9500", "category": "Food", "is_transfer": false,
               "created_at": "2026-01-01T00:00:00+00:00", "updated_at": "2026-01-01T00:00:00+00:00"})
    }

    fn setting_state(key: &str, value: &str) -> Value {
        json!({"key": key, "version": 1, "value": value, "updated_at": "2026-01-01T00:00:00+00:00"})
    }

    fn rate_state(from: &str, to: &str, date: &str, source: &str) -> Value {
        json!({"from_code": from, "to_code": to, "rate_date": date, "rate": "56.5", "source": source,
               "fetched_at": "2026-01-01T00:00:00+00:00"})
    }

    fn op(kind: &str, id: &str, state: Value) -> Value {
        json!({"kind": kind, "id": id, "hlc": hlc_text(AUTHOR), "deleted": state.is_null(), "state": state})
    }

    fn classify(value: &Value) -> Outcome {
        classify_json(FORMAT_VERSION, Some(AUTHOR), &value.to_string(), &TestRules)
    }

    fn with_state(mut value: Value, field: &str, replacement: Value) -> Value {
        value["state"][field] = replacement;
        value
    }

    fn assert_applied(value: &Value) {
        assert!(matches!(classify(value), Outcome::Applied(_)), "{value}");
    }

    fn assert_malformed(value: &Value, expected: Malformed) {
        assert_eq!(classify(value), Outcome::Malformed(expected), "{value}");
    }

    fn assert_invalid(value: &Value, expected: ValueProblem) {
        match classify(value) {
            Outcome::InvalidValue { problem, .. } => assert_eq!(problem, expected, "{value}"),
            other => panic!("expected an invalid value for {value}, got {other:?}"),
        }
    }

    fn setting_id_text(key: &str) -> String {
        setting_id(key).to_string()
    }

    fn rate_id_text(from: &str, to: &str, date: &str) -> String {
        rate_id(from, to, date).to_string()
    }

    #[test]
    fn well_formed_ops_of_every_kind_are_applied() {
        assert_applied(&op("expense", ID, expense_state()));
        assert_applied(&op("tag", ID, tag_state()));
        let key = "akon-money:theme-mode:v1";
        assert_applied(&op("setting", &setting_id_text(key), setting_state(key, "dark")));
        assert_applied(&op(
            "rate",
            &rate_id_text("USD", "PHP", "2026-11-14"),
            rate_state("USD", "PHP", "2026-11-14", "ecb"),
        ));
        assert_applied(&op("expense", ID, Value::Null));
    }

    #[test]
    fn an_applied_op_keeps_its_unknown_state_fields() {
        let value = with_state(op("tag", ID, tag_state()), "icon_v2", json!("cat"));
        match classify(&value) {
            Outcome::Applied(payload) => assert_eq!(payload.state.unwrap()["icon_v2"], json!("cat")),
            other => panic!("{other:?}"),
        }
    }

    #[test]
    fn every_malformed_case_lands_in_malformed() {
        assert_eq!(
            classify_json(FORMAT_VERSION, Some(AUTHOR), "not json", &TestRules),
            Outcome::Malformed(Malformed::NotJson)
        );
        assert_malformed(&json!([1, 2]), Malformed::Shape);
        let good = op("tag", ID, tag_state());
        for field in [fields::KIND, fields::ID, fields::HLC, fields::DELETED, fields::STATE] {
            let mut missing = good.clone();
            missing.as_object_mut().unwrap().remove(field);
            assert_malformed(&missing, Malformed::Shape);
        }
        let mut kind_number = good.clone();
        kind_number[fields::KIND] = json!(3);
        assert_malformed(&kind_number, Malformed::Shape);
        let mut upper_id = good.clone();
        upper_id[fields::ID] = json!(ID.to_uppercase());
        assert_malformed(&upper_id, Malformed::Shape);
        let mut bad_hlc = good.clone();
        bad_hlc[fields::HLC] = json!("yesterday");
        assert_malformed(&bad_hlc, Malformed::Shape);
        let mut deleted_text = good.clone();
        deleted_text[fields::DELETED] = json!("false");
        assert_malformed(&deleted_text, Malformed::Shape);
        let mut tombstone_with_state = good.clone();
        tombstone_with_state[fields::DELETED] = json!(true);
        assert_malformed(&tombstone_with_state, Malformed::Shape);
        let mut upsert_without_state = good.clone();
        upsert_without_state[fields::STATE] = Value::Null;
        upsert_without_state[fields::DELETED] = json!(false);
        assert_malformed(&upsert_without_state, Malformed::Shape);
        assert_malformed(&with_state(good.clone(), "number", json!("4")), Malformed::Shape);
        assert_malformed(&with_state(good.clone(), "number", json!(4.5)), Malformed::Shape);
        assert_malformed(&with_state(good.clone(), "is_transfer", json!(0)), Malformed::Shape);
        assert_malformed(&with_state(op("expense", ID, expense_state()), "tags", json!([1])), Malformed::Shape);
        let mut no_name = good.clone();
        no_name["state"].as_object_mut().unwrap().remove("name");
        assert_malformed(&no_name, Malformed::Shape);
    }

    #[test]
    fn the_hlc_must_come_from_the_header_device_and_stay_below_the_ceiling() {
        let mut foreign = op("tag", ID, tag_state());
        foreign[fields::HLC] = json!(hlc_text(OTHER));
        assert_malformed(&foreign, Malformed::HlcDevice);
        let mut ceiling = op("tag", ID, tag_state());
        ceiling[fields::HLC] = json!(Hlc::new(HLC_MS_REJECT_AT, 0, AUTHOR).unwrap().text());
        assert_malformed(&ceiling, Malformed::HlcCeiling);
        let mut below = op("tag", ID, tag_state());
        below[fields::HLC] = json!(Hlc::new(HLC_MS_REJECT_AT - 1, u16::MAX, AUTHOR).unwrap().text());
        assert_applied(&below);
        assert!(matches!(classify_json(FORMAT_VERSION, None, &foreign.to_string(), &TestRules), Outcome::Applied(_)));
    }

    #[test]
    fn settings_and_rates_must_use_their_name_based_ids() {
        let key = "akon-money:theme-mode:v1";
        assert_malformed(&op("setting", ID, setting_state(key, "dark")), Malformed::IdRule);
        assert_malformed(&op("setting", &setting_id_text("other"), setting_state(key, "dark")), Malformed::IdRule);
        assert_malformed(
            &op("rate", &rate_id_text("USD", "PHP", "2026-11-15"), rate_state("USD", "PHP", "2026-11-14", "ecb")),
            Malformed::IdRule,
        );
        assert_applied(&op("setting", &setting_id_text(key), Value::Null));
    }

    #[test]
    fn every_invalid_value_case_lands_in_invalid_value() {
        let expense = op("expense", ID, expense_state());
        assert_invalid(&with_state(expense.clone(), "currency_code", json!("XXX")), ValueProblem::Currency);
        assert_invalid(&with_state(expense.clone(), "main_currency_code", json!("XXX")), ValueProblem::Currency);
        assert_invalid(&with_state(expense.clone(), "currency_exponent", json!(19)), ValueProblem::Exponent);
        assert_invalid(&with_state(expense.clone(), "currency_exponent", json!(-1)), ValueProblem::Exponent);
        assert_invalid(&with_state(expense.clone(), "rate_source", json!("bank")), ValueProblem::RateSource);
        assert_invalid(&with_state(expense.clone(), "rate_date", json!("14/11/2026")), ValueProblem::RateDate);
        assert_invalid(&with_state(expense.clone(), "tags", json!(["coffee"])), ValueProblem::TagReference);
        assert_invalid(&with_state(expense.clone(), "tags", json!([TAG_B, TAG_A])), ValueProblem::TagReference);
        assert_invalid(&with_state(expense.clone(), "tags", json!([TAG_A, TAG_A])), ValueProblem::TagReference);
        assert_invalid(&with_state(op("tag", ID, tag_state()), "number", json!(-1)), ValueProblem::TagNumber);
        let main = "akon-money:main-currency:v1";
        assert_invalid(&op("setting", &setting_id_text(main), setting_state(main, "XXX")), ValueProblem::SettingValue);
        let rate = |from: &str, to: &str, date: &str, source: &str| {
            op("rate", &rate_id_text(from, to, date), rate_state(from, to, date, source))
        };
        assert_invalid(&rate("XXX", "PHP", "2026-11-14", "ecb"), ValueProblem::Currency);
        assert_invalid(&rate("USD", "XXX", "2026-11-14", "ecb"), ValueProblem::Currency);
        assert_invalid(&rate("USD", "PHP", "2026/11/14", "ecb"), ValueProblem::RateDate);
        assert_invalid(&rate("USD", "PHP", "2026-11-14", "bank"), ValueProblem::RateSource);
        assert_applied(&with_state(expense.clone(), "rate_date", json!("")));
        assert_applied(&with_state(expense, "spent_at", json!("someday")));
    }

    #[test]
    fn every_deferred_case_lands_in_deferred() {
        let newer = op("tag", ID, tag_state()).to_string();
        assert_eq!(
            classify_json(FORMAT_VERSION + 1, Some(AUTHOR), &newer, &TestRules),
            Outcome::Deferred(DeferReason::NewerFormat)
        );
        assert_eq!(classify(&op("budget", ID, json!({"limit": 1}))), Outcome::Deferred(DeferReason::UnknownKind));
        let garbage = pad(b"not even json").unwrap();
        assert_eq!(
            classify_body(FORMAT_VERSION + 1, Some(AUTHOR), &garbage, &TestRules),
            Outcome::Deferred(DeferReason::NewerFormat)
        );
        assert_eq!(classify_json(0, Some(AUTHOR), &newer, &TestRules), Outcome::Malformed(Malformed::FormatVersion));
    }

    #[test]
    fn a_body_is_unpadded_before_its_json_is_read() {
        let json = op("tag", ID, tag_state()).to_string();
        let body = pad(json.as_bytes()).unwrap();
        assert!(matches!(classify_body(FORMAT_VERSION, Some(AUTHOR), &body, &TestRules), Outcome::Applied(_)));
        let mut dirty = body.clone();
        *dirty.last_mut().unwrap() = 1;
        assert_eq!(
            classify_body(FORMAT_VERSION, Some(AUTHOR), &dirty, &TestRules),
            Outcome::Malformed(Malformed::Padding)
        );
        assert_eq!(
            classify_body(FORMAT_VERSION, Some(AUTHOR), json.as_bytes(), &TestRules),
            Outcome::Malformed(Malformed::Padding)
        );
        let not_utf8 = pad(&[0xff, 0xfe]).unwrap();
        assert_eq!(
            classify_body(FORMAT_VERSION, Some(AUTHOR), &not_utf8, &TestRules),
            Outcome::Malformed(Malformed::NotJson)
        );
    }
}
