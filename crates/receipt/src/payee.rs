//! The payee of a confirmation (decision 39): the person, account name, merchant or biller the
//! money went to, as printed. Generic for any app: label words and the shape of the lines, no
//! brand lists.
//!
//! - **Labeled:** a row whose first segment is a payee label (`To`, `Transfer to`, `Account
//!   name`, `Merchant`, `Biller`, `Paid to`, `Purchased from`…) gives the rest of its row, or the
//!   name rows below it (up to the next label, amount, account or date). A one-word line followed
//!   by a longer name is the bank or wallet above the name (`GoTyme`, then `JUAN D. (QR Code)`).
//! - **Unlabeled:** on a page with no payee and no sender label, the name rows right above a
//!   masked account number (`XXXXXXX1234`), up to the status line; two words at least.
//!
//! Never a payee: a line with four digits in a row (an account, a phone, a reference, a date), a
//! masked account, a line with a bank or wallet word or a `/` (`East West Bank`, `G-Xchange /
//! GCash`), a label line. A trailing chevron (`>`), a `(QR Code)` mark and trailing numbers
//! (`KAPE CORNER 7408`) are left out.

use crate::confirm::{class_of, is_reference, is_status_word, words, Class};
use crate::note::collapse;
use crate::parse::{Info, LABEL_TRIM};
use crate::rows::Row as VisualRow;

/// A payee label alone in its segment, letters and digits only, uppercase.
const PAYEE_LABELS: &[&str] = &[
    "TO",
    "TRANSFERTO",
    "SENDTO",
    "SENTTO",
    "PAYTO",
    "PAIDTO",
    "PAYMENTTO",
    "RECIPIENT",
    "RECIPIENTNAME",
    "ACCOUNTNAME",
    "PAYEE",
    "PAYEENAME",
    "BENEFICIARY",
    "RECEIVER",
    "MERCHANT",
    "MERCHANTNAME",
    "BILLER",
    "BILLERNAME",
    "PURCHASEDFROM",
];
/// Labels that may begin a segment with the payee after them ("Send to JUAN DELA CRUZ").
const PREFIX_WORDS: usize = 2;
const PREFIX_LABELS: &[[&str; PREFIX_WORDS]] =
    &[["TRANSFER", "TO"], ["SEND", "TO"], ["SENT", "TO"], ["PAY", "TO"], ["PAID", "TO"], ["PAYMENT", "TO"]];
/// The sender's block: never the payee, and the unlabeled rule stays off on such a page.
const SENDER_LABELS: &[&str] = &["FROM", "TRANSFERFROM", "SENDER", "SOURCE", "SOURCEACCOUNT"];
/// Words of a bank, wallet or company that holds the account, not the person.
const INSTITUTION_WORDS: &[&str] = &["BANK", "BANCO", "BANKING", "CORPORATION", "CORP", "WALLET", "COOPERATIVE"];
/// First words of the other fields of a confirmation: the payee's lines end there.
const FIELD_WORDS: &[&str] = &[
    "FROM", "DATE", "TIME", "NOTE", "NOTES", "PURPOSE", "ACCOUNT", "ACCT", "MOBILE", "STATUS", "METHOD", "CHANNEL",
    "SHARE", "DONE", "PRODUCT", "MESSAGE",
];
const MASK_CHARS: &[char] = &['X', 'x', '*', '•', '●'];
const CHEVRONS: &[char] = &['>', '›', '»'];
const QR_MARK: &str = "QR";
const MIN_LETTERS: usize = 2;
const MIN_MASK_CHARS: usize = 4;
/// Four digits in a row: an account, a phone, a reference or a date, never a name.
const MAX_DIGIT_RUN: usize = 3;
/// A labeled payee is looked for in this many rows below its label.
const MAX_FOLLOWING_ROWS: usize = 4;
/// An unlabeled payee spans at most this many rows above the masked account.
const MAX_BLOCK_ROWS: usize = 3;
/// An unlabeled payee has at least this many words (a lone word may be the wallet's name).
const MIN_BLOCK_WORDS: usize = 2;

/// What one line is to the payee rules.
#[derive(Debug, Clone, PartialEq, Eq)]
enum Line {
    Name(String),
    Institution,
    /// A label, an amount, an account or a date: the payee's lines end.
    Stop,
    /// No letters to speak of (a close button "X", a lone digit).
    Skip,
}

fn letters(text: &str) -> usize {
    text.chars().filter(|ch| ch.is_alphabetic()).count()
}

fn digit_run(text: &str) -> usize {
    let mut longest = 0_usize;
    let mut current = 0_usize;
    for ch in text.chars() {
        current = if ch.is_ascii_digit() { current.saturating_add(1) } else { 0 };
        longest = longest.max(current);
    }
    longest
}

/// A masked account: only mask characters and digits, with several mask characters.
fn masked(text: &str) -> bool {
    let compact: String = text.chars().filter(|ch| !ch.is_whitespace() && *ch != '-').collect();
    let masks = compact.chars().filter(|ch| MASK_CHARS.contains(ch)).count();
    !compact.is_empty()
        && masks >= MIN_MASK_CHARS
        && compact.chars().all(|ch| MASK_CHARS.contains(&ch) || ch.is_ascii_digit() || ch == '.')
}

fn joined(text: &str) -> String {
    words(text).concat()
}

fn is_payee_label(text: &str) -> bool {
    PAYEE_LABELS.contains(&joined(text).as_str())
}

fn is_sender_label(text: &str) -> bool {
    SENDER_LABELS.contains(&joined(text).as_str())
}

/// The printed name without a trailing chevron, `(QR Code)` mark or numbers.
fn tidy(text: &str) -> String {
    let mut name = collapse(text);
    loop {
        let before = name.clone();
        name = name.trim_end_matches(CHEVRONS).trim_matches(LABEL_TRIM).to_string();
        if let Some((head, mark)) = name.rsplit_once('(') {
            if mark.to_uppercase().contains(QR_MARK) {
                name = head.trim_end().to_string();
            }
        }
        if let Some((head, last)) = name.rsplit_once(' ') {
            if last.chars().all(|ch| ch.is_ascii_digit()) {
                name = head.trim_end().to_string();
            }
        }
        if name == before {
            return name;
        }
    }
}

fn is_field(text: &str) -> bool {
    let found = words(text);
    class_of(text) != Class::Other
        || is_reference(&found)
        || found.first().is_some_and(|first| FIELD_WORDS.contains(&first.as_str()))
        || is_payee_label(text)
        || is_sender_label(text)
}

fn line(text: &str, has_amount: bool) -> Line {
    let text = collapse(text);
    if has_amount || masked(&text) || is_field(&text) {
        return Line::Stop;
    }
    let name = tidy(&text);
    if digit_run(&name) > MAX_DIGIT_RUN {
        return Line::Stop;
    }
    let found = words(&text);
    if text.contains('/') || found.iter().any(|word| INSTITUTION_WORDS.contains(&word.as_str())) {
        return Line::Institution;
    }
    if letters(&name) < MIN_LETTERS {
        return Line::Skip;
    }
    Line::Name(name)
}

fn word_count(text: &str) -> usize {
    text.split_whitespace().count()
}

/// The first name, or a longer one after a lone word (the wallet's name above the person's).
fn choose(names: &[String]) -> Option<String> {
    let first = names.first()?;
    if word_count(first) == 1 {
        if let Some(longer) = names.iter().skip(1).find(|name| word_count(name) > 1) {
            return Some(longer.clone());
        }
    }
    Some(first.clone())
}

/// Row texts with a line that ends in `-` or `/` joined to the next ("GCash/G-" + "Xchange").
fn texts(rows: &[VisualRow], infos: &[Info]) -> Vec<(String, bool, Vec<String>)> {
    let mut out: Vec<(String, bool, Vec<String>)> = Vec::new();
    let mut carry: Option<String> = None;
    for (row, info) in rows.iter().zip(infos) {
        let segs: Vec<String> = row.segs.iter().map(|seg| collapse(&seg.text)).collect();
        let text = collapse(&row.text());
        let text = match carry.take() {
            Some(head) => format!("{head}{text}"),
            None => text,
        };
        if text.ends_with(['-', '/']) && info.amounts.is_empty() {
            carry = Some(text);
            continue;
        }
        out.push((text, !info.amounts.is_empty(), segs));
    }
    if let Some(head) = carry {
        out.push((head, false, Vec::new()));
    }
    out
}

/// The value after a payee label in its own segment or after a prefix label in the same one.
fn same_row(segs: &[String]) -> Option<(bool, String)> {
    let first = segs.first()?;
    if is_payee_label(first) {
        return Some((true, segs.get(1..).unwrap_or_default().join(" ")));
    }
    let tokens: Vec<&str> = first.split_whitespace().collect();
    let head: Vec<String> = tokens.iter().take(PREFIX_WORDS).map(|token| joined(token)).collect();
    let prefixed = PREFIX_LABELS.iter().any(|label| head.iter().map(String::as_str).eq(label.iter().copied()));
    if prefixed && tokens.len() > PREFIX_WORDS {
        let mut rest: Vec<String> = tokens.iter().skip(PREFIX_WORDS).map(|token| (*token).to_string()).collect();
        rest.extend(segs.iter().skip(1).cloned());
        return Some((true, rest.join(" ")));
    }
    None
}

/// The payee after one label row: on its row, or in the name rows below it.
fn after_label(lines: &[(String, bool, Vec<String>)], start: usize) -> Option<String> {
    let (_, _, segs) = lines.get(start)?;
    let (_, value) = same_row(segs)?;
    match line(&value, false) {
        Line::Name(name) => return Some(name),
        Line::Stop if !value.trim().is_empty() => return None,
        _ => {}
    }
    let mut names = Vec::new();
    for (text, amount, _) in lines.iter().skip(start.saturating_add(1)).take(MAX_FOLLOWING_ROWS) {
        match line(text, *amount) {
            Line::Name(name) => names.push(name),
            Line::Stop if names.is_empty() && *amount => continue,
            Line::Stop => break,
            Line::Institution | Line::Skip => continue,
        }
    }
    choose(&names)
}

/// The first payee any label row gives; `None` when the page has no payee label at all.
fn labeled(lines: &[(String, bool, Vec<String>)]) -> Option<Option<String>> {
    let starts: Vec<usize> = lines
        .iter()
        .enumerate()
        .filter(|(_, (_, amount, segs))| !amount && same_row(segs).is_some())
        .map(|(index, _)| index)
        .collect();
    if starts.is_empty() {
        return None;
    }
    Some(starts.into_iter().find_map(|start| after_label(lines, start)))
}

fn is_status(text: &str) -> bool {
    words(text).iter().any(|word| is_status_word(word))
}

fn unlabeled(lines: &[(String, bool, Vec<String>)]) -> Option<String> {
    if lines.iter().any(|(text, _, segs)| is_sender_label(text) || segs.first().is_some_and(|seg| is_sender_label(seg)))
    {
        return None;
    }
    let account = lines.iter().position(|(text, amount, _)| !amount && masked(text))?;
    let mut block = Vec::new();
    for (text, amount, _) in lines.get(..account)?.iter().rev().take(MAX_BLOCK_ROWS) {
        if is_status(text) {
            break;
        }
        match line(text, *amount) {
            Line::Name(name) => block.push(name),
            _ => break,
        }
    }
    block.reverse();
    if block.len() > 1 && block.first().is_some_and(|first| word_count(first) == 1) {
        block.remove(0);
    }
    let name = block.join(" ");
    (word_count(&name) >= MIN_BLOCK_WORDS).then_some(name)
}

/// The payee printed on a confirmation's content rows (below the status bar), if any.
pub(crate) fn find(rows: &[VisualRow], infos: &[Info]) -> Option<String> {
    let lines = texts(rows, infos);
    match labeled(&lines) {
        Some(found) => found,
        None => unlabeled(&lines),
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn names_lose_marks_chevrons_and_trailing_numbers() {
        assert_eq!(tidy("JUAN D. (QR Code)"), "JUAN D.");
        assert_eq!(tidy("MARIA SANTOS >"), "MARIA SANTOS");
        assert_eq!(tidy("KAPE CORNER 7408"), "KAPE CORNER");
        assert_eq!(tidy("J** D***"), "J** D***");
    }

    #[test]
    fn accounts_banks_and_labels_are_never_names() {
        assert_eq!(line("XXXXXXX2302", false), Line::Stop);
        assert_eq!(line("Acct. No.: 101157787633", false), Line::Stop);
        assert_eq!(line("East West Bank", false), Line::Institution);
        assert_eq!(line("G-Xchange / GCash", false), Line::Institution);
        assert_eq!(line("Transfer Amount", false), Line::Stop);
        assert_eq!(line("Reference No.", false), Line::Stop);
        assert_eq!(line("X", false), Line::Skip);
        assert_eq!(line("ANA REYES", false), Line::Name("ANA REYES".into()));
    }

    #[test]
    fn a_lone_word_before_a_longer_name_is_the_wallet() {
        assert_eq!(choose(&["GoTyme".into(), "JUAN DELA CRUZ".into()]), Some("JUAN DELA CRUZ".into()));
        assert_eq!(choose(&["ANA".into()]), Some("ANA".into()));
        assert_eq!(choose(&["ANA REYES".into(), "PNB".into()]), Some("ANA REYES".into()));
    }
}
