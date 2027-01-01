//! The payee in a confirmation's notes (decision 39): "Transfer · <payee>" and "Payment ·
//! <biller>" as printed, "Fee · <payee>" for the fee row; never an account number, a reference
//! number or a bank name; the generic word alone when no payee is found; within 64 characters,
//! the payee shortened and the generic word kept.

#![allow(clippy::unwrap_used, clippy::expect_used)]

mod support;

use chrono::NaiveDate;
use receipt::note::MAX_NOTE_CHARS;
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

fn notes(parsed: &Parse) -> Vec<&str> {
    parsed.rows.iter().map(|row| row.note.as_str()).collect()
}

fn digit_run(text: &str) -> usize {
    let mut longest = 0;
    let mut current = 0;
    for ch in text.chars() {
        current = if ch.is_ascii_digit() { current + 1 } else { 0 };
        longest = longest.max(current);
    }
    longest
}

#[test]
fn each_confirmation_names_its_payee_as_printed() {
    let cases: Vec<(support::Layout, Vec<&str>)> = vec![
        (support::transfer_bank_free_fee(), vec!["Transfer · MARIA SANTOS"]),
        (support::transfer_wallet_zero_fee(), vec!["Transfer · ANA REYES"]),
        (support::transfer_headline_fee(), vec!["Transfer · J** D***", "Fee · J** D***"]),
        (support::transfer_label_above(), vec!["Transfer · JUAN D."]),
        (support::transfer_amounting_to(), vec!["Transfer · ANA REYES"]),
        (support::transfer_fee_in_total(), vec!["Transfer · ANA REYES", "Fee · ANA REYES"]),
        (support::payment_qr(), vec!["Payment · KAPE CORNER"]),
        (support::payment_merchant(), vec!["Payment · KAPE CORNER"]),
        (support::transfer_failed(), vec!["Transfer · ANA REYES"]),
        (support::transfer_review_before_sending(), vec!["Transfer · JUAN DELA CRUZ", "Fee · JUAN DELA CRUZ"]),
        (support::payment_named_transfer(), vec!["Payment · TRANSFER CAFE"]),
    ];
    for (layout, wanted) in cases {
        let parsed = run(&layout);
        assert_eq!(notes(&parsed), wanted, "{}", layout.name);
        let payee = wanted.first().and_then(|note| note.split_once(" · ")).map(|(_, payee)| payee.to_string());
        assert_eq!(parsed.payee.clone(), payee, "{}", layout.name);
        for row in &parsed.rows {
            assert_eq!(row.name, row.note, "{}", layout.name);
        }
    }
}

#[test]
fn without_a_payee_the_note_keeps_the_generic_word() {
    let cases: Vec<(support::Layout, Vec<&str>)> = vec![
        (support::transfer_total_deducted(), vec!["Transfer"]),
        (support::payment_load(), vec!["Payment"]),
        (support::transfer_received(), vec!["Transfer"]),
        (support::transfer_fee_included(), vec!["Transfer", "Fee"]),
        (support::transfer_bank_named_fee(), vec!["Transfer", "Fee"]),
        (support::transfer_you_sent_notification(), vec!["Transfer"]),
        (support::transfer_receive_money(), vec!["Transfer"]),
    ];
    for (layout, wanted) in cases {
        let parsed = run(&layout);
        assert_eq!(notes(&parsed), wanted, "{}", layout.name);
        assert_eq!(parsed.payee.clone(), None, "{}", layout.name);
    }
}

fn to_page(lines: &[&str]) -> support::Layout {
    let mut layout = support::Layout::new("payee").segments(&[support::left(280.0, "Transfer Successful!")]);
    layout = layout.text("To");
    for line in lines {
        layout = layout.text(line);
    }
    layout
        .item("Transfer Amount", "PHP 1,000.00")
        .item("Transfer Fee", "PHP 15.00")
        .item("Reference Number", "584172")
        .item("Date", "20 Jun 2026, 16:17")
}

#[test]
fn bank_names_accounts_and_masks_are_never_the_payee() {
    let cases: Vec<(Vec<&str>, Option<&str>)> = vec![
        (vec!["JUAN DELA CRUZ", "East Rural Bank, Inc.", "Acct. No.: 101157787633"], Some("JUAN DELA CRUZ")),
        (vec!["ANA", "Some Wallet / SomePay", "Mobile No.: 09170000000"], Some("ANA")),
        (vec!["SomePay/Some-Xchange", "PEDRO S. REYES (QR Code)", "xxxxxxxxx672"], Some("PEDRO S. REYES")),
        (vec!["SOMEPAY", "PEDRO S. REYES (QR Code)", "xxxxxxxxx672"], Some("PEDRO S. REYES")),
        (vec!["MARIA C. SANTOS >", "SomePay"], Some("MARIA C. SANTOS")),
        (vec!["09170000000", "Some Bank"], None),
        (vec!["XXXXXXX2302"], None),
        (vec!["Some Savings Bank"], None),
    ];
    for (lines, wanted) in cases {
        let parsed = run(&to_page(&lines));
        assert_eq!(parsed.payee.clone().as_deref(), wanted, "{lines:?}");
        for row in &parsed.rows {
            assert!(digit_run(&row.note) < 4, "{lines:?}: {}", row.note);
            assert!(!row.note.to_uppercase().contains("BANK"), "{lines:?}: {}", row.note);
        }
    }
}

#[test]
fn a_long_payee_shortens_and_the_generic_word_stays() {
    let name = "MARIA CLARISSA DELOS SANTOS-VILLANUEVA DE LA PAZ Y GONZALES TRADING AND SERVICES";
    let parsed = run(&to_page(&[name]));
    assert_eq!(parsed.rows.len(), 2);
    for (row, word) in parsed.rows.iter().zip(["Transfer · ", "Fee · "]) {
        assert!(row.note.chars().count() <= MAX_NOTE_CHARS, "{}", row.note);
        assert!(row.note.starts_with(&format!("{word}MARIA CLARISSA")), "{}", row.note);
        assert!(row.note.ends_with('…'), "{}", row.note);
    }
    assert_eq!(parsed.payee.clone().as_deref(), Some(name));
}

/// Words a name in the property never is: bank and label words end the payee on purpose.
const RESERVED: &[&str] = &[
    "BANK",
    "BANCO",
    "BANKING",
    "CORP",
    "CORPORATION",
    "WALLET",
    "COOPERATIVE",
    "TO",
    "FROM",
    "DATE",
    "TIME",
    "NOTE",
    "NOTES",
    "PURPOSE",
    "ACCOUNT",
    "ACCT",
    "MOBILE",
    "STATUS",
    "METHOD",
    "CHANNEL",
    "SHARE",
    "DONE",
    "PRODUCT",
    "MESSAGE",
    "FEE",
    "FEES",
    "TOTAL",
    "AMOUNT",
    "REF",
    "REFERENCE",
    "PAYEE",
    "MERCHANT",
    "BILLER",
    "RECIPIENT",
];

proptest::proptest! {
    #![proptest_config(proptest::prelude::ProptestConfig::with_cases(200))]

    /// Whatever name and account a transfer prints, the notes keep the name's words, never a
    /// number of four digits or more, and never pass 64 characters.
    #[test]
    fn notes_keep_the_name_and_never_an_account(
        words in proptest::collection::vec("[A-Z]{2,12}", 1..6),
        account in "[0-9]{6,16}",
        masked in proptest::bool::ANY,
    ) {
        proptest::prop_assume!(!words.iter().any(|word| RESERVED.contains(&word.as_str())));
        let name = words.join(" ");
        let account = if masked { format!("XXXXXXX{}", &account[account.len() - 4..]) } else { account };
        let parsed = run(&to_page(&[&name, &account]));
        proptest::prop_assert_eq!(parsed.rows.len(), 2);
        for row in &parsed.rows {
            proptest::prop_assert!(digit_run(&row.note) < 4, "{}", row.note);
            proptest::prop_assert!(row.note.chars().count() <= MAX_NOTE_CHARS, "{}", row.note);
            proptest::prop_assert!(row.note.contains(&words[0]), "{}", row.note);
        }
    }
}

fn payee_of(lines: &[&str]) -> (Option<String>, Vec<String>) {
    let parsed = run(&to_page(lines));
    (parsed.payee.clone(), parsed.rows.iter().map(|row| row.note.clone()).collect())
}

#[test]
fn a_bank_or_wallet_name_is_never_the_payee() {
    let cases: Vec<(Vec<&str>, Option<&str>)> = vec![
        (vec!["BDO Unibank", "JUAN DELA CRUZ", "XXXXXX1234"], Some("JUAN DELA CRUZ")),
        (vec!["LANDBANK OF THE PHILIPPINES", "ANA REYES"], Some("ANA REYES")),
        (vec!["Land Bank of the Philippines", "PEDRO SANTOS"], Some("PEDRO SANTOS")),
        (vec!["Metrobank"], None),
        (vec!["GCash"], None),
        (vec!["Security Bank"], None),
        (vec!["JUAN DELA CRUZ - BDO"], Some("JUAN DELA CRUZ")),
        (vec!["JUAN DELA CRUZ (BPI)"], Some("JUAN DELA CRUZ")),
        (vec!["JUAN DELA CRUZ BPI 1234"], Some("JUAN DELA CRUZ")),
        (vec!["ANA REYES BPI"], Some("ANA REYES")),
        (vec!["ANA GCash"], Some("ANA")),
        (vec!["ANA REYES Land Bank"], Some("ANA REYES")),
        (vec!["MERALCO"], Some("MERALCO")),
        (vec!["MAYA SANTOS"], Some("MAYA SANTOS")),
    ];
    for (lines, wanted) in cases {
        let (payee, notes) = payee_of(&lines);
        assert_eq!(payee.as_deref(), wanted, "{lines:?}");
        let word = wanted.map_or_else(|| "Transfer".to_string(), |name| format!("Transfer · {name}"));
        assert_eq!(notes.first(), Some(&word), "{lines:?}");
    }
}

#[test]
fn an_unlabeled_bank_line_above_the_account_is_never_the_payee() {
    let layout = support::Layout::new("unlabeled-bank")
        .segments(&[support::left(260.0, "BANK TRANSFER")])
        .segments(&[support::left(280.0, "SUCCESSFUL")])
        .segments(&[support::left(300.0, "BPI Family Savings")])
        .segments(&[support::left(300.0, "XXXXXXX1234")])
        .segments(&[support::left(300.0, "Amounting to")])
        .segments(&[support::left(260.0, "PHP 4,100.00")])
        .item("Transaction Fee", "PHP 0.00")
        .item("Total Amount Deducted", "PHP 4,100.00")
        .segments(&[support::left(300.0, "Reference Number")])
        .segments(&[support::left(300.0, "PF886533")]);
    let parsed = run(&layout);
    assert_eq!(parsed.payee, None);
    assert_eq!(notes(&parsed), ["Transfer"]);
}

#[test]
fn numbers_and_masked_fragments_beside_a_name_never_reach_the_note() {
    let cases: Vec<(Vec<&str>, Option<&str>)> = vec![
        (vec!["JUAN DELA CRUZ 0917-123-4567"], Some("JUAN DELA CRUZ")),
        (vec!["JUAN 09171234567 CRUZ"], None),
        (vec!["GoTyme", "xxxxxxxxx672"], None),
        (vec!["xxxxxxxxx672", "SOMEONE ELSE"], None),
        (vec!["ANA REYES ***456"], Some("ANA REYES")),
        (vec!["ANA REYES •••• 456"], Some("ANA REYES")),
        (vec!["J** D*** +63 9** *** 4567"], Some("J** D***")),
    ];
    for (lines, wanted) in cases {
        let (payee, notes) = payee_of(&lines);
        assert_eq!(payee.as_deref(), wanted, "{lines:?}");
        for note in notes {
            assert!(!note.chars().any(|ch| ch.is_ascii_digit() || ch == '•'), "{lines:?}: {note}");
            assert!(!note.contains("672") && !note.contains("+63"), "{lines:?}: {note}");
        }
    }
}

#[test]
fn the_sender_block_is_never_the_payee() {
    let layout = support::Layout::new("sender-only")
        .segments(&[support::left(280.0, "Transfer Successful!")])
        .text("From")
        .text("JUAN DELA CRUZ")
        .text("XXXXXXX1234")
        .item("Transfer Amount", "PHP 1,000.00")
        .item("Reference Number", "584172")
        .item("Date", "20 Jun 2026, 16:17");
    let parsed = run(&layout);
    assert_eq!(parsed.payee, None);
    assert_eq!(notes(&parsed), ["Transfer"]);
}
