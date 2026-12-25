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

fn query() -> akon_ffi::records::ExpenseQueryInput {
    akon_ffi::records::ExpenseQueryInput {
        search: None,
        tag_ids: Vec::new(),
        exclude_tag_ids: Vec::new(),
        from: None,
        to: None,
        min_amount_minor: None,
        max_amount_minor: None,
        weekdays: Vec::new(),
        sort: akon_ffi::records::SortInput::Oldest,
        page: 0,
        page_size: 50,
    }
}

#[test]
fn day_totals_leave_pending_rebase_expenses_out_and_listed_expenses_say_so() {
    let store = store("days");
    spend(&store, 10_000);
    spend(&store, 2_500);
    let before = store.day_summaries(query(), MANILA.into()).unwrap();
    assert_eq!(before[0].spent_minor, 12_500);
    assert!(store.list_expenses(query(), MANILA.into()).unwrap().items.iter().all(|item| !item.pending_rebase));

    store.put_app_state("akon-money:main-currency:v1".into(), "USD".into()).unwrap();
    let after = store.day_summaries(query(), MANILA.into()).unwrap();
    assert_eq!(after[0].spent_minor, 0, "day summaries add minor units in another main currency");
    assert_eq!(after[0].count, 2);
    assert!(store.list_expenses(query(), MANILA.into()).unwrap().items.iter().all(|item| item.pending_rebase));
}

#[test]
fn every_report_entry_point_leaves_pending_rebase_expenses_out() {
    let store = store("every-report");
    spend(&store, 10_000);
    store.put_app_state("akon-money:main-currency:v1".into(), "USD".into()).unwrap();
    let pace = store.month_pace("2026-11-20".into(), MANILA.into()).unwrap();
    assert_eq!(pace.spent_minor, 0, "month pace");
    let overview = store
        .overview(
            "2026-11-01".into(),
            "2026-11-30".into(),
            "2026-11-20".into(),
            akon_ffi::records::GroupByInput::Category,
            MANILA.into(),
        )
        .unwrap();
    assert_eq!(overview.total_minor, 0, "overview");
    let spending = store.analyze_spending("2026-11-01".into(), "2026-11-30".into(), MANILA.into()).unwrap();
    assert_eq!(spending.baseline.total_outflows_minor, 0, "analyze spending");
}
