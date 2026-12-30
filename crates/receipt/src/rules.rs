//! The text rules of the M0 prototype (`parser_a.py`), one function each: numeric-context repair,
//! VAT flags, the item-count guard, header noise, quantity-only labels and the quantity detail.

use std::sync::LazyLock;

use crate::pattern::{
    alt, any, ascii_letter, cap, chars, ci, digit, lazy_star, lit, one, opt, plus, rep, seq, slice, space, star, word,
    Pat,
};

fn amount_body_char(ch: char) -> bool {
    ch.is_ascii_digit() || "OoDQClI|!SBZG,".contains(ch)
}

fn cents_char(ch: char) -> bool {
    ch.is_ascii_digit() || "OoDQC".contains(ch)
}

fn flag_char(ch: char) -> bool {
    ch.is_ascii_alphabetic() || ch == '4'
}

fn decimal_point(ch: char) -> bool {
    ch == '.' || ch == ','
}

/// A trailing `CR` is a credit mark, not a VAT flag: it stays for the parser to read.
const CREDIT_MARK: &str = "CR";
const PREFIX: usize = 0;
const BODY: usize = 1;
const FLAG: usize = 2;

/// `(P|₱|PHP)?\s?([\dOoDQClI|!SBZG,]*\d[\dOoDQClI|!SBZG,]*[.,][\dOoDQC]{2})\s?([A-Za-z4]{0,2})`
static REPAIRABLE: LazyLock<Pat> = LazyLock::new(|| {
    seq([
        opt(cap(PREFIX, alt([lit("P"), lit("₱"), lit("PHP")]))),
        opt(one(space)),
        cap(
            BODY,
            seq([
                star(one(amount_body_char)),
                one(digit),
                star(one(amount_body_char)),
                one(decimal_point),
                rep(one(cents_char), 2, 2),
            ]),
        ),
        opt(one(space)),
        cap(FLAG, rep(one(flag_char), 0, 2)),
    ])
});

static REPAIRED: LazyLock<Pat> = LazyLock::new(|| {
    seq([plus(one(|ch| ch.is_ascii_digit() || ch == ',')), one(decimal_point), rep(one(digit), 2, 2)])
});

fn digit_for(ch: char) -> char {
    match ch {
        'O' | 'o' | 'D' | 'Q' | 'C' => '0',
        'l' | 'I' | '|' | '!' => '1',
        'S' => '5',
        'B' => '8',
        'Z' => '2',
        'G' => '6',
        other => other,
    }
}

/// Numeric-context repair of a segment that is otherwise one amount (research-ocr.md §5.4): OCR
/// letters read for digits (`1O5.OO` → `105.00`) and a trailing VAT flag read as a letter or a 4.
/// Returns the text and whether it changed.
pub(crate) fn repair_segment(text: &str) -> (String, bool) {
    let trimmed = chars(text.trim());
    let Some(found) = REPAIRABLE.whole(&trimmed) else { return (text.to_string(), false) };
    let body = found.text(&trimmed, BODY).unwrap_or_default();
    let fixed: String = body.chars().map(digit_for).collect();
    if REPAIRED.whole(&chars(&fixed)).is_none() {
        return (text.to_string(), false);
    }
    let flag = found.text(&trimmed, FLAG).unwrap_or_default();
    let prefix = found.text(&trimmed, PREFIX).unwrap_or_default();
    if flag.eq_ignore_ascii_case(CREDIT_MARK) {
        return (format!("{prefix}{fixed} {flag}"), fixed != body);
    }
    let changed = fixed != body || !flag.is_empty();
    (format!("{prefix}{fixed}"), changed)
}

/// `(\d)\s?(V|VE|VX|U|E|Z|T|X|e)\b`: a VAT class letter stuck to an amount.
static VAT_FLAG: LazyLock<Pat> = LazyLock::new(|| {
    seq([
        cap(0, one(digit)),
        opt(one(space)),
        alt([lit("V"), lit("VE"), lit("VX"), lit("U"), lit("E"), lit("Z"), lit("T"), lit("X"), lit("e")]),
        Pat::Boundary,
    ])
});

/// Drops VAT class letters after digits (`191.00V` → `191.00`).
pub(crate) fn strip_vat_flags(text: &str) -> String {
    let text = chars(text);
    let mut out = String::with_capacity(text.len());
    let mut from = 0;
    for found in VAT_FLAG.all(&text) {
        out.push_str(&slice(&text, from, found.start));
        out.push_str(&found.text(&text, 0).unwrap_or_default());
        from = found.end;
    }
    out.push_str(&slice(&text, from, text.len()));
    out
}

/// `\d+(\.\d+)?\s*ITEM\(?S?\)?|TOTAL\s*(NO|QTY|ITEMS)|NO\.?\s*OF\s*ITEMS|ITEMS\s*PURCHASED`: the item
/// count ("4.0 Item(s)", "TOTAL NO OF ITEMS") is never the total.
static NOT_TOTAL: LazyLock<Pat> = LazyLock::new(|| {
    alt([
        seq([plus(one(digit)), opt(seq([lit("."), plus(one(digit))])), star(one(space)), ci("ITEM")]),
        seq([ci("TOTAL"), star(one(space)), alt([ci("NO"), ci("QTY"), ci("ITEMS")])]),
        seq([ci("NO"), opt(lit(".")), star(one(space)), ci("OF"), star(one(space)), ci("ITEMS")]),
        seq([ci("ITEMS"), star(one(space)), ci("PURCHASED")]),
    ])
});

pub(crate) fn is_item_count(text: &str) -> bool {
    NOT_TOTAL.found_in(&chars(text))
}

/// A header word's usual marker: `:`, `#`, `.`, `NO` or `ID` right after it ("TERMINAL ID",
/// "BATCH NO", "DATE:"). Without it the word may be part of a name ("NAIA TERMINAL 3 PARKING",
/// "DATE NIGHT RESTO", "BATCH COFFEE").
fn marked(word: &'static str) -> Pat {
    seq([
        ci(word),
        star(one(space)),
        alt([one(|ch| ":#.".contains(ch)), seq([ci("NO"), Pat::Boundary]), seq([ci("ID"), Pat::Boundary])]),
    ])
}

/// Header and terminal lines that carry numbers but are never items (TIN, MIN, dates, batch...).
static HEADER_NOISE: LazyLock<Pat> = LazyLock::new(|| {
    seq([
        Pat::Boundary,
        Pat::Alt(vec![
            seq([ci("TIN"), star(one(space)), one(|ch| ":#.".contains(ch))]),
            ci("VAT REG"),
            seq([ci("MIN"), star(one(space)), one(|ch| ":#".contains(ch))]),
            seq([ci("S"), opt(lit("/")), ci("N"), star(one(space)), one(|ch| ":#".contains(ch))]),
            marked("PTU"),
            marked("ACCRED"),
            marked("PERMIT"),
            marked("DATE"),
            marked("TIME"),
            marked("TRANSACTION"),
            marked("TERMINAL"),
            marked("CASHIER"),
            ci("INVOICE NO"),
            ci("OR NO"),
            seq([ci("SI"), opt(lit(" ")), ci("NO")]),
            marked("ISSUED"),
            marked("VALID"),
            marked("BATCH"),
            marked("TRACE"),
            seq([ci("REF"), star(one(space)), alt([ci("NO"), lit("#")])]),
            marked("APPR"),
            marked("APPROVAL"),
            marked("MERCHANT"),
            ci("CARD NO"),
            marked("EXPIRY"),
        ]),
    ])
});

pub(crate) fn is_header_noise(text: &str) -> bool {
    HEADER_NOISE.found_in(&chars(text))
}

/// `\d{1,4}[/.-]\d{1,2}[/.-]\d{2,4}.*\d{1,2}:\d{2}`: a date and a time on one line.
static DATE_AND_TIME: LazyLock<Pat> = LazyLock::new(|| {
    let separator = || one(|ch| "/.-".contains(ch));
    seq([
        rep(one(digit), 1, 4),
        separator(),
        rep(one(digit), 1, 2),
        separator(),
        rep(one(digit), 2, 4),
        star(one(any)),
        rep(one(digit), 1, 2),
        lit(":"),
        rep(one(digit), 2, 2),
    ])
});

pub(crate) fn looks_like_date_and_time(text: &str) -> bool {
    DATE_AND_TIME.found_in(&chars(text))
}

static LETTERS_2: LazyLock<Pat> = LazyLock::new(|| rep(one(ascii_letter), 2, 2));
static LETTERS_3: LazyLock<Pat> = LazyLock::new(|| rep(one(ascii_letter), 3, 3));

/// Whether `text` has a run of at least two ASCII letters.
pub(crate) fn has_word(text: &str) -> bool {
    LETTERS_2.found_in(&chars(text))
}

/// Whether `text` has a run of at least three ASCII letters.
pub(crate) fn has_long_word(text: &str) -> bool {
    LETTERS_3.found_in(&chars(text))
}

/// `^\s*\d+(\.\d+)?\s+`: the leading quantity token of a label.
static LEADING_NUMBER: LazyLock<Pat> = LazyLock::new(|| {
    seq([star(one(space)), plus(one(digit)), opt(seq([lit("."), plus(one(digit))])), plus(one(space))])
});

/// The label without its leading quantity token ("2 CHKN ADOBO" → "CHKN ADOBO").
pub(crate) fn without_leading_number(label: &str) -> String {
    let text = chars(label);
    match LEADING_NUMBER.at_start(&text, 0) {
        Some(found) => slice(&text, found.end, text.len()),
        None => label.to_string(),
    }
}

const UNIT_WORDS: &[&str] = &["PC", "PCS", "FC", "EA", "X", "KG", "G", "ML", "L", "PK", "PACK", "BOX"];

fn quantity_mark(ch: char) -> bool {
    "*@x×米X".contains(ch)
}

/// Whether a label is only a quantity ("2 PC @", "x3"): nothing of two letters is left once unit
/// words and quantity marks are removed.
pub(crate) fn is_quantity_only(label: &str) -> bool {
    let mut rest = String::with_capacity(label.len());
    let mut run = String::new();
    let flush = |run: &mut String, rest: &mut String| {
        if UNIT_WORDS.iter().any(|unit| unit.eq_ignore_ascii_case(run)) {
            rest.push(' ');
        } else {
            rest.extend(run.chars().map(|ch| if quantity_mark(ch) { ' ' } else { ch }));
        }
        run.clear();
    };
    for ch in label.chars() {
        if word(ch) {
            run.push(ch);
        } else {
            flush(&mut run, &mut rest);
            rest.push(if quantity_mark(ch) { ' ' } else { ch });
        }
    }
    flush(&mut run, &mut rest);
    !has_word(&rest)
}

const DETAIL_QTY: usize = 0;
const DETAIL_UNIT: usize = 1;

/// `\s*(\d+(?:\.\d+)?)(?:PC|PCS|FC|X|x|\*|@|\s)+.*?(\d+[.,]\d{2})` at the start: a quantity
/// detail row ("2 PC @ 95.50").
static DETAIL: LazyLock<Pat> = LazyLock::new(|| {
    seq([
        star(one(space)),
        cap(DETAIL_QTY, seq([plus(one(digit)), opt(seq([lit("."), plus(one(digit))]))])),
        plus(alt([lit("PC"), lit("PCS"), lit("FC"), lit("X"), lit("x"), lit("*"), lit("@"), one(space)])),
        lazy_star(one(any)),
        cap(DETAIL_UNIT, seq([plus(one(digit)), one(decimal_point), rep(one(digit), 2, 2)])),
    ])
});

/// The quantity and unit price texts of a detail row, as printed.
pub(crate) fn quantity_detail(text: &str) -> Option<(String, String)> {
    let text = chars(text);
    let found = DETAIL.at_start(&text, 0)?;
    Some((found.text(&text, DETAIL_QTY)?, found.text(&text, DETAIL_UNIT)?))
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn repairs_letters_read_for_digits_inside_an_amount() {
        assert_eq!(repair_segment("1O5.OO"), ("105.00".into(), true));
        assert_eq!(repair_segment(" P1,2S0.00 "), ("P1,250.00".into(), true));
        assert_eq!(repair_segment("191.00V"), ("191.00".into(), true));
        assert_eq!(repair_segment("95.504"), ("95.50".into(), true));
        assert_eq!(repair_segment("5,000.00 CR"), ("5,000.00 CR".into(), false));
        assert_eq!(repair_segment("5,OOO.00CR"), ("5,000.00 CR".into(), true));
        assert_eq!(repair_segment("120.00"), ("120.00".into(), false));
        assert_eq!(repair_segment("CHICKEN"), ("CHICKEN".into(), false));
        assert_eq!(repair_segment("SOLD 5.00"), ("SOLD 5.00".into(), false));
    }

    #[test]
    fn strips_vat_class_letters_after_digits() {
        assert_eq!(strip_vat_flags("191.00 V"), "191.00");
        assert_eq!(strip_vat_flags("55.00VE x"), "55.00 x");
        assert_eq!(strip_vat_flags("12 Eggs"), "12 Eggs");
    }

    #[test]
    fn item_counts_and_header_lines_are_recognized() {
        assert!(is_item_count("4.0 Item(s)"));
        assert!(is_item_count("TOTAL NO OF ITEMS 3"));
        assert!(is_item_count("No. of Items: 3"));
        assert!(!is_item_count("TOTAL 250.00"));
        assert!(is_header_noise("VAT REG TIN: 000-111-222-000"));
        assert!(is_header_noise("Date: 12/28/2026"));
        assert!(!is_header_noise("UPDATE"));
        assert!(is_header_noise("TERMINAL ID: 77881122"));
        assert!(is_header_noise("BATCH NO: 000123"));
        assert!(!is_header_noise("Dec 28 NAIA TERMINAL 3 PARKING"));
        assert!(!is_header_noise("DATE NIGHT RESTO"));
        assert!(!is_header_noise("BATCH COFFEE"));
        assert!(!is_header_noise("DATES 250G"));
        assert!(!is_header_noise("OVERTIME PAY"));
        assert!(looks_like_date_and_time("12/28/2026 7:45 PM"));
        assert!(!looks_like_date_and_time("12/28/2026"));
    }

    #[test]
    fn quantity_labels_and_details_are_recognized() {
        assert!(is_quantity_only("2 PC @"));
        assert!(is_quantity_only("@"));
        assert!(is_quantity_only("x3"));
        assert!(!is_quantity_only("PACK OF RICE"));
        assert_eq!(without_leading_number("2 CHKN ADOBO"), "CHKN ADOBO");
        assert_eq!(without_leading_number("7UP"), "7UP");
        assert_eq!(quantity_detail("2 PC @ 95.50"), Some(("2".into(), "95.50".into())));
        assert_eq!(quantity_detail("0.534 KG @ 289.00/KG"), Some(("0.534".into(), "289.00".into())));
        assert_eq!(quantity_detail("CHKN 95.50"), None);
    }
}
