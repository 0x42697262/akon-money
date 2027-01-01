//! Local-only evaluation of the parser against a labeled receipt set (the M0 metrics). Not run in
//! CI; no receipt data is in the repository. It prints aggregate numbers only, never receipt
//! content.
//!
//! `AKON_RECEIPT_EVAL_DIR` holds `labels-corrected.json` and `ocr/<photo>.json` (the PaddleOCR
//! JSON of each photo); `AKON_RECEIPT_EVAL_LABELS` and `AKON_RECEIPT_EVAL_OCR` override the two
//! paths. `AKON_RECEIPT_EVAL_TODAY` is the "today" of the run (default 2026-12-30, the M0 run).
//!
//! ```sh
//! AKON_RECEIPT_EVAL_DIR=~/receipts cargo run -p receipt --example eval
//! ```
//!
//! Row matching follows `m0/score.py`: an exact amount and a fuzzy name (RapidFuzz token-set
//! ratio ≥ 60 or partial ratio ≥ 80, reimplemented here), service and tax rows by kind and
//! amount, a slip's row by amount.

use std::collections::BTreeSet;
use std::path::PathBuf;

use chrono::NaiveDate;
use receipt::parse::{money_tokens, Problem, RowFlag, RowKind, VatStatus};
use receipt::{parse, OcrPage, Options};
use serde_json::Value;

const DEFAULT_TODAY: &str = "2026-12-30";

struct Expected {
    name: String,
    amount: Option<i64>,
    kind: &'static str,
}

struct Predicted {
    name: String,
    note: String,
    amount: i64,
    kind: RowKind,
}

fn to_minor(value: &Value) -> Option<i64> {
    let text = value.as_str()?.trim().replace(['₱', ' '], "").replace("PHP", "");
    let negative = text.starts_with('-') || (text.starts_with('(') && text.ends_with(')'));
    let text = text.trim_matches(|ch| ch == '-' || ch == '(' || ch == ')');
    let (whole, fraction) = match text.rsplit_once('.') {
        Some((whole, fraction)) if fraction.len() <= 2 => (whole, fraction),
        _ => (text, ""),
    };
    let whole: i64 = whole.replace(',', "").parse().ok()?;
    let fraction: i64 = format!("{fraction:0<2}").parse().ok()?;
    let minor = whole.checked_mul(100)?.checked_add(fraction)?;
    Some(if negative { -minor } else { minor })
}

fn text_of(value: &Value) -> String {
    value.as_str().unwrap_or_default().to_string()
}

fn expected_rows(label: &Value) -> Vec<Expected> {
    let mut rows: Vec<Expected> = label["items"]
        .as_array()
        .map(|items| {
            items
                .iter()
                .map(|item| Expected { name: text_of(&item["name"]), amount: to_minor(&item["amount"]), kind: "item" })
                .collect()
        })
        .unwrap_or_default();
    if rows.is_empty() {
        rows.push(Expected { name: text_of(&label["store"]), amount: to_minor(&label["total"]), kind: "total" });
    }
    if let Some(minor) = to_minor(&label["service_charge"]).filter(|minor| *minor != 0) {
        rows.push(Expected { name: "Service charge".into(), amount: Some(minor), kind: "service" });
    }
    if let Some(minor) = to_minor(&label["tax"]).filter(|minor| *minor != 0) {
        rows.push(Expected { name: "Tax".into(), amount: Some(minor), kind: "tax" });
    }
    let vat_included = label["vat_included"].as_bool().unwrap_or(false);
    if let Some(minor) = to_minor(&label["vat_amount"]).filter(|minor| *minor != 0 && !vat_included) {
        rows.push(Expected { name: "VAT".into(), amount: Some(minor), kind: "tax" });
    }
    rows
}

fn lcs(left: &[char], right: &[char]) -> usize {
    let mut previous = vec![0; right.len() + 1];
    for left_char in left {
        let mut current = vec![0; right.len() + 1];
        for (index, right_char) in right.iter().enumerate() {
            current[index + 1] =
                if left_char == right_char { previous[index] + 1 } else { previous[index + 1].max(current[index]) };
        }
        previous = current;
    }
    previous[right.len()]
}

fn indel(left: &str, right: &str) -> usize {
    let (left, right): (Vec<char>, Vec<char>) = (left.chars().collect(), right.chars().collect());
    left.len() + right.len() - 2 * lcs(&left, &right)
}

fn norm_distance(distance: usize, total: usize) -> f64 {
    if total == 0 {
        100.0
    } else {
        100.0 - 100.0 * distance as f64 / total as f64
    }
}

fn ratio(left: &str, right: &str) -> f64 {
    norm_distance(indel(left, right), left.chars().count() + right.chars().count())
}

fn token_set_ratio(left: &str, right: &str) -> f64 {
    let left_tokens: BTreeSet<&str> = left.split_whitespace().collect();
    let right_tokens: BTreeSet<&str> = right.split_whitespace().collect();
    if left_tokens.is_empty() || right_tokens.is_empty() {
        return 0.0;
    }
    let common: Vec<&str> = left_tokens.intersection(&right_tokens).copied().collect();
    let only_left: Vec<&str> = left_tokens.difference(&right_tokens).copied().collect();
    let only_right: Vec<&str> = right_tokens.difference(&left_tokens).copied().collect();
    if !common.is_empty() && (only_left.is_empty() || only_right.is_empty()) {
        return 100.0;
    }
    let (left_joined, right_joined) = (only_left.join(" "), only_right.join(" "));
    let (left_len, right_len) = (left_joined.chars().count(), right_joined.chars().count());
    let common_len = common.join(" ").chars().count();
    let gap = usize::from(common_len != 0);
    let common_left = common_len + gap + left_len;
    let common_right = common_len + gap + right_len;
    let result = norm_distance(indel(&left_joined, &right_joined), common_left + common_right);
    if common_len == 0 {
        return result;
    }
    let left_ratio = norm_distance(gap + left_len, common_len + common_left);
    let right_ratio = norm_distance(gap + right_len, common_len + common_right);
    result.max(left_ratio).max(right_ratio)
}

fn partial_one_way(short: &[char], long: &[char]) -> f64 {
    let needle: String = short.iter().collect();
    let len = short.len();
    let mut best: f64 = 0.0;
    let mut windows: Vec<&[char]> = (1..len).map(|end| &long[..end.min(long.len())]).collect();
    windows.extend((0..=long.len().saturating_sub(len)).map(|start| &long[start..(start + len).min(long.len())]));
    windows.extend((long.len().saturating_sub(len) + 1..long.len()).map(|start| &long[start..]));
    for window in windows {
        best = best.max(ratio(&needle, &window.iter().collect::<String>()));
    }
    best
}

fn partial_ratio(left: &str, right: &str) -> f64 {
    let (left, right): (Vec<char>, Vec<char>) = (left.chars().collect(), right.chars().collect());
    if left.is_empty() || right.is_empty() {
        return 0.0;
    }
    if left.len() < right.len() {
        partial_one_way(&left, &right)
    } else if left.len() > right.len() {
        partial_one_way(&right, &left)
    } else {
        partial_one_way(&left, &right).max(partial_one_way(&right, &left))
    }
}

fn name_ok(expected: &str, predicted: &str) -> bool {
    let clean = |text: &str| -> String {
        text.to_uppercase()
            .chars()
            .map(|ch| if ch.is_ascii_uppercase() || ch.is_ascii_digit() || ch == ' ' { ch } else { ' ' })
            .collect()
    };
    let (expected, predicted) = (clean(expected), clean(predicted));
    if expected.trim().is_empty() || predicted.trim().is_empty() {
        return false;
    }
    token_set_ratio(&expected, &predicted) >= 60.0 || partial_ratio(&expected, &predicted) >= 80.0
}

fn kind_name(kind: RowKind) -> &'static str {
    match kind {
        RowKind::Item => "item",
        RowKind::Tax => "tax",
        RowKind::Service => "service",
    }
}

/// (matched, amount-only matched, unjudgeable predictions, judgeable expected rows)
fn match_rows(expected: &[Expected], predicted: &[Predicted]) -> (usize, usize, usize, usize) {
    let known: Vec<&Expected> = expected.iter().filter(|row| row.amount.is_some()).collect();
    let unknown: Vec<&Expected> = expected.iter().filter(|row| row.amount.is_none()).collect();
    let mut free: Vec<usize> = (0..predicted.len()).collect();
    let mut matched = 0;
    for row in &known {
        if let Some(position) = free.iter().position(|index| {
            let candidate = &predicted[*index];
            candidate.amount == row.amount.unwrap_or_default()
                && (row.kind == "total"
                    || (matches!(row.kind, "service" | "tax") && kind_name(candidate.kind) == row.kind)
                    || name_ok(&row.name, &candidate.name))
        }) {
            matched += 1;
            free.remove(position);
        }
    }
    let mut free_amounts: Vec<usize> = (0..predicted.len()).collect();
    let mut amount_only = 0;
    for row in &known {
        if let Some(position) =
            free_amounts.iter().position(|index| predicted[*index].amount == row.amount.unwrap_or_default())
        {
            amount_only += 1;
            free_amounts.remove(position);
        }
    }
    let mut unjudgeable = 0;
    for row in &unknown {
        if let Some(position) = free.iter().position(|index| name_ok(&row.name, &predicted[*index].name)) {
            unjudgeable += 1;
            free.remove(position);
        }
    }
    (matched, amount_only, unjudgeable, known.len())
}

#[derive(Default)]
struct Totals {
    receipts: usize,
    total_ok: usize,
    expected_rows: usize,
    predicted_rows: usize,
    matched: usize,
    amount_only: usize,
    all_rows_ok: usize,
    itemized: usize,
    itemized_ok: usize,
    slips: usize,
    slips_ok: usize,
    service_ok: usize,
    service_printed: usize,
    tax_ok: usize,
    vat_inside: usize,
    vat_inside_ok: usize,
    date_ok: usize,
    date_missing: usize,
    date_wrong: usize,
    quantity_lines: usize,
    quantity_ok: usize,
    stores: usize,
    stores_ok: usize,
    reconciled: usize,
    several: usize,
    flagged_rows: usize,
    flagged_max: usize,
    receipts_with_flagged: usize,
    by_flag: Vec<(RowFlag, usize)>,
    lines: usize,
    accounted: usize,
    /// Rows read in a currency other than the main one (every page here is in pesos).
    foreign_rows: usize,
    expected_only_unchecked: usize,
    ambiguous: usize,
    vat_unsure: usize,
    parse_micros: u128,
}

fn quantity_text(qty: &str) -> String {
    qty.trim_end_matches('0').trim_end_matches('.').to_string()
}

#[allow(clippy::disallowed_methods)]
fn clock() -> std::time::Instant {
    std::time::Instant::now()
}

fn fail(message: &str) -> ! {
    eprintln!("{message}");
    std::process::exit(2);
}

fn main() {
    let base = std::env::var_os("AKON_RECEIPT_EVAL_DIR").map(PathBuf::from);
    let labels_path = std::env::var_os("AKON_RECEIPT_EVAL_LABELS")
        .map(PathBuf::from)
        .or_else(|| base.as_ref().map(|dir| dir.join("labels-corrected.json")));
    let ocr_dir = std::env::var_os("AKON_RECEIPT_EVAL_OCR")
        .map(PathBuf::from)
        .or_else(|| base.as_ref().map(|dir| dir.join("ocr")));
    let (Some(labels_path), Some(ocr_dir)) = (labels_path, ocr_dir) else {
        fail("set AKON_RECEIPT_EVAL_DIR (or AKON_RECEIPT_EVAL_LABELS and AKON_RECEIPT_EVAL_OCR)");
    };
    let today_text = std::env::var("AKON_RECEIPT_EVAL_TODAY").unwrap_or_else(|_| DEFAULT_TODAY.into());
    let today = NaiveDate::parse_from_str(&today_text, "%Y-%m-%d")
        .unwrap_or_else(|_| fail("AKON_RECEIPT_EVAL_TODAY is YYYY-MM-DD"));
    let labels_text = std::fs::read_to_string(&labels_path).unwrap_or_else(|_| fail("cannot read the labels file"));
    let labels: Value = serde_json::from_str(&labels_text).unwrap_or_else(|_| fail("the labels file is not JSON"));
    let options = Options {
        today,
        exponent: 2,
        symbol: "₱".into(),
        currency: "PHP".into(),
        dollar: "USD".into(),
        day_rates: Vec::new(),
    };
    let mut receipts: Vec<&Value> =
        labels["receipts"].as_array().unwrap_or_else(|| fail("the labels have no receipts")).iter().collect();
    receipts.sort_by_key(|receipt| text_of(&receipt["file"]));
    let mut totals = Totals::default();
    for receipt in receipts {
        let file = text_of(&receipt["file"]);
        let stem = file.rsplit_once('.').map_or(file.as_str(), |(stem, _)| stem);
        let Ok(json) = std::fs::read_to_string(ocr_dir.join(format!("{stem}.json"))) else { continue };
        let page = OcrPage::from_json(&json).unwrap_or_else(|| fail("an OCR file is not the PaddleOCR JSON shape"));
        let label = &receipt["label"];
        let started = clock();
        let parsed = parse(&page, &options);
        totals.parse_micros += started.elapsed().as_micros();
        totals.receipts += 1;
        let predicted: Vec<Predicted> = parsed
            .rows
            .iter()
            .filter(|row| row.included)
            .map(|row| Predicted {
                name: row.name.clone(),
                note: row.note.clone(),
                amount: row.amount_minor,
                kind: row.kind,
            })
            .collect();
        let expected = expected_rows(label);
        let (matched, amount_only, unjudgeable, known) = match_rows(&expected, &predicted);
        let every_row: Vec<Predicted> = parsed
            .rows
            .iter()
            .map(|row| Predicted {
                name: row.name.clone(),
                note: row.note.clone(),
                amount: row.amount_minor,
                kind: row.kind,
            })
            .collect();
        let (matched_any, _, _, _) = match_rows(&expected, &every_row);
        totals.expected_only_unchecked += matched_any.saturating_sub(matched);
        totals.expected_rows += known;
        totals.predicted_rows += predicted.len() - unjudgeable;
        totals.matched += matched;
        totals.amount_only += amount_only;
        let all_ok = matched == known && predicted.len() - unjudgeable == known;
        totals.all_rows_ok += usize::from(all_ok);
        let key_total = to_minor(&label["total"]);
        totals.total_ok += usize::from(parsed.reconciliation.total_minor == key_total);
        totals.reconciled += usize::from(parsed.reconciliation.rows_match_total);
        totals.several += usize::from(parsed.problems.contains(&Problem::SeveralReceipts));
        let flagged: Vec<&receipt::parse::Row> = parsed.rows.iter().filter(|row| !row.flags.is_empty()).collect();
        totals.flagged_rows += flagged.len();
        totals.flagged_max = totals.flagged_max.max(flagged.len());
        totals.receipts_with_flagged += usize::from(!flagged.is_empty());
        for row in &flagged {
            for flag in &row.flags {
                match totals.by_flag.iter_mut().find(|(known, _)| known == flag) {
                    Some((_, count)) => *count += 1,
                    None => totals.by_flag.push((*flag, 1)),
                }
            }
        }
        totals.lines += parsed.lines.len();
        totals.accounted += usize::from(money_tokens(&page, 2).len() == parsed.rows.len() + parsed.lines.len());
        totals.foreign_rows += parsed.rows.iter().filter(|row| row.currency.code != options.currency).count();
        totals.ambiguous += usize::from(parsed.problems.contains(&Problem::AmbiguousSigns));
        totals.vat_unsure += usize::from(parsed.vat == VatStatus::Unsure);
        let service = to_minor(&label["service_charge"]).filter(|minor| *minor != 0);
        totals.service_printed += usize::from(service.is_some());
        totals.service_ok += usize::from(parsed.service_minor == service);
        let tax = to_minor(&label["tax"]).filter(|minor| *minor != 0);
        totals.tax_ok += usize::from(parsed.tax_minor == tax);
        if label["vat_included"].as_bool().unwrap_or(false) {
            totals.vat_inside += 1;
            let has_vat_row = predicted.iter().any(|row| {
                row.kind == RowKind::Tax
                    || row.name.to_uppercase().split(|ch: char| !ch.is_alphanumeric()).any(|word| word == "VAT")
            });
            totals.vat_inside_ok += usize::from(!has_vat_row);
        }
        let date = parsed.date.map(|date| date.format("%Y-%m-%d").to_string());
        let key_date = label["date"].as_str().map(String::from);
        match (&date, &key_date) {
            (found, wanted) if found == wanted => totals.date_ok += 1,
            (None, _) => totals.date_missing += 1,
            _ => totals.date_wrong += 1,
        }
        let items = label["items"].as_array().cloned().unwrap_or_default();
        if items.is_empty() {
            totals.slips += 1;
            totals.slips_ok += usize::from(predicted.len() == 1 && Some(predicted[0].amount) == key_total);
        } else {
            totals.itemized += 1;
            totals.itemized_ok += usize::from(all_ok);
        }
        for item in &items {
            let Some(qty) = item["qty"].as_str() else { continue };
            let Some(amount) = to_minor(&item["amount"]) else { continue };
            if matches!(to_minor(&item["qty"]), None | Some(100)) {
                continue;
            }
            totals.quantity_lines += 1;
            let wanted = quantity_text(qty);
            totals.quantity_ok += usize::from(
                predicted.iter().any(|row| row.amount == amount && row.note.contains(&wanted) && row.note != row.name),
            );
        }
        let store = text_of(&label["store"]);
        if !store.trim().is_empty() {
            totals.stores += 1;
            totals.stores_ok += usize::from(parsed.store_name.as_deref().is_some_and(|found| name_ok(&store, found)));
        }
    }
    let ratio_of = |part: usize, whole: usize| part as f64 / whole.max(1) as f64;
    let count = totals.receipts;
    println!("| metric | parser (Rust) |");
    println!("|---|---|");
    println!("| receipts scored | {count} |");
    println!("| total correct | {}/{count} |", totals.total_ok);
    println!(
        "| row precision | {:.2} ({}/{}) |",
        ratio_of(totals.matched, totals.predicted_rows),
        totals.matched,
        totals.predicted_rows
    );
    println!(
        "| row recall | {:.2} ({}/{}) |",
        ratio_of(totals.matched, totals.expected_rows),
        totals.matched,
        totals.expected_rows
    );
    println!("| row recall, amount only | {:.2} |", ratio_of(totals.amount_only, totals.expected_rows));
    println!("| all rows right (no edits) | {}/{count} |", totals.all_rows_ok);
    println!("| … itemized receipts | {}/{} |", totals.itemized_ok, totals.itemized);
    println!("| … slips: one row, right total | {}/{} |", totals.slips_ok, totals.slips);
    println!("| service charge right | {}/{count} (printed on {}) |", totals.service_ok, totals.service_printed);
    println!("| tax right | {}/{count} |", totals.tax_ok);
    println!("| VAT inside prices: no VAT row | {}/{} |", totals.vat_inside_ok, totals.vat_inside);
    println!(
        "| date correct | {}/{count} (missing {}, wrong {}) |",
        totals.date_ok, totals.date_missing, totals.date_wrong
    );
    println!("| quantity in the note | {}/{} |", totals.quantity_ok, totals.quantity_lines);
    println!("| store name found (fuzzy) | {}/{} |", totals.stores_ok, totals.stores);
    println!("| rows match the printed total | {}/{count} |", totals.reconciled);
    println!("| flagged as several receipts | {}/{count} |", totals.several);
    println!("| VAT unsure (row included) | {}/{count} |", totals.vat_unsure);
    println!("| flagged ambiguous signs | {}/{count} |", totals.ambiguous);
    println!(
        "| unchecked flagged rows | {} in all, {:.1} per receipt, at most {} ({}/{count} receipts have any) |",
        totals.flagged_rows,
        ratio_of(totals.flagged_rows, count),
        totals.flagged_max,
        totals.receipts_with_flagged
    );
    let mut by_flag = totals.by_flag.clone();
    by_flag.sort_by_key(|(_, count)| std::cmp::Reverse(*count));
    println!(
        "| … by flag | {} |",
        by_flag.iter().map(|(flag, count)| format!("{flag:?} {count}")).collect::<Vec<_>>().join(", ")
    );
    println!("| expected rows found only among the unchecked | {} |", totals.expected_only_unchecked);
    println!(
        "| recognized lines (not used) | {} in all, {:.1} per receipt |",
        totals.lines,
        ratio_of(totals.lines, count)
    );
    println!("| every amount accounted for (decision 33) | {}/{count} |", totals.accounted);
    println!("| rows read in another currency (decision 53) | {} |", totals.foreign_rows);
    println!("| parse time, mean | {} µs |", totals.parse_micros / count.max(1) as u128);
}
