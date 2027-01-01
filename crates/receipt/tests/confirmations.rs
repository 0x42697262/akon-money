//! Single-transaction confirmations (decisions 34, 36 and 38): bank and e-wallet "label → value"
//! screenshots, made up in the PaddleOCR JSON shape (`tests/fixtures/`). One expense, the amount;
//! a fee above zero as its own row; a generic note and the payee (decision 39); nothing checked for money received, a failed
//! transfer or a form before sending.

#![allow(clippy::unwrap_used, clippy::expect_used)]

mod support;

use chrono::NaiveDate;
use receipt::parse::{
    Confirmation, ConfirmationKind, ConfirmationStatus, LineReason, Problem, Row, RowFlag, RowKind, TotalSource,
    FEE_NOTE, PAYMENT_NOTE, TRANSFER_NOTE,
};
use receipt::{parse, Options, Parse};

fn options() -> Options {
    Options {
        today: NaiveDate::from_ymd_opt(2026, 12, 31).unwrap(),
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

fn rows(parsed: &Parse) -> Vec<(RowKind, &str, i64, bool)> {
    parsed.rows.iter().map(|row| (row.kind, row.note.as_str(), row.amount_minor, row.included)).collect()
}

fn reasons(parsed: &Parse) -> Vec<(i64, LineReason)> {
    let mut lines: Vec<(i64, LineReason)> = parsed.lines.iter().map(|line| (line.amount_minor, line.reason)).collect();
    lines.sort_by_key(|(minor, reason)| (*minor, format!("{reason:?}")));
    lines
}

fn ymd(year: i32, month: u32, day: u32) -> Option<NaiveDate> {
    NaiveDate::from_ymd_opt(year, month, day)
}

fn spent(kind: ConfirmationKind, amount_minor: i64, fee_minor: Option<i64>, total_minor: Option<i64>) -> Confirmation {
    Confirmation { kind, status: ConfirmationStatus::Spent, amount_minor, fee_minor, total_minor }
}

fn checked_amounts(parsed: &Parse) -> Vec<i64> {
    checked(parsed).iter().map(|row| row.amount_minor).collect()
}

fn checked(parsed: &Parse) -> Vec<&Row> {
    parsed.rows.iter().filter(|row| row.included).collect()
}

#[test]
fn a_bank_transfer_is_one_expense_and_a_free_fee_adds_nothing() {
    let parsed = run(&support::transfer_bank_free_fee());
    assert_eq!(rows(&parsed), [(RowKind::Item, "Transfer · MARIA SANTOS", 234_567, true)]);
    assert_eq!(
        reasons(&parsed),
        [
            (500, LineReason::StatusBar),
            (1_500, LineReason::Waived),
            (234_567, LineReason::Repeated),
            (234_567, LineReason::Total),
        ]
    );
    assert_eq!(parsed.confirmation, Some(spent(ConfirmationKind::Transfer, 234_567, None, Some(234_567))));
    assert_eq!(parsed.date, ymd(2026, 3, 14));
    assert_eq!(parsed.rows[0].date, ymd(2026, 3, 14));
    assert_eq!(parsed.rows[0].name, "Transfer · MARIA SANTOS");
    assert_eq!(parsed.store_name, None);
    assert!(!parsed.slip);
    assert_eq!(parsed.reconciliation.total_minor, Some(234_567));
    assert_eq!(parsed.reconciliation.total_source, Some(TotalSource::Printed));
    assert!(parsed.reconciliation.rows_match_total);
    assert!(parsed.problems.is_empty(), "{:?}", parsed.problems);
}

#[test]
fn a_zero_fee_is_a_zero_line_and_the_total_is_never_counted_twice() {
    let parsed = run(&support::transfer_wallet_zero_fee());
    assert_eq!(rows(&parsed), [(RowKind::Item, "Transfer · ANA REYES", 320_000, true)]);
    assert_eq!(
        reasons(&parsed),
        [
            (0, LineReason::Zero),
            (300, LineReason::StatusBar),
            (320_000, LineReason::Repeated),
            (320_000, LineReason::Total),
        ]
    );
    assert_eq!(parsed.confirmation, Some(spent(ConfirmationKind::Transfer, 320_000, None, Some(320_000))));
    assert_eq!(parsed.date, ymd(2026, 3, 2));
    assert!(parsed.reconciliation.rows_match_total);
}

#[test]
fn a_fee_above_zero_is_its_own_row_beside_the_headline_amount() {
    let parsed = run(&support::transfer_headline_fee());
    assert_eq!(
        rows(&parsed),
        [(RowKind::Item, "Transfer · J** D***", 150_000, true), (RowKind::Service, "Fee · J** D***", 1_500, true)]
    );
    assert!(parsed.lines.is_empty(), "{:?}", parsed.lines);
    assert_eq!(parsed.confirmation, Some(spent(ConfirmationKind::Transfer, 150_000, Some(1_500), None)));
    assert_eq!(parsed.date, ymd(2026, 3, 7));
    assert_eq!(parsed.reconciliation.rows_sum_minor, Some(151_500));
    assert!(!parsed.reconciliation.total_source.is_some_and(TotalSource::printed));
    assert!(parsed.problems.is_empty(), "{:?}", parsed.problems);
}

#[test]
fn values_printed_under_their_labels_pair_with_them() {
    let parsed = run(&support::transfer_label_above());
    assert_eq!(rows(&parsed), [(RowKind::Item, "Transfer · JUAN D.", 500_000, true)]);
    assert_eq!(reasons(&parsed), [(0, LineReason::Zero)]);
    assert_eq!(parsed.date, ymd(2026, 12, 18));
    assert_eq!(parsed.time, chrono::NaiveTime::from_hms_opt(22, 37, 0));
}

#[test]
fn amounting_to_and_the_total_deducted_are_one_expense_without_a_date() {
    let parsed = run(&support::transfer_amounting_to());
    assert_eq!(rows(&parsed), [(RowKind::Item, "Transfer · ANA REYES", 410_000, true)]);
    assert_eq!(
        reasons(&parsed),
        [(0, LineReason::Zero), (410_000, LineReason::Repeated), (410_000, LineReason::Total)]
    );
    assert_eq!(parsed.date, None);
    assert_eq!(parsed.problems, [Problem::NoDate]);
}

#[test]
fn the_total_deducted_alone_is_the_amount_when_the_fee_is_zero() {
    let parsed = run(&support::transfer_total_deducted());
    assert_eq!(rows(&parsed), [(RowKind::Item, TRANSFER_NOTE, 250_000, true)]);
    assert_eq!(reasons(&parsed), [(0, LineReason::Zero), (400, LineReason::StatusBar)]);
    assert_eq!(parsed.date, ymd(2026, 1, 20));
}

#[test]
fn a_total_of_amount_plus_fee_reconciles_and_is_not_a_row() {
    let parsed = run(&support::transfer_fee_in_total());
    assert_eq!(
        rows(&parsed),
        [(RowKind::Item, "Transfer · ANA REYES", 100_000, true), (RowKind::Service, "Fee · ANA REYES", 1_500, true)]
    );
    assert_eq!(reasons(&parsed), [(101_500, LineReason::Total), (101_500, LineReason::Total)]);
    assert_eq!(parsed.confirmation, Some(spent(ConfirmationKind::Transfer, 100_000, Some(1_500), Some(101_500))));
    assert_eq!(parsed.reconciliation.total_minor, Some(101_500));
    assert!(parsed.reconciliation.rows_match_total);
    assert!(parsed.problems.is_empty(), "{:?}", parsed.problems);
}

#[test]
fn purchases_from_a_merchant_are_payments() {
    for (layout, note, amount, date) in [
        (support::payment_qr(), "Payment · KAPE CORNER", 74_900, ymd(2026, 9, 23)),
        (support::payment_merchant(), "Payment · KAPE CORNER", 74_500, ymd(2026, 6, 7)),
        (support::payment_load(), PAYMENT_NOTE, 10_000, ymd(2026, 8, 19)),
    ] {
        let parsed = run(&layout);
        assert_eq!(rows(&parsed), [(RowKind::Item, note, amount, true)], "{}", layout.name);
        assert_eq!(parsed.confirmation.map(|found| found.kind), Some(ConfirmationKind::Payment), "{}", layout.name);
        assert_eq!(parsed.date, date, "{}", layout.name);
        assert_eq!(parsed.store_name, None, "{}", layout.name);
        assert!(parsed.problems.is_empty(), "{}: {:?}", layout.name, parsed.problems);
    }
}

#[test]
fn a_failed_transfer_keeps_its_amount_unchecked_and_says_so() {
    let parsed = run(&support::transfer_failed());
    assert!(checked(&parsed).is_empty(), "{:?}", parsed.rows);
    assert_eq!(rows(&parsed), [(RowKind::Item, "Transfer · ANA REYES", 100, false)]);
    assert_eq!(parsed.rows[0].flags, [RowFlag::TransferFailed]);
    assert_eq!(parsed.confirmation.map(|found| found.status), Some(ConfirmationStatus::Failed));
    assert!(parsed.problems.contains(&Problem::TransferFailed), "{:?}", parsed.problems);
    assert!(!parsed.problems.contains(&Problem::RowsDifferFromTotal), "{:?}", parsed.problems);
}

#[test]
fn money_received_is_never_checked() {
    let parsed = run(&support::transfer_received());
    assert!(checked(&parsed).is_empty(), "{:?}", parsed.rows);
    assert_eq!(rows(&parsed), [(RowKind::Item, TRANSFER_NOTE, 200_000, false)]);
    assert_eq!(parsed.rows[0].flags, [RowFlag::MoneyReceived]);
    assert_eq!(parsed.confirmation.map(|found| found.status), Some(ConfirmationStatus::Received));
    assert!(parsed.problems.contains(&Problem::MoneyReceived), "{:?}", parsed.problems);
}

#[test]
fn a_form_before_sending_has_no_checked_row() {
    let parsed = run(&support::transfer_form());
    assert!(checked(&parsed).is_empty(), "{:?}", parsed.rows);
    assert_eq!(parsed.confirmation, None);
    assert!(parsed.lines.iter().any(|line| line.amount_minor == 5_000_000 && line.reason == LineReason::Balance));
    assert!(parsed.lines.iter().any(|line| line.amount_minor == 504_073 && line.reason == LineReason::Balance));
}

#[test]
fn a_confirmation_note_is_a_generic_word_then_at_most_the_payee() {
    for layout in support::confirmations() {
        let parsed = run(&layout);
        for row in &parsed.rows {
            let (word, rest) = row.note.split_once(" · ").unwrap_or((row.note.as_str(), ""));
            let allowed = [TRANSFER_NOTE, PAYMENT_NOTE, FEE_NOTE];
            assert!(allowed.contains(&word), "{}: {:?}", layout.name, row.note);
            assert_eq!(rest, parsed.payee.as_deref().unwrap_or_default(), "{}", layout.name);
            assert!(!rest.chars().any(|ch| ch.is_ascii_digit()), "{}: {:?}", layout.name, row.note);
            assert_eq!(row.name, row.note, "{}", layout.name);
        }
        assert_eq!(parsed.store_name, None, "{}", layout.name);
    }
}

#[test]
fn receipts_slips_and_lists_are_never_confirmations() {
    for layout in support::all()
        .into_iter()
        .filter(|layout| !support::confirmations().iter().any(|confirmation| confirmation.name == layout.name))
    {
        assert_eq!(run(&layout).confirmation, None, "{}", layout.name);
    }
}

fn money_text(minor: i64) -> String {
    let whole = minor / 100;
    let mut grouped = String::new();
    for (index, digit) in whole.to_string().chars().rev().enumerate() {
        if index > 0 && index % 3 == 0 {
            grouped.push(',');
        }
        grouped.push(digit);
    }
    format!("PHP {}.{:02}", grouped.chars().rev().collect::<String>(), minor % 100)
}

const AMOUNT_LABELS: &[&str] = &["Amount", "Transfer Amount", "Amounting to", "Paid to merchant"];
const FEE_LABELS: &[&str] = &["Fee", "Transfer Fee", "Transaction Fee", "Service Fee"];
const TOTAL_LABELS: &[&str] = &["Total", "Total Amount", "Total Amount Deducted"];

proptest::proptest! {
    #![proptest_config(proptest::prelude::ProptestConfig::with_cases(300))]

    /// Any arrangement of one confirmation's amount, fee and total gives exactly one checked
    /// amount row and a checked fee row only for a fee above zero that is not "FREE"; the
    /// headline and the total never become rows, and every amount on the page is accounted for.
    #[test]
    fn a_confirmation_is_one_amount_and_its_fee_whatever_the_layout(
        amount in 100_i64..100_000_000,
        fee in proptest::prop_oneof![proptest::strategy::Just(0_i64), 1_i64..5_000],
        waived in proptest::bool::ANY,
        headline in proptest::bool::ANY,
        total in proptest::bool::ANY,
        above in proptest::bool::ANY,
        amount_label in proptest::sample::select(AMOUNT_LABELS),
        fee_label in proptest::sample::select(FEE_LABELS),
        total_label in proptest::sample::select(TOTAL_LABELS),
    ) {
        let charged = if waived { 0 } else { fee };
        let pair = |layout: support::Layout, label: &str, value: &str| {
            if above { layout.text(label).text(value) } else { layout.item(label, value) }
        };
        let mut layout = support::Layout::new("generated").text("Transfer Successful!");
        if headline {
            layout = layout.segments(&[support::left(300.0, &money_text(amount))]);
        }
        layout = pair(layout, amount_label, &money_text(amount));
        let fee_text = if waived { format!("{} FREE", money_text(fee)) } else { money_text(fee) };
        layout = pair(layout, fee_label, &fee_text);
        if total {
            layout = pair(layout, total_label, &money_text(amount + charged));
        }
        layout = layout.item("Reference Number", "123456");
        let page = layout.page();
        let parsed = parse(&page, &options());
        let mut wanted = vec![amount];
        if charged > 0 {
            wanted.push(charged);
        }
        let found: Vec<i64> = checked(&parsed).iter().map(|row| row.amount_minor).collect();
        proptest::prop_assert_eq!(found, wanted, "rows {:?} lines {:?}", parsed.rows, parsed.lines);
        proptest::prop_assert!(parsed.confirmation.is_some());
        proptest::prop_assert_eq!(
            receipt::parse::money_tokens(&page, 2).len(),
            parsed.rows.len() + parsed.lines.len()
        );
    }
}

#[test]
fn a_list_of_equal_transfers_is_never_one_expense() {
    for layout in [support::transfer_list_equal_label_above(), support::transfer_list_equal_headlines()] {
        let parsed = run(&layout);
        assert_eq!(parsed.confirmation, None, "{}", layout.name);
        assert_eq!(checked_amounts(&parsed), [50_000, 50_000], "{}: {:?}", layout.name, parsed.rows);
    }
    let parsed = run(&support::transfer_list_equal_amounts());
    assert_eq!(parsed.confirmation, None);
    assert!(parsed.lines.iter().all(|line| line.reason != LineReason::Repeated), "{:?}", parsed.lines);
    let found = parsed.rows.iter().filter(|row| row.amount_minor == 50_000).count()
        + parsed.lines.iter().filter(|line| line.amount_minor == 50_000).count();
    assert_eq!(found, 2);
}

#[test]
fn an_amount_equal_to_the_total_already_includes_the_fee() {
    let parsed = run(&support::transfer_fee_included());
    assert_eq!(
        rows(&parsed),
        [(RowKind::Item, TRANSFER_NOTE, 50_000, true), (RowKind::Service, FEE_NOTE, 1_500, true)]
    );
    assert_eq!(parsed.rows[0].printed_minor, 51_500);
    assert_eq!(reasons(&parsed), [(51_500, LineReason::Total)]);
    assert_eq!(parsed.confirmation, Some(spent(ConfirmationKind::Transfer, 50_000, Some(1_500), Some(51_500))));
    assert_eq!(parsed.reconciliation.rows_sum_minor, Some(51_500));
    assert!(parsed.reconciliation.rows_match_total);
    assert!(parsed.problems.is_empty(), "{:?}", parsed.problems);
}

#[test]
fn a_total_amount_sent_with_a_fee_is_the_amount_plus_the_fee() {
    let parsed = run(&support::transfer_total_sent_fee());
    assert_eq!(
        rows(&parsed),
        [(RowKind::Item, TRANSFER_NOTE, 50_000, true), (RowKind::Service, FEE_NOTE, 1_500, true)]
    );
    assert_eq!(parsed.rows[0].printed_minor, 51_500);
    assert!(parsed.lines.is_empty(), "{:?}", parsed.lines);
    assert!(parsed.reconciliation.rows_match_total);
    assert_eq!(parsed.date, ymd(2026, 3, 1));
}

#[test]
fn a_screen_before_sending_checks_nothing() {
    for layout in [support::transfer_review_before_sending(), support::transfer_send_form_with_amount()] {
        let parsed = run(&layout);
        assert!(checked(&parsed).is_empty(), "{}: {:?}", layout.name, parsed.rows);
        assert!(!parsed.rows.is_empty(), "{}", layout.name);
        assert!(
            parsed.rows.iter().all(|row| row.flags == [RowFlag::NotCompleted]),
            "{}: {:?}",
            layout.name,
            parsed.rows
        );
        assert!(parsed.problems.contains(&Problem::NotCompleted), "{}: {:?}", layout.name, parsed.problems);
        assert_eq!(parsed.confirmation.map(|found| found.status), Some(ConfirmationStatus::NotCompleted));
    }
}

#[test]
fn credited_and_received_money_is_never_checked() {
    for layout in [support::transfer_credited(), support::transfer_receive_money()] {
        let parsed = run(&layout);
        assert!(checked(&parsed).is_empty(), "{}: {:?}", layout.name, parsed.rows);
        assert_eq!(
            parsed.confirmation.map(|found| found.status),
            Some(ConfirmationStatus::Received),
            "{}",
            layout.name
        );
        assert!(parsed.problems.contains(&Problem::MoneyReceived), "{}", layout.name);
    }
}

#[test]
fn a_merchant_payment_is_a_payment_whatever_the_merchant_is_called() {
    let parsed = run(&support::payment_named_transfer());
    assert_eq!(rows(&parsed), [(RowKind::Item, "Payment · TRANSFER CAFE", 18_000, true)]);
}

#[test]
fn a_fee_row_never_carries_a_bank_name() {
    let parsed = run(&support::transfer_bank_named_fee());
    assert_eq!(
        rows(&parsed),
        [(RowKind::Item, TRANSFER_NOTE, 100_000, true), (RowKind::Service, FEE_NOTE, 2_500, true)]
    );
    assert!(parsed.rows.iter().all(|row| !row.name.contains("SOMEBANK")));
}

#[test]
fn a_transaction_whose_amounts_do_not_fit_checks_nothing_and_says_so() {
    for layout in [
        support::transfer_two_fees(),
        support::payment_cashback(),
        support::payment_points(),
        support::transfer_total_mismatch(),
    ] {
        let parsed = run(&layout);
        assert_eq!(parsed.confirmation, None, "{}", layout.name);
        assert!(checked(&parsed).is_empty(), "{}: {:?}", layout.name, parsed.rows);
        assert!(!parsed.rows.is_empty(), "{}", layout.name);
        assert!(parsed.rows.iter().all(|row| !row.flags.is_empty()), "{}: {:?}", layout.name, parsed.rows);
        assert!(parsed.problems.contains(&Problem::UnclearTransaction), "{}: {:?}", layout.name, parsed.problems);
        assert!(!parsed.problems.contains(&Problem::RowsDifferFromTotal), "{}: {:?}", layout.name, parsed.problems);
        assert_eq!(parsed.store_name, None, "{}", layout.name);
    }
}

#[test]
fn a_receipt_paid_by_transfer_keeps_its_item() {
    let parsed = run(&support::receipt_paid_by_transfer());
    assert_eq!(parsed.confirmation, None);
    assert!(parsed.rows.iter().any(|row| row.note == "LATTE" && row.amount_minor == 15_000 && row.included));
}

#[test]
fn a_card_slip_with_an_amount_and_a_reference_stays_a_slip() {
    let parsed = run(&support::slip_with_amount_and_reference());
    assert_eq!(parsed.confirmation, None);
    assert_eq!(parsed.store_name.as_deref(), Some("SARI BAY TRADING"));
    assert!(!parsed.problems.contains(&Problem::UnclearTransaction));
}

#[test]
fn a_notification_that_repeats_the_amount_in_a_sentence_is_a_repeat() {
    let parsed = run(&support::transfer_you_sent_notification());
    assert_eq!(rows(&parsed), [(RowKind::Item, TRANSFER_NOTE, 50_000, true)]);
    assert_eq!(
        reasons(&parsed),
        [
            (0, LineReason::Zero),
            (50_000, LineReason::Repeated),
            (50_000, LineReason::Repeated),
            (50_000, LineReason::Total)
        ]
    );
}
