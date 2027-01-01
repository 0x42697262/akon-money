//! Local-only evaluation of transaction confirmations (decisions 34, 36 and 38) against a
//! labeled set of transfer screenshots, read from their REDACTED OCR only. Not run in CI; no
//! screenshot data is in the repository. It prints aggregate numbers only, never content.
//!
//! `AKON_TRANSFER_EVAL_LABELS` is the corrected labels file (`akon-tx-labels-corrected/v1`:
//! `labels[].label.{file, kind, amount, fee, date}`) and `AKON_TRANSFER_EVAL_OCR` the folder of
//! redacted OCR JSON files (`<stem>.json`). `AKON_RECEIPT_EVAL_TODAY` is the "today" of the run
//! (default 2026-12-31, the label run).
//!
//! ```sh
//! AKON_TRANSFER_EVAL_LABELS=.../transfers-labels-corrected.json \
//! AKON_TRANSFER_EVAL_OCR=.../transfers-redacted cargo run -p receipt --example eval_transfers
//! ```
//!
//! Scored per screenshot: the kind (an expense confirmation or not), the amount (a checked
//! item row of the labeled amount), the fee (a checked row of a labeled fee above zero, none
//! otherwise), the date, no checked row beyond the amount and the fee, and, for screenshots
//! that are not an expense, no checked confirmation row. The payee (decision 39) is counted
//! against the label's redacted recipient name: found, the same as the label, and never with
//! four digits in a row or a bank word.

use std::path::PathBuf;

use chrono::NaiveDate;
use receipt::parse::{money_tokens, ConfirmationStatus, RowKind};
use receipt::{parse, OcrPage, Options};
use serde_json::Value;

const DEFAULT_TODAY: &str = "2026-12-31";
const EXPENSE_KIND: &str = "transfer_confirmation";

fn to_minor(value: &Value) -> Option<i64> {
    let text = value.as_str()?.trim().replace(['₱', ' ', ','], "").replace("PHP", "");
    let (whole, fraction) = text.split_once('.').unwrap_or((&text, ""));
    let whole: i64 = whole.parse().ok()?;
    let fraction: i64 = format!("{fraction:0<2}").get(..2)?.parse().ok()?;
    whole.checked_mul(100)?.checked_add(fraction)
}

fn fail(message: &str) -> ! {
    eprintln!("{message}");
    std::process::exit(2);
}

#[derive(Default)]
struct Score {
    shots: usize,
    expenses: usize,
    others: usize,
    kind_ok: usize,
    amount_ok: usize,
    fee_expected: usize,
    fee_ok: usize,
    no_fee_ok: usize,
    date_ok: usize,
    date_missing: usize,
    date_wrong: usize,
    no_extra: usize,
    others_unchecked: usize,
    others_any_checked: usize,
    detected: usize,
    received_or_failed: usize,
    unchecked_rows: usize,
    accounted: usize,
    /// Rows read in a currency other than the main one (every page here is in pesos).
    foreign_rows: usize,
    payee_found: usize,
    payee_labeled: usize,
    payee_same: usize,
    payee_unsafe: usize,
}

const BANK_WORDS: &[&str] = &["BANK", "WALLET", "CORPORATION"];
const MAX_DIGIT_RUN: usize = 3;

fn digit_run(text: &str) -> usize {
    text.split(|ch: char| !ch.is_ascii_digit()).map(str::len).max().unwrap_or(0)
}

fn main() {
    let labels_path = std::env::var_os("AKON_TRANSFER_EVAL_LABELS")
        .map(PathBuf::from)
        .unwrap_or_else(|| fail("set AKON_TRANSFER_EVAL_LABELS and AKON_TRANSFER_EVAL_OCR"));
    let ocr_dir = std::env::var_os("AKON_TRANSFER_EVAL_OCR")
        .map(PathBuf::from)
        .unwrap_or_else(|| fail("set AKON_TRANSFER_EVAL_LABELS and AKON_TRANSFER_EVAL_OCR"));
    let today_text = std::env::var("AKON_RECEIPT_EVAL_TODAY").unwrap_or_else(|_| DEFAULT_TODAY.into());
    let today = NaiveDate::parse_from_str(&today_text, "%Y-%m-%d")
        .unwrap_or_else(|_| fail("AKON_RECEIPT_EVAL_TODAY is YYYY-MM-DD"));
    let text = std::fs::read_to_string(&labels_path).unwrap_or_else(|_| fail("cannot read the labels file"));
    let labels: Value = serde_json::from_str(&text).unwrap_or_else(|_| fail("the labels file is not JSON"));
    let options = Options {
        today,
        exponent: 2,
        symbol: "₱".into(),
        currency: "PHP".into(),
        dollar: "USD".into(),
        day_rates: Vec::new(),
    };
    let entries = labels["labels"].as_array().unwrap_or_else(|| fail("the labels have no entries"));
    let mut score = Score::default();
    for entry in entries {
        let label = &entry["label"];
        let file = label["file"].as_str().unwrap_or_default();
        let stem = file.rsplit_once('.').map_or(file, |(stem, _)| stem);
        let Ok(json) = std::fs::read_to_string(ocr_dir.join(format!("{stem}.json"))) else { continue };
        let page = OcrPage::from_json(&json).unwrap_or_else(|| fail("an OCR file is not the PaddleOCR JSON shape"));
        let parsed = parse(&page, &options);
        score.shots += 1;
        score.accounted += usize::from(money_tokens(&page, 2).len() == parsed.rows.len() + parsed.lines.len());
        score.foreign_rows += parsed.rows.iter().filter(|row| row.currency.code != options.currency).count();
        let checked: Vec<&receipt::parse::Row> = parsed.rows.iter().filter(|row| row.included).collect();
        score.unchecked_rows += parsed.rows.len() - checked.len();
        let spent = parsed.confirmation.is_some_and(|found| found.status == ConfirmationStatus::Spent);
        score.detected += usize::from(parsed.confirmation.is_some());
        score.received_or_failed +=
            usize::from(parsed.confirmation.is_some_and(|found| found.status != ConfirmationStatus::Spent));
        let expense = label["kind"].as_str() == Some(EXPENSE_KIND);
        score.kind_ok += usize::from(spent == expense);
        if !expense {
            score.others += 1;
            score.others_unchecked += usize::from(!spent);
            score.others_any_checked += usize::from(!checked.is_empty());
            continue;
        }
        score.expenses += 1;
        let labeled =
            label["recipient_name"].as_str().filter(|_| label["recipient_name_present"].as_bool() == Some(true));
        score.payee_labeled += usize::from(labeled.is_some());
        if let Some(payee) = parsed.payee.as_deref() {
            score.payee_found += 1;
            score.payee_same += usize::from(labeled == Some(payee));
            let upper = payee.to_uppercase();
            score.payee_unsafe +=
                usize::from(digit_run(payee) > MAX_DIGIT_RUN || BANK_WORDS.iter().any(|word| upper.contains(word)));
        }
        let amount = to_minor(&label["amount"]);
        let fee = to_minor(&label["fee"]).filter(|fee| *fee > 0);
        let amount_row = checked.iter().position(|row| row.kind == RowKind::Item && Some(row.amount_minor) == amount);
        score.amount_ok += usize::from(amount_row.is_some());
        let fee_row = checked
            .iter()
            .enumerate()
            .position(|(index, row)| Some(index) != amount_row && Some(row.amount_minor) == fee && fee.is_some());
        match fee {
            Some(_) => {
                score.fee_expected += 1;
                score.fee_ok += usize::from(fee_row.is_some());
            }
            None => score.no_fee_ok += usize::from(checked.len() <= 1),
        }
        let wanted = usize::from(amount_row.is_some()) + usize::from(fee_row.is_some());
        score.no_extra += usize::from(amount_row.is_some() && checked.len() == wanted);
        let date = parsed.date.map(|date| date.format("%Y-%m-%d").to_string());
        match (date, label["date"].as_str().map(String::from)) {
            (found, wanted) if found == wanted => score.date_ok += 1,
            (None, _) => score.date_missing += 1,
            _ => score.date_wrong += 1,
        }
    }
    let shots = score.shots;
    println!("| metric | transfers |");
    println!("|---|---|");
    println!("| screenshots scored | {shots} ({} expenses, {} others) |", score.expenses, score.others);
    println!("| kind right (an expense or not) | {}/{shots} |", score.kind_ok);
    println!(
        "| read as a confirmation | {}/{shots} ({} received or failed) |",
        score.detected, score.received_or_failed
    );
    println!("| amount right (a checked row) | {}/{} |", score.amount_ok, score.expenses);
    println!("| fee row right | {}/{} |", score.fee_ok, score.fee_expected);
    println!("| no fee row when none is charged | {}/{} |", score.no_fee_ok, score.expenses - score.fee_expected);
    println!(
        "| date right | {}/{} (missing {}, wrong {}) |",
        score.date_ok, score.expenses, score.date_missing, score.date_wrong
    );
    println!("| no extra checked rows | {}/{} |", score.no_extra, score.expenses);
    println!("| others: no checked confirmation | {}/{} |", score.others_unchecked, score.others);
    println!("| others with any checked row (receipt rules) | {}/{} |", score.others_any_checked, score.others);
    println!("| unchecked rows in all | {} |", score.unchecked_rows);
    println!("| every amount accounted for (decision 33) | {}/{shots} |", score.accounted);
    println!("| rows read in another currency (decision 53) | {} |", score.foreign_rows);
    println!("| payee in the note (decision 39) | {}/{} |", score.payee_found, score.expenses);
    println!("| payee as labeled | {}/{} labeled with a recipient |", score.payee_same, score.payee_labeled);
    println!("| payee with an account number or a bank word | {} |", score.payee_unsafe);
}
