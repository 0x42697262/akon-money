//! "Usually next" through the FFI facade: predictions with money as `*_minor`, the payee tag mode,
//! dismissals into the synced key, and the kept index after a restore.
#![allow(clippy::unwrap_used, clippy::expect_used, clippy::indexing_slicing)]

use akon_ffi::error::FfiError;
use akon_ffi::receipts::PayeeTagModeInput;
use akon_ffi::records::{NewExpenseInput, NewTagInput};
use akon_ffi::store_object::Store;
use akon_ffi::usually_next::UsualNextOut;
use store::error::ErrorCode;

const MANILA: &str = "Asia/Manila";
const KEY: &str = "akon-money:usually-next-dismissals:v1";

fn store(name: &str) -> Store {
    let dir = std::env::temp_dir().join(format!("akon_ffi_usually_next_{}_{name}", std::process::id()));
    if dir.exists() {
        std::fs::remove_dir_all(&dir).unwrap();
    }
    std::fs::create_dir_all(&dir).unwrap();
    Store::open(dir.join("akon.db").to_string_lossy().to_string()).unwrap()
}

fn tag(store: &Store, name: &str) -> i64 {
    let input = NewTagInput {
        id: None,
        name: name.into(),
        color: "#8E8E93".into(),
        category: "Other".into(),
        is_transfer: false,
    };
    store.create_tag(input).unwrap().id
}

fn save(store: &Store, notes: &str, spent_at: &str, amount_minor: i64, tag_ids: Vec<i64>) {
    let input = NewExpenseInput {
        amount_minor,
        notes: notes.into(),
        spent_at: spent_at.into(),
        tag_ids,
        currency_code: None,
        rate: None,
    };
    store.create_expense(input, MANILA.into()).unwrap();
}

fn predict(store: &Store, today: &str) -> Vec<UsualNextOut> {
    store.usually_next(today.into(), MANILA.into(), PayeeTagModeInput::UsualTags).unwrap()
}

fn code(error: FfiError) -> ErrorCode {
    match error {
        FfiError::Validation { code, .. } | FfiError::NotFound { code, .. } | FfiError::Storage { code, .. } => code,
    }
}

fn habit(store: &Store, fees: i64, mp2: i64) -> Vec<UsualNextOut> {
    for day in 1..=5 {
        save(store, "Transfer · Pag-IBIG MP2", &format!("2026-12-{day:02}T09:00:00+08:00"), 500_000, vec![mp2]);
        save(store, "Fee · Pag-IBIG MP2", &format!("2026-12-{day:02}T09:04:00+08:00"), 1_500, vec![fees, mp2]);
    }
    save(store, "Transfer · Pag-IBIG MP2", "2026-12-20T08:00:00+08:00", 500_000, vec![mp2]);
    predict(store, "2026-12-20")
}

#[test]
fn a_prediction_crosses_with_its_amount_in_minor_units_and_its_usual_tags() {
    let store = store("predict");
    let (fees, mp2) = (tag(&store, "Bank Fees"), tag(&store, "MP2"));

    let found = habit(&store, fees, mp2);

    assert_eq!(found.len(), 1);
    let fee = &found[0];
    assert_eq!((fee.note.as_str(), fee.amount_minor, fee.currency_code.as_str()), ("Fee · Pag-IBIG MP2", 1_500, "PHP"));
    assert_eq!(fee.currency_exponent, 2);
    let mut tags = fee.tag_ids.clone();
    tags.sort_unstable();
    let mut expected = vec![fees, mp2];
    expected.sort_unstable();
    assert_eq!(tags, expected);
    assert_eq!((fee.count, fee.with_note.as_str()), (5, "Transfer · Pag-IBIG MP2"));
    let most_used = store.usually_next("2026-12-20".into(), MANILA.into(), PayeeTagModeInput::MostUsedTag).unwrap();
    assert_eq!(most_used[0].tag_ids.len(), 1);
}

#[test]
fn a_dismissal_hides_the_prediction_for_the_day_and_lands_in_the_synced_key() {
    let store = store("dismiss");
    let (fees, mp2) = (tag(&store, "Bank Fees"), tag(&store, "MP2"));
    let found = habit(&store, fees, mp2);

    store
        .dismiss_usually_next(found[0].group.clone(), found[0].member.clone(), "2026-12-20".into(), MANILA.into())
        .unwrap();

    assert_eq!(predict(&store, "2026-12-20"), []);
    let stored = store.list_app_state().unwrap().into_iter().find(|entry| entry.key == KEY).unwrap();
    assert!(stored.value.contains(&found[0].group), "{}", stored.value);
}

#[test]
fn a_bad_date_or_zone_is_a_validation_code() {
    let store = store("codes");
    let bad_date = store.usually_next("20-12-2026".into(), MANILA.into(), PayeeTagModeInput::UsualTags).unwrap_err();
    assert!(matches!(code(bad_date), ErrorCode::ReportDateInvalid { .. }));
    let bad_zone =
        store.usually_next("2026-12-20".into(), "Mars/Base".into(), PayeeTagModeInput::UsualTags).unwrap_err();
    assert!(matches!(code(bad_zone), ErrorCode::ZoneUnknown { .. }));
    let dismissed = store.dismiss_usually_next("x".into(), "y".into(), "nope".into(), MANILA.into()).unwrap_err();
    assert!(matches!(code(dismissed), ErrorCode::ReportDateInvalid { .. }));
}

#[test]
fn a_restore_forgets_the_kept_index() {
    let store = store("restore");
    let backup = std::env::temp_dir().join(format!("akon_ffi_usually_next_{}_empty.db", std::process::id()));
    std::fs::remove_file(&backup).ok();
    store.snapshot_db(backup.to_string_lossy().to_string()).unwrap();
    let (fees, mp2) = (tag(&store, "Bank Fees"), tag(&store, "MP2"));
    assert_eq!(habit(&store, fees, mp2).len(), 1);

    store.restore_db(backup.to_string_lossy().to_string()).unwrap();

    assert_eq!(predict(&store, "2026-12-20"), []);
    std::fs::remove_file(&backup).ok();
}
