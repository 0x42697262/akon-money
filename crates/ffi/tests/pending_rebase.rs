//! §7.5, §19.1 C10 at the FFI: once the main currency setting names another currency (a setting
//! op from another device, before this device rebased), the expenses not rebased yet are left out
//! of every report and counted.
#![allow(clippy::unwrap_used, clippy::expect_used, clippy::indexing_slicing)]

use akon_ffi::records::NewExpenseInput;
use akon_ffi::store_object::Store;

const MANILA: &str = "Asia/Manila";

fn store(name: &str) -> Store {
    let dir = std::env::temp_dir().join(format!("akon_ffi_pending_{}_{name}", std::process::id()));
    if dir.exists() {
        std::fs::remove_dir_all(&dir).unwrap();
    }
    std::fs::create_dir_all(&dir).unwrap();
    Store::open(dir.join("akon.db").to_string_lossy().to_string()).unwrap()
}

fn spend(store: &Store, amount_minor: i64) {
    let input = NewExpenseInput {
        amount_minor,
        notes: String::new(),
        spent_at: "2026-11-02T12:00:00+08:00".into(),
        tag_ids: Vec::new(),
        currency_code: None,
        rate: None,
    };
    store.create_expense(input, MANILA.into()).unwrap();
}

#[test]
fn expenses_in_another_main_currency_are_left_out_of_reports_and_counted() {
    let store = store("reports");
    spend(&store, 10_000);
    spend(&store, 2_500);
    assert_eq!(store.pending_rebase_count().unwrap(), 0);
    let before = store.analyze("2026-11-01".into(), "2026-11-30".into(), MANILA.into()).unwrap();
    assert_eq!(before.baseline.total_outflows_minor, 12_500);

    store.put_app_state("akon-money:main-currency:v1".into(), "USD".into()).unwrap();
    assert_eq!(store.pending_rebase_count().unwrap(), 2);
    let after = store.analyze("2026-11-01".into(), "2026-11-30".into(), MANILA.into()).unwrap();
    assert_eq!(after.baseline.total_outflows_minor, 0);
}
