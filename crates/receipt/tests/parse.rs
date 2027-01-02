//! The parser on made-up receipts in the PaddleOCR JSON shape (`tests/fixtures/`), one rule each.

#![allow(clippy::unwrap_used, clippy::expect_used)]

mod support;

use chrono::{NaiveDate, NaiveTime};
use receipt::parse::readability;
use receipt::parse::{Discount, LineReason, Problem, Row, RowFlag, RowKind, TotalSource, VatStatus};
use receipt::{parse, OcrLine, OcrPage, Options, Parse};

fn options() -> Options {
    Options {
        today: NaiveDate::from_ymd_opt(2026, 12, 30).unwrap(),
        exponent: 2,
        symbol: "₱".into(),
        currency: "PHP".into(),
        dollar: "USD".into(),
        day_rates: Vec::new(),
    }
}

fn run(layout: &support::Layout) -> Parse {
    parse(&layout.page(), &options())
}

fn ymd(month: u32, day: u32) -> Option<NaiveDate> {
    NaiveDate::from_ymd_opt(2026, month, day)
}

fn summary(rows: &[Row]) -> Vec<(RowKind, &str, i64, bool)> {
    rows.iter().map(|row| (row.kind, row.note.as_str(), row.amount_minor, row.included)).collect()
}

#[test]
fn the_fixture_files_are_the_layouts() {
    let dir = std::path::Path::new(env!("CARGO_MANIFEST_DIR")).join("tests/fixtures");
    for layout in support::all() {
        let path = dir.join(format!("{}.json", layout.name));
        if std::env::var_os("AKON_RECEIPT_WRITE_FIXTURES").is_some() {
            std::fs::create_dir_all(&dir).unwrap();
            std::fs::write(&path, layout.json()).unwrap();
        }
        let on_disk = std::fs::read_to_string(&path).unwrap();
        assert_eq!(on_disk, layout.json(), "{} is stale; rerun with AKON_RECEIPT_WRITE_FIXTURES=1", layout.name);
        assert_eq!(OcrPage::from_json(&on_disk).unwrap(), layout.page());
    }
}

#[test]
fn a_philippine_restaurant_receipt_gives_items_and_service_with_vat_left_out() {
    let parsed = run(&support::restaurant());
    assert_eq!(
        summary(&parsed.rows),
        [
            (RowKind::Item, "CHKN ADOBO · 2 × ₱195", 39_000, true),
            (RowKind::Item, "SINIGANG NA BABOY", 34_500, true),
            (RowKind::Item, "GARLIC RICE", 12_000, true),
            (RowKind::Service, "Service Charge 10%", 8_550, true),
            (RowKind::Tax, "VAT Amount", 9_161, false),
            (RowKind::Item, "TABLE 7 PAX", 200, false),
        ]
    );
    assert!(parsed.rows[4].has(RowFlag::VatInside));
    assert!(parsed.rows[5].has(RowFlag::UnparsedLine));
    assert_eq!(parsed.rows[0].name, "CHKN ADOBO");
    assert_eq!(parsed.rows[0].quantity_matches, Some(true));
    assert_eq!(parsed.vat, VatStatus::Inside);
    assert_eq!(parsed.vat_minor, Some(9_161));
    assert_eq!(parsed.store_name.as_deref(), Some("KUSINA VERDE"));
    assert_eq!(parsed.date, ymd(12, 28));
    assert_eq!(parsed.time, NaiveTime::from_hms_opt(19, 45, 0));
    assert!(parsed.rows.iter().all(|row| row.date == ymd(12, 28)));
    assert!(parsed.problems.is_empty(), "{:?}", parsed.problems);
}

#[test]
fn cash_minus_change_confirms_the_total_and_payments_are_not_rows() {
    let parsed = run(&support::restaurant());
    let reconciliation = &parsed.reconciliation;
    assert_eq!(reconciliation.total_minor, Some(94_050));
    assert_eq!(reconciliation.total_source, Some(TotalSource::CashMinusChange));
    assert_eq!(reconciliation.cash_minus_change_minor, Some(94_050));
    assert_eq!(reconciliation.rows_sum_minor, Some(94_050));
    assert!(reconciliation.rows_match_total);
    assert!(parsed.rows.iter().all(|row| ![100_000, 5_950, 76_339, 85_500].contains(&row.amount_minor)));
}

#[test]
fn a_tax_added_on_top_is_its_own_row() {
    let parsed = run(&support::tax_added());
    assert_eq!(
        summary(&parsed.rows),
        [
            (RowKind::Item, "CLUB SANDWICH", 3_200, true),
            (RowKind::Item, "LEMONADE", 1_800, true),
            (RowKind::Tax, "SALES TAX", 400, true),
        ]
    );
    assert_eq!(parsed.tax_minor, Some(400));
    assert!(parsed.reconciliation.rows_match_total);
    assert_eq!(parsed.vat, VatStatus::NotPrinted);
}

#[test]
fn a_vat_added_on_top_is_an_included_tax_row() {
    let parsed = run(&support::vat_added());
    assert_eq!(parsed.vat, VatStatus::Added);
    assert_eq!(
        parsed.rows.last().map(|row| (row.kind, row.amount_minor, row.included)),
        Some((RowKind::Tax, 1_200, true))
    );
    assert!(parsed.reconciliation.rows_match_total);
}

#[test]
fn discount_lines_are_seen_and_ignored() {
    let parsed = run(&support::discounts());
    assert_eq!(
        summary(&parsed.rows),
        [(RowKind::Item, "VITAMIN C 500MG", 50_000, true), (RowKind::Item, "PARACETAMOL 10S", 30_000, true)]
    );
    assert_eq!(
        parsed.discounts,
        [
            Discount { label: "DISCOUNT 10%".into(), amount_minor: -8_000 },
            Discount { label: "LESS 20% SC DISC".into(), amount_minor: -8_000 },
        ]
    );
    assert_eq!(parsed.reconciliation.total_minor, Some(64_000));
    assert_eq!(parsed.reconciliation.rows_sum_minor, Some(80_000));
    assert!(!parsed.reconciliation.rows_match_total);
    assert_eq!(parsed.problems, [Problem::RowsDifferFromTotal]);
}

#[test]
fn a_card_slip_without_items_is_one_row_with_the_total() {
    let parsed = run(&support::slip());
    assert!(parsed.slip);
    assert_eq!(summary(&parsed.rows), [(RowKind::Item, "", 125_000, true)]);
    assert_eq!(parsed.rows[0].name, "SARI BAY TRADING");
    assert_eq!(parsed.store_name.as_deref(), Some("SARI BAY TRADING"));
    assert_eq!(parsed.date, ymd(12, 20));
    assert_eq!(parsed.time, NaiveTime::from_hms_opt(13, 2, 0));
}

#[test]
fn quantities_go_in_the_note_and_the_item_count_is_not_the_total() {
    let parsed = run(&support::quantities());
    assert_eq!(
        summary(&parsed.rows),
        [
            (RowKind::Item, "MAGNOLIA FRESH MILK 1L · 2 × ₱95.50", 19_100, true),
            (RowKind::Item, "EGGS LARGE · 2 × ₱60", 12_000, true),
            (RowKind::Item, "BANANA LAKATAN", 15_433, true),
            (RowKind::Item, "SPANISH BREAD", 4_500, true),
        ]
    );
    assert_eq!(parsed.rows[1].quantity.map(|quantity| (quantity.milli, quantity.unit_minor)), Some((2_000, 6_000)));
    assert_eq!(parsed.reconciliation.total_minor, Some(51_033));
    assert!(parsed.reconciliation.rows_match_total);
    assert_eq!(parsed.date, ymd(12, 22));
}

#[test]
fn letters_read_for_digits_are_repaired_and_flagged() {
    let parsed = run(&support::confusions());
    assert_eq!(
        parsed.rows.iter().map(|row| (row.note.as_str(), row.amount_minor, row.repaired)).collect::<Vec<_>>(),
        [("ICED COFFEE", 10_500, true), ("CROISSANT", 12_500, true)]
    );
    assert!(parsed.reconciliation.rows_match_total);
}

#[test]
fn a_tilted_photo_reads_like_a_straight_one() {
    let parsed = run(&support::tilted());
    assert_eq!(
        summary(&parsed.rows),
        [
            (RowKind::Item, "ENSAYMADA", 3_500, true),
            (RowKind::Item, "PANDESAL 10PCS", 5_000, true),
            (RowKind::Item, "HOT CHOCOLATE", 6_500, true),
        ]
    );
    assert!(parsed.reconciliation.rows_match_total);
    assert_eq!(parsed.date, ymd(12, 24));
}

#[test]
fn a_receipt_without_a_date_leaves_every_row_undated() {
    let parsed = run(&support::no_date());
    assert_eq!(parsed.rows.len(), 2);
    assert!(parsed.rows.iter().all(|row| row.date.is_none()));
    assert_eq!(parsed.date, None);
    assert_eq!(parsed.problems, [Problem::NoDate]);
}

#[test]
fn a_card_purchases_list_keeps_each_rows_date_and_drops_the_payment() {
    let parsed = run(&support::card_list());
    assert_eq!(
        parsed.rows.iter().map(|row| (row.note.as_str(), row.amount_minor, row.date)).collect::<Vec<_>>(),
        [
            ("PUREGOLD GROCERY", 123_450, ymd(12, 28)),
            ("WATSONS", 150_000, ymd(12, 27)),
            ("CLOUDFLARE", 230_000, ymd(12, 26)),
        ]
    );
    assert_eq!(parsed.date, None);
    assert!(!parsed.slip);
    assert_eq!(parsed.store_name, None);
    assert!(!parsed.reconciliation.total_source.is_some_and(TotalSource::printed));
}

#[test]
fn a_blurry_photo_is_unreadable() {
    let parsed = run(&support::blurry());
    assert!(parsed.problems.contains(&Problem::Unreadable));
}

#[test]
fn nothing_to_read_gives_no_rows() {
    let empty = OcrPage { width: 0, height: 0, lines: Vec::new() };
    let parsed = parse(&empty, &options());
    assert!(parsed.rows.is_empty());
    assert_eq!(parsed.problems, [Problem::Unreadable, Problem::NoRows, Problem::NoDate]);
    let words = support::Layout::new("words").text("HELLO").text("WORLD");
    assert!(run(&words).problems.contains(&Problem::NoRows));
}

fn items(parsed: &Parse) -> Vec<(&str, i64, bool)> {
    parsed.rows.iter().map(|row| (row.note.as_str(), row.amount_minor, row.included)).collect()
}

#[test]
fn vat_without_a_printed_total_is_unsure_and_included() {
    for layout in [support::vat_no_total(), support::vat_no_total_no_subtotal()] {
        let parsed = run(&layout);
        assert_eq!(parsed.vat, VatStatus::Unsure, "{}", layout.name);
        assert_eq!(
            parsed.rows.last().map(|row| (row.kind, row.amount_minor, row.included)),
            Some((RowKind::Tax, 6_000, true))
        );
        assert_eq!(parsed.reconciliation.rows_sum_minor, Some(56_000));
    }
}

#[test]
fn vat_inside_allows_one_unit_of_rounding_against_the_printed_total() {
    let parsed = run(&support::vat_rounded());
    assert_eq!(parsed.vat, VatStatus::Inside);
    assert_eq!(items(&parsed).last(), Some(&("VAT Amount", 1_446, false)));
}

#[test]
fn an_item_priced_above_the_printed_total_keeps_its_printed_price() {
    let parsed = run(&support::priced_above_total());
    assert!(!parsed.slip);
    assert_eq!(items(&parsed), [("LEATHER BAG", 100_000, true)]);
    assert!(parsed.rows[0].flags.is_empty(), "the discount line explains the gap: {:?}", parsed.rows[0].flags);
    assert!(run(&support::restaurant()).rows.iter().all(|row| !row.has(RowFlag::AboveTotal)));
    assert_eq!(parsed.discounts.len(), 1);
    assert!(!parsed.reconciliation.rows_match_total);
    assert_eq!(parsed.problems, [Problem::RowsDifferFromTotal]);
}

#[test]
fn item_names_that_start_with_a_keyword_stay_items() {
    let parsed = run(&support::keyword_names());
    assert_eq!(
        items(&parsed),
        [("CASHEW NUTS", 30_000, true), ("DISCOVERY TOY", 25_000, true), ("TAXI TOY CAR", 15_000, true)]
    );
    assert!(parsed.discounts.is_empty());
    assert!(parsed.reconciliation.rows_match_total);
}

#[test]
fn an_unsigned_credit_in_a_list_of_debits_is_not_a_row() {
    let parsed = run(&support::card_list_refund());
    assert_eq!(
        items(&parsed),
        [("PUREGOLD GROCERY", 123_450, true), ("WATSONS", 150_000, true), ("REFUND LAZADA", 50_000, false)]
    );
    assert!(parsed.rows[2].has(RowFlag::MaybeCredit));
    assert_eq!(parsed.rows[0].date, ymd(12, 28));
}

#[test]
fn a_card_statement_keeps_purchases_and_drops_payments_and_credits() {
    let parsed = run(&support::card_statement());
    assert_eq!(checked(&parsed), [("SM SUPERMARKET", 234_500), ("SHELL STATION", 150_000), ("LAZADA ORDER", 89_900)]);
    assert_eq!(unchecked(&parsed), [("CASHBACK REBATE", 5_000), ("ONLINE PAYMENT", 100_000)]);
    assert!(parsed.rows.iter().filter(|row| !row.included).all(|row| row.has(RowFlag::MaybeCredit)));
    assert!(parsed.lines.iter().any(|line| line.reason == LineReason::Credit && line.amount_minor == 500_000));
}

#[test]
fn a_credit_column_is_never_a_row() {
    let parsed = run(&support::debit_credit_columns());
    assert_eq!(items(&parsed), [("GROCERY MART", 123_450, true), ("MERALCO", 321_000, true)]);
    assert_eq!(parsed.rows.iter().map(|row| row.date).collect::<Vec<_>>(), [ymd(12, 20), ymd(12, 22)]);
}

#[test]
fn dash_and_minus_signs_mark_debits() {
    let parsed = run(&support::dash_debits());
    assert_eq!(items(&parsed), [("GROCERY", 123_450, true), ("PHARMACY", 45_000, true), ("CASH IN", 200_000, false)]);
    assert!(parsed.rows[2].has(RowFlag::MaybeCredit));
}

#[test]
fn a_rows_own_date_never_stays_in_its_name() {
    let parsed = run(&support::one_dated_row());
    assert_eq!(items(&parsed), [("LAZADA ORDER", 89_900, true), ("SHOPEE ORDER", 12_000, true)]);
}

#[test]
fn two_receipts_in_one_photo_are_flagged() {
    for layout in [support::two_receipts_stacked(), support::two_receipts_side_by_side()] {
        let parsed = run(&layout);
        assert!(parsed.problems.contains(&Problem::SeveralReceipts), "{}: {:?}", layout.name, parsed.problems);
    }
    for layout in [support::restaurant(), support::quantities(), support::discounts(), support::slip()] {
        assert!(!run(&layout).problems.contains(&Problem::SeveralReceipts), "{}", layout.name);
    }
}

#[test]
fn a_long_receipt_tilted_far_keeps_every_row() {
    let parsed = run(&support::tilted_long());
    assert_eq!(parsed.rows.len(), 14);
    assert!(parsed.reconciliation.rows_match_total);
}

#[test]
fn curled_paper_pairs_names_and_amounts_by_the_local_slope() {
    let parsed = run(&support::curled());
    assert_eq!(
        items(&parsed),
        [
            ("BEEF TAPA MEAL", 14_500, true),
            ("CHICKEN ADOBO MEAL", 13_500, true),
            ("PORK SINIGANG BOWL", 16_000, true),
            ("ICED CALAMANSI JUICE", 4_500, true),
            ("LECHE FLAN SLICE", 5_500, true),
        ]
    );
    assert!(parsed.reconciliation.rows_match_total);
}

#[test]
fn the_date_printed_with_a_time_is_the_purchase_date() {
    assert_eq!(run(&support::confusions()).date, ymd(12, 26));
}

#[test]
fn an_item_count_with_an_amount_is_not_a_row_and_amounts_outside_the_column_are_not_items() {
    let quantities = run(&support::quantities());
    assert!(quantities.rows.iter().all(|row| row.amount_minor != 400));
    let restaurant = run(&support::restaurant());
    assert!(restaurant.rows.iter().filter(|row| row.included).all(|row| row.amount_minor != 200));
    assert!(quantities.lines.iter().any(|line| line.reason == LineReason::ItemCount && line.amount_minor == 400));
}

fn dates_of(parsed: &Parse) -> Vec<Option<NaiveDate>> {
    parsed.rows.iter().map(|row| row.date).collect()
}

#[test]
fn a_balance_column_under_its_header_is_never_an_expense() {
    let parsed = run(&support::debit_credit_balance());
    assert_eq!(items(&parsed), [("GROCERY MART", 123_450, true), ("MERALCO", 321_000, true)]);
    assert_eq!(dates_of(&parsed), [ymd(12, 20), ymd(12, 22)]);
    assert!(!parsed.slip);
}

#[test]
fn quantity_rows_on_a_receipt_are_never_read_as_a_running_balance() {
    let parsed = run(&support::same_unit_quantities());
    assert_eq!(parsed.rows.iter().map(|row| row.amount_minor).collect::<Vec<_>>(), [5_000, 10_000, 15_000, 20_000]);
    assert!(parsed.reconciliation.rows_match_total);
}

#[test]
fn a_balance_header_alone_is_enough_to_drop_its_column() {
    let parsed = run(&support::debit_credit_balance_short());
    assert_eq!(items(&parsed), [("GROCERY MART", 123_450, true)]);
}

fn balances(parsed: &Parse) -> Vec<(i64, bool, bool)> {
    parsed.rows.iter().map(|row| (row.amount_minor, row.included, row.has(RowFlag::MaybeBalance))).collect()
}

#[test]
fn a_running_balance_without_a_header_keeps_both_amounts_and_leaves_the_balances_unchecked() {
    for layout in [support::running_balance(), support::running_balance_newest_first()] {
        let parsed = run(&layout);
        let mut flagged: Vec<i64> =
            parsed.rows.iter().filter(|row| row.has(RowFlag::MaybeBalance)).map(|row| row.amount_minor).collect();
        flagged.sort_unstable();
        assert_eq!(flagged, [2_876_550, 5_000_000, 5_055_550, 5_376_550], "{}", layout.name);
        assert!(parsed.rows.iter().filter(|row| row.has(RowFlag::MaybeBalance)).all(|row| !row.included));
        assert!(parsed.lines.iter().any(|line| line.reason == LineReason::Credit && line.amount_minor == 2_500_000));
        assert!(parsed.problems.contains(&Problem::PossibleBalances), "{}", layout.name);
    }
}

#[test]
fn a_cut_off_receipts_quantity_rows_keep_their_line_amounts() {
    let parsed = run(&support::cut_off_quantities());
    assert_eq!(
        balances(&parsed),
        [(5_000, true, false), (10_000, true, false), (15_000, true, false), (20_000, true, false)]
    );
}

#[test]
fn balance_limit_and_minimum_due_lines_are_never_expenses_or_totals() {
    let parsed = run(&support::statement_summary());
    assert_eq!(items(&parsed), [("SM SUPERMARKET", 234_500, true), ("SHELL STATION", 150_000, true)]);
    assert_eq!(parsed.reconciliation.total_source, Some(TotalSource::RowsSum));
}

#[test]
fn a_page_of_balances_only_has_no_rows_rather_than_a_balance_as_the_total() {
    let parsed = run(&support::statement_balances_only());
    assert!(parsed.rows.is_empty(), "{:?}", items(&parsed));
    assert_eq!(parsed.reconciliation.total_minor, None);
    assert!(parsed.problems.contains(&Problem::NoRows));
}

#[test]
fn a_credit_word_never_vetoes_a_signed_debit() {
    let parsed = run(&support::bills_payment());
    assert_eq!(
        items(&parsed),
        [("BILLS PAYMENT MERALCO", 250_000, true), ("WATSONS", 150_000, true), ("GROCERY", 90_000, true)]
    );
}

#[test]
fn receipt_items_with_credit_words_stay_items() {
    let parsed = run(&support::receipt_credit_words());
    assert_eq!(
        items(&parsed),
        [("BOTTLE DEPOSIT", 1_000, true), ("GAME CREDITS", 50_000, true), ("REF 2-DOOR DOWN PAYMENT", 500_000, true)]
    );
    assert!(parsed.reconciliation.rows_match_total);
    assert!(parsed.rows.iter().all(|row| !row.has(RowFlag::MaybeCredit)));
}

#[test]
fn an_unsigned_credit_on_a_page_with_a_total_is_kept_unchecked_as_maybe_credit() {
    let parsed = run(&support::statement_total_and_payment());
    assert_eq!(
        items(&parsed),
        [("SM SUPERMARKET", 234_500, true), ("SHELL STATION", 150_000, true), ("PAYMENT RECEIVED", 500_000, false)]
    );
    assert_eq!(parsed.rows.iter().map(|row| row.has(RowFlag::MaybeCredit)).collect::<Vec<_>>(), [false, false, true]);
    assert!(parsed.reconciliation.rows_match_total);
}

#[test]
fn a_debit_list_with_a_printed_total_keeps_its_dated_rows() {
    let parsed = run(&support::debit_list_with_total());
    assert!(!parsed.slip);
    assert_eq!(
        items(&parsed),
        [("PUREGOLD GROCERY", 123_450, true), ("WATSONS", 150_000, true), ("JOLLIBEE", 26_550, true)]
    );
    assert_eq!(dates_of(&parsed), [ymd(12, 28), ymd(12, 27), ymd(12, 26)]);
    assert!(parsed.reconciliation.rows_match_total);
}

#[test]
fn unlabeled_negative_lines_on_a_receipt_do_not_replace_its_items() {
    let parsed = run(&support::receipt_negative_lines());
    assert_eq!(items(&parsed), [("SHAMPOO 1L", 50_000, true)]);
}

#[test]
fn a_list_that_drops_an_unmarked_amount_of_the_other_sign_says_so() {
    let parsed = run(&support::mixed_signs());
    assert_eq!(
        items(&parsed),
        [("SM SUPERMARKET", 234_500, false), ("LAZADA", 89_900, true), ("SHOPEE", 30_000, true)]
    );
    assert_eq!(parsed.rows.iter().map(|row| row.has(RowFlag::MaybeCredit)).collect::<Vec<_>>(), [true, false, false]);
    assert!(parsed.problems.contains(&Problem::AmbiguousSigns), "{:?}", parsed.problems);
    for layout in [support::card_list(), support::card_list_refund(), support::bills_payment(), support::restaurant()] {
        assert!(!run(&layout).problems.contains(&Problem::AmbiguousSigns), "{}", layout.name);
    }
}

#[test]
fn a_cr_mark_makes_a_credit_in_the_same_box_or_the_next() {
    let parsed = run(&support::cr_marks());
    assert_eq!(items(&parsed), [("SM SUPERMARKET", 234_500, true), ("LAZADA ORDER", 89_900, true)]);
}

#[test]
fn a_month_and_day_inside_a_receipt_item_name_stay_in_the_name() {
    let parsed = run(&support::dated_item_name());
    assert_eq!(items(&parsed), [("MAY 5 NOODLES PACK", 4_500, true)]);
}

#[test]
fn a_reprinted_total_with_the_same_amount_is_one_receipt() {
    let parsed = run(&support::reprinted_total());
    assert!(!parsed.problems.contains(&Problem::SeveralReceipts), "{:?}", parsed.problems);
}

#[test]
fn a_statement_with_its_amount_due_above_the_transactions_keeps_the_transactions() {
    let parsed = run(&support::statement_due_on_top());
    assert!(!parsed.slip);
    assert_eq!(
        items(&parsed),
        [("SM SUPERMARKET", 234_500, true), ("SHELL STATION", 150_000, true), ("PAYMENT RECEIVED", 500_000, false)]
    );
    assert!(parsed.rows[2].has(RowFlag::MaybeCredit));
    assert_eq!(dates_of(&parsed), [ymd(12, 20), ymd(12, 21), ymd(12, 22)]);
    assert!(parsed.lines.iter().any(|line| line.reason == LineReason::Balance && line.amount_minor == 1_196_500));
    assert!(parsed.rows.iter().all(|row| row.amount_minor != 1_196_500));
    assert_ne!(parsed.reconciliation.total_source, Some(TotalSource::Printed));
}

fn flags(parsed: &Parse) -> Vec<(&str, i64, bool, bool)> {
    parsed
        .rows
        .iter()
        .map(|row| (row.note.as_str(), row.amount_minor, row.included, row.has(RowFlag::MaybeCredit)))
        .collect()
}

#[test]
fn one_matching_balance_step_is_not_a_running_balance() {
    let parsed = run(&support::one_balance_step());
    assert!(parsed.rows.iter().all(|row| !row.has(RowFlag::MaybeBalance)), "{:?}", balances(&parsed));
    assert!(!parsed.problems.contains(&Problem::PossibleBalances));
}

#[test]
fn a_thank_you_payment_is_never_a_row_even_with_a_printed_total() {
    let parsed = run(&support::thanks_with_total());
    assert_eq!(flags(&parsed), [("SM SUPERMARKET", 234_500, true, false)]);
}

#[test]
fn a_printed_total_that_is_the_debits_sum_makes_them_the_purchases() {
    for layout in [support::mixed_with_debit_total(), support::mixed_with_negative_total()] {
        let parsed = run(&layout);
        assert_eq!(
            flags(&parsed),
            [
                ("SALARY", 3_000_000, false, true),
                ("BONUS", 500_000, false, true),
                ("GROCERY", 100_000, true, false),
                ("RENT", 1_000_000, true, false),
            ],
            "{}",
            layout.name
        );
        assert!(parsed.problems.contains(&Problem::AmbiguousSigns));
    }
}

#[test]
fn debits_with_a_printed_total_that_is_not_their_sum_stay_rows() {
    let parsed = run(&support::debits_total_not_sum());
    assert!(!parsed.slip);
    assert_eq!(parsed.rows.len(), 3);
    assert!(parsed.problems.contains(&Problem::RowsDifferFromTotal));
}

#[test]
fn as_many_debits_as_purchases_keeps_the_purchases_and_flags_the_debits() {
    let parsed = run(&support::two_and_two());
    assert_eq!(
        flags(&parsed),
        [
            ("SM SUPERMARKET", 234_500, true, false),
            ("MERCURY DRUG", 45_000, true, false),
            ("LAZADA", 89_900, false, true),
            ("SHOPEE", 30_000, false, true),
        ]
    );
    assert!(parsed.problems.contains(&Problem::AmbiguousSigns));
}

fn checked(parsed: &Parse) -> Vec<(&str, i64)> {
    parsed.rows.iter().filter(|row| row.included).map(|row| (row.note.as_str(), row.amount_minor)).collect()
}

fn unchecked(parsed: &Parse) -> Vec<(&str, i64)> {
    parsed.rows.iter().filter(|row| !row.included).map(|row| (row.note.as_str(), row.amount_minor)).collect()
}

#[test]
fn f1_list_rows_with_a_numeric_date_and_a_time_are_one_row_each() {
    for layout in [support::numeric_dated_list(), support::numeric_dated_list_unsigned()] {
        let parsed = run(&layout);
        assert_eq!(checked(&parsed), [("GRAB", 25_000), ("JOLLIBEE", 32_000), ("MERALCO", 250_000)], "{}", layout.name);
        assert_eq!(dates_of(&parsed), [ymd(12, 28), ymd(12, 27), ymd(12, 26)], "{}", layout.name);
        assert!(!parsed.slip);
        assert!(parsed.rows.iter().all(|row| row.flags.is_empty()), "{}", layout.name);
    }
}

#[test]
fn f2_credit_words_never_drop_a_positive_row() {
    let cut_off = run(&support::cut_off_credit_words());
    assert_eq!(checked(&cut_off), [("COKE 1L", 6_000)]);
    assert_eq!(unchecked(&cut_off), [("BOTTLE DEPOSIT", 1_000), ("GAME CREDITS", 50_000)]);
    let list = run(&support::unsigned_credit_words_list());
    assert_eq!(checked(&list), [("GRAB", 25_000)]);
    assert_eq!(
        unchecked(&list),
        [("STEAM GAME CREDITS", 50_000), ("HOTEL DEPOSIT", 200_000), ("REFUND LAZADA", 30_000)]
    );
    for parsed in [&cut_off, &list] {
        assert!(parsed.rows.iter().filter(|row| !row.included).all(|row| row.flags == [RowFlag::MaybeCredit]));
    }
}

#[test]
fn f3_header_words_inside_names_never_drop_a_row() {
    let parsed = run(&support::noise_words_in_names());
    assert_eq!(
        checked(&parsed),
        [
            ("NAIA TERMINAL 3 PARKING", 30_000),
            ("DATE NIGHT RESTO", 120_000),
            ("BATCH COFFEE", 18_000),
            ("WATSONS", 50_000)
        ]
    );
}

#[test]
fn f4_rows_after_a_first_total_in_a_list_are_kept() {
    for layout in [support::daily_totals(), support::daily_totals_positive()] {
        let parsed = run(&layout);
        assert_eq!(
            checked(&parsed),
            [("GRAB", 10_000), ("JOLLIBEE", 20_000), ("WATSONS", 40_000), ("MERCURY DRUG", 50_000)],
            "{}",
            layout.name
        );
        assert!(!parsed.reconciliation.rows_match_total, "{}", layout.name);
        assert!(parsed.problems.contains(&Problem::RowsAfterTotal), "{}", layout.name);
        assert!(parsed.lines.iter().any(|line| line.reason == LineReason::Total), "{}", layout.name);
    }
}

#[test]
fn b1_running_balances_are_unchecked_and_the_transactions_are_the_checked_rows() {
    let parsed = run(&support::running_balance());
    assert_eq!(checked(&parsed), [("GROCERY MART", 123_450), ("MERALCO", 321_000), ("SHOPEE", 55_550)]);
    assert_eq!(parsed.rows.iter().filter(|row| !row.included).count(), 4);
    assert!(parsed.rows.iter().filter(|row| !row.included).all(|row| row.amount_minor >= 2_876_550));
}

#[test]
fn la_an_amount_due_above_undated_rows_is_kept_unchecked_and_the_rows_stay() {
    let parsed = run(&support::due_on_top_undated());
    assert!(!parsed.slip);
    assert_eq!(checked(&parsed), [("SM SUPERMARKET", 234_500), ("SHELL STATION", 150_000)]);
    assert_eq!(unchecked(&parsed).iter().map(|row| row.1).collect::<Vec<_>>(), [1_196_500]);
    assert!(parsed.rows.iter().any(|row| row.flags == [RowFlag::MaybeSummary]));
}

#[test]
fn lc_debits_beside_a_salary_and_a_total_that_is_not_their_sum_are_kept_unchecked() {
    let parsed = run(&support::debits_salary_total());
    assert!(unchecked(&parsed).contains(&("GROCERY", 123_450)), "{:?}", flags(&parsed));
    assert!(unchecked(&parsed).contains(&("MERALCO", 321_000)), "{:?}", flags(&parsed));
}

#[test]
fn an_item_above_the_total_with_nothing_to_explain_it_is_unchecked() {
    let parsed = run(&support::above_total_plain());
    assert_eq!(flags(&parsed), [("CHOCOLATE CAKE", 25_000, false, false)]);
    assert_eq!(parsed.rows[0].flags, [RowFlag::AboveTotal]);
}

#[test]
fn every_flagged_row_starts_unchecked_and_every_checked_row_is_unflagged() {
    for layout in support::all() {
        let parsed = run(&layout);
        assert!(parsed.rows.iter().all(|row| row.included == row.flags.is_empty()), "{}", layout.name);
    }
}

#[test]
fn m1_purchases_named_after_a_keyword_are_rows_and_reconcile_with_the_total() {
    let cases = [
        (support::keyword_purchases_bazaar(), vec![("CASH BOX", 45_000), ("CHANGE PURSE", 15_000)]),
        (
            support::keyword_purchases_mall(),
            vec![("POINTS CAFE LATTE", 18_000), ("DISCOUNT VARIETY SOAP", 4_500), ("AMOUNT TOY", 9_900)],
        ),
        (support::keyword_purchases_shaker(), vec![("TOTAL GYM SHAKER", 35_000), ("PROTEIN BAR", 12_000)]),
        (support::keyword_purchases_bike(), vec![("BALANCE BIKE", 250_000), ("HELMET", 80_000)]),
        (
            support::keyword_purchases_gifts(),
            vec![("CREDIT CARD HOLDER", 25_000), ("VOUCHER 1000 GIFT", 100_000), ("GCASH CASH IN FEE", 2_000)],
        ),
    ];
    for (layout, expected) in cases {
        let parsed = run(&layout);
        assert!(!parsed.slip, "{}", layout.name);
        assert_eq!(checked(&parsed), expected, "{}", layout.name);
        assert!(parsed.reconciliation.rows_match_total, "{}", layout.name);
        assert!(!parsed.problems.contains(&Problem::SeveralReceipts), "{}", layout.name);
    }
}

#[test]
fn m1_without_a_total_purchases_named_after_a_keyword_are_unchecked_rows_and_no_slip() {
    let parsed = run(&support::keyword_purchases_list());
    assert!(!parsed.slip);
    assert_eq!(checked(&parsed), [("GRAB", 25_000)]);
    assert_eq!(unchecked(&parsed), [("TOTAL GYM MONTHLY", 150_000), ("BALANCE YOGA CLASS", 80_000)]);
    assert!(parsed.rows.iter().filter(|row| !row.included).all(|row| row.flags == [RowFlag::MaybeSummary]));
    assert!(parsed.lines.is_empty(), "{:?}", parsed.lines);
}

#[test]
fn l1_undated_rows_after_a_total_in_a_list_raise_rows_after_total() {
    let parsed = run(&support::undated_rows_after_total());
    assert!(parsed.problems.contains(&Problem::RowsAfterTotal), "{:?}", parsed.problems);
    assert!(!parsed.reconciliation.rows_match_total);
    assert_eq!(unchecked(&parsed), [("WATSONS", 40_000), ("MERCURY DRUG", 50_000)]);
}

#[test]
fn l2_two_named_items_on_one_row_are_two_rows() {
    let parsed = run(&support::two_items_one_row());
    assert_eq!(checked(&parsed), [("COKE", 5_000), ("SPRITE", 10_000)]);
    assert!(parsed.reconciliation.rows_match_total);
}

#[test]
fn l3_a_quantity_row_with_its_own_line_total_is_the_rows_amount() {
    let parsed = run(&support::detail_with_line_total());
    assert_eq!(checked(&parsed), [("ICED TEA · 2 × ₱45", 9_000)]);
    assert!(parsed.reconciliation.rows_match_total);
    assert!(parsed.lines.iter().any(|line| line.reason == LineReason::UnitPrice && line.amount_minor == 4_500));
}

fn scored(scores: &[f64]) -> OcrPage {
    let lines = scores
        .iter()
        .enumerate()
        .map(|(row, score)| {
            let top = 40.0 * row as f64;
            let corners = vec![
                receipt::Point { x_px: 10.0, y_px: top },
                receipt::Point { x_px: 300.0, y_px: top },
                receipt::Point { x_px: 300.0, y_px: top + 30.0 },
                receipt::Point { x_px: 10.0, y_px: top + 30.0 },
            ];
            OcrLine { text: format!("ITEM {row} 120.00"), score: *score, corners }
        })
        .collect();
    OcrPage { width: 400, height: 800, lines }
}

#[test]
fn readability_is_the_median_line_score_against_the_blurry_rule() {
    let blurry = scored(&[0.41, 0.35, 0.44]);
    let found = readability(&blurry);
    assert_eq!(found.median, Some(0.41));
    assert!(found.minimum > 0.41 && found.minimum < 1.0, "{found:?}");
    assert!(parse(&blurry, &options()).problems.contains(&Problem::Unreadable));
    let sharp = scored(&[0.94, 0.97, 0.91]);
    assert_eq!(readability(&sharp).median, Some(0.94));
    assert!(!parse(&sharp, &options()).problems.contains(&Problem::Unreadable));
    assert_eq!(readability(&OcrPage { width: 1, height: 1, lines: Vec::new() }).median, None);
}
