//! The Philippine receipt keyword table (research-ocr.md §5.3, the M0 prototype's list): which
//! printed labels are summary lines, and which of them is the total.

/// What a summary label means. Anything else is an item (or noise).
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub(crate) enum Role {
    NotTotal,
    Subtotal,
    Vat,
    Service,
    Tax,
    Discount,
    /// A balance, limit or minimum due on a statement: never an expense, never the total.
    Balance,
    Tender,
    Fees,
    Total,
}

/// The table, in matching order: the first role with a keyword that the label equals or starts
/// with wins (after uppercasing and dropping everything but letters and digits).
const KEYWORDS: &[(Role, &[&str])] = &[
    (
        Role::NotTotal,
        &[
            "TOTALNOOFITEMS",
            "TOTALITEMS",
            "TOTALQTY",
            "NOOFITEMS",
            "ITEMSPURCHASED",
            "ITEMCOUNT",
            "TOTALSAVINGS",
            "TOTALVAT",
            "NOOFITEM",
        ],
    ),
    (Role::Subtotal, &["SUBTOTAL", "SUBTOTALS", "SUBTL", "GROSSSALES"]),
    (
        Role::Vat,
        &[
            "VATABLESALES",
            "VATABLESALE",
            "VATABLE",
            "VATSALES",
            "VATAMOUNT",
            "VATAMT",
            "VATEXEMPTSALES",
            "VATEXEMPT",
            "ZERORATEDSALES",
            "ZERORATED",
            "NONTAXABLESALES",
            "VAT12",
            "12VAT",
            "12VATSALES",
            "LESSVAT",
            "VAT",
        ],
    ),
    (Role::Service, &["SERVICECHARGE", "SCHARGE", "SVCCHG", "SERVICECHG", "SVCCHARGE"]),
    (Role::Tax, &["SALESTAX", "LOCALTAX", "TAX"]),
    (Role::Discount, &["DISCOUNT", "DISC", "YOUSAVED", "PROMO", "VOUCHER", "LESS"]),
    (Role::Total, &["BALANCEDUE", "TOTALBALANCEDUE"]),
    (
        Role::Balance,
        &[
            "CREDITLIMIT",
            "TRANSFERLIMIT",
            "DAILYLIMIT",
            "DAILYTRANSFERLIMIT",
            "MONTHLYLIMIT",
            "REMAININGLIMIT",
            "AVAILABLELIMIT",
            "AVAILABLECREDIT",
            "MINIMUMAMOUNTDUE",
            "MINIMUMDUE",
            "MINAMOUNTDUE",
            "MINIMUMPAYMENT",
            "STATEMENTBALANCE",
            "PREVIOUSBALANCE",
            "OUTSTANDINGBALANCE",
            "ENDINGBALANCE",
            "RUNNINGBALANCE",
            "NEWBALANCE",
            "BALANCE",
        ],
    ),
    (
        Role::Tender,
        &[
            "CHANGEDUE",
            "CHANGEAMOUNT",
            "CHANGE",
            "CHNGE",
            "CASH",
            "CREDITCARD",
            "CREDIT",
            "CARDAMT",
            "QRPH",
            "GCASH",
            "MAYA",
            "PAYMENTRECEIVED",
            "PAYMENT",
            "PAIDAMOUNT",
            "AMOUNTTENDERED",
            "TENDERED",
            "DEBIT",
            "AMOUNT",
        ],
    ),
    (
        Role::Fees,
        &["FEESAMOUNT", "FEESAMOUN", "ROUNDING", "AVAILABLEBALANCE", "EARNEDPOINTS", "CURRENTBALANCE", "POINTS"],
    ),
    (
        Role::Total,
        &[
            "TOTALAMOUNTDUE",
            "AMOUNTDUE",
            "AMTDUE",
            "TOTALDUE",
            "AMOUNTPAYABLE",
            "BILLTOTAL",
            "INVOICETOTAL",
            "TOTALAMOUNT",
            "NETAMOUNT",
            "SALEAMOUNT",
            "TOTALSALES",
            "TOTAL",
            "SALES",
            "BALANCEDUE",
        ],
    ),
];

/// Which total label wins when several are printed: earlier is stronger.
pub(crate) const TOTAL_PRIORITY: &[&str] = &[
    "TOTALAMOUNTDUE",
    "AMOUNTDUE",
    "AMTDUE",
    "TOTALDUE",
    "AMOUNTPAYABLE",
    "BILLTOTAL",
    "INVOICETOTAL",
    "SALEAMOUNT",
    "TOTALAMOUNT",
    "NETAMOUNT",
    "BALANCEDUE",
    "TOTAL",
    "TOTALSALES",
    "SALES",
];

/// The VAT keywords whose amount is the VAT itself (not a VATable or exempt base).
pub(crate) const VAT_AMOUNT_KEYWORDS: &[&str] = &["VATAMOUNT", "VATAMT", "VAT12", "12VAT", "12VATSALES", "VAT"];
/// The VAT keywords whose amounts, with the VAT, make up the VAT-inclusive sales.
pub(crate) const VAT_BASE_KEYWORDS: &[&str] = &[
    "VATABLESALES",
    "VATABLESALE",
    "VATABLE",
    "VATSALES",
    "VATEXEMPTSALES",
    "VATEXEMPT",
    "ZERORATEDSALES",
    "ZERORATED",
    "NONTAXABLESALES",
];

/// Uppercase letters and digits only (`T0TAL:` → `T0TAL`).
pub(crate) fn norm(text: &str) -> String {
    text.chars().flat_map(char::to_uppercase).filter(char::is_ascii_alphanumeric).collect()
}

/// The label normalized like [`norm`], and where its words end in it: at punctuation or spaces
/// and between letters and digits (`VAT12%` ends words at 3 and 5).
fn words_of(label: &str) -> (String, Vec<usize>) {
    let mut normalized = String::new();
    let mut ends = Vec::new();
    let mut previous_digit: Option<bool> = None;
    for ch in label.chars().flat_map(char::to_uppercase) {
        if !ch.is_ascii_alphanumeric() {
            if previous_digit.take().is_some() {
                ends.push(normalized.len());
            }
            continue;
        }
        let digit = ch.is_ascii_digit();
        if previous_digit.is_some_and(|was_digit| was_digit != digit) {
            ends.push(normalized.len());
        }
        previous_digit = Some(digit);
        normalized.push(ch);
    }
    if previous_digit.is_some() {
        ends.push(normalized.len());
    }
    (normalized, ends)
}

/// Whether the first `len` characters are whole words, a plural "S" allowed (`PAYMENTS`).
fn whole_words(normalized: &str, ends: &[usize], len: usize) -> bool {
    ends.contains(&len)
        || (normalized.get(len..len.saturating_add(1)) == Some("S") && ends.contains(&len.saturating_add(1)))
}

/// Fuzzy matching starts at labels and keywords this long.
const FUZZY_MIN_LEN: usize = 5;
/// The fuzzy match needs this similarity (percent) between the label's start and the keyword.
const FUZZY_MIN_PERCENT: usize = 85;
const PERCENT: usize = 100;

/// The longest common subsequence of two short strings.
fn common_subsequence(left: &[u8], right: &[u8]) -> usize {
    let mut previous = vec![0_usize; right.len().saturating_add(1)];
    for left_byte in left {
        let mut current = vec![0_usize; right.len().saturating_add(1)];
        for (index, right_byte) in right.iter().enumerate() {
            let next = index.saturating_add(1);
            let value = if left_byte == right_byte {
                previous.get(index).copied().unwrap_or(0).saturating_add(1)
            } else {
                previous.get(next).copied().unwrap_or(0).max(current.get(index).copied().unwrap_or(0))
            };
            if let Some(slot) = current.get_mut(next) {
                *slot = value;
            }
        }
        previous = current;
    }
    previous.last().copied().unwrap_or(0)
}

/// RapidFuzz's `ratio` test: `2 × LCS / (len(left) + len(right)) ≥ percent / 100`.
pub(crate) fn similar_at_least(left: &str, right: &str, percent: usize) -> bool {
    let total = left.len().saturating_add(right.len());
    if total == 0 {
        return true;
    }
    common_subsequence(left.as_bytes(), right.as_bytes()).saturating_mul(2).saturating_mul(PERCENT)
        >= percent.saturating_mul(total)
}

/// OCR reads these digits for letters inside a word (`T0TAL`, `SUBT0TAL`, `5ALES`).
fn letter_for(digit: char) -> Option<char> {
    match digit {
        '0' => Some('O'),
        '1' => Some('I'),
        '5' => Some('S'),
        '8' => Some('B'),
        '6' => Some('G'),
        '2' => Some('Z'),
        _ => None,
    }
}

/// The label with every digit that touches a letter read as that letter.
fn misread_letters(label: &str) -> String {
    let chars: Vec<char> = label.chars().collect();
    chars
        .iter()
        .enumerate()
        .map(|(index, ch)| {
            let touches_letter =
                index.checked_sub(1).and_then(|before| chars.get(before)).is_some_and(char::is_ascii_alphabetic)
                    || chars.get(index.saturating_add(1)).is_some_and(char::is_ascii_alphabetic);
            if touches_letter {
                letter_for(*ch).unwrap_or(*ch)
            } else {
                *ch
            }
        })
        .collect()
}

/// Words that may follow a keyword and keep the label a summary line ("TOTAL AMOUNT DUE",
/// "CASH TENDERED", "SERVICE CHARGE 10%", "LESS 20% SC DISC"); numbers always may. Any other word
/// after the keyword makes the label a purchase candidate ("CASH BOX", "BALANCE BIKE").
pub(crate) const KEYWORD_QUALIFIERS: &[&str] = &[
    "DUE",
    "AMOUNT",
    "AMT",
    "PHP",
    "PESO",
    "PESOS",
    "P",
    "TENDERED",
    "TENDER",
    "RECEIVED",
    "PAID",
    "PAYMENT",
    "SALES",
    "SALE",
    "NO",
    "NUMBER",
    "OF",
    "ITEM",
    "ITEMS",
    "QTY",
    "VAT",
    "INCL",
    "INCLUSIVE",
    "EXCL",
    "EXCLUSIVE",
    "EXEMPT",
    "SC",
    "PWD",
    "SENIOR",
    "CITIZEN",
    "DISC",
    "DISCOUNT",
    "CHARGE",
    "SPENT",
    "PURCHASES",
    "CASH",
    "CREDIT",
    "DEBIT",
    "GCASH",
    "MAYA",
    "QRPH",
    "ZERO",
    "RATED",
    "VATABLE",
    "CARD",
    "CC",
    "EARNED",
    "REDEEMED",
];

fn qualifiers_only(normalized: &str, ends: &[usize], from: usize) -> bool {
    let mut start = from;
    for end in ends.iter().copied().filter(|end| *end > from) {
        let Some(word) = normalized.get(start..end) else { return false };
        let number = word.bytes().all(|byte| byte.is_ascii_digit());
        if !number && !KEYWORD_QUALIFIERS.contains(&word) {
            return false;
        }
        start = end;
    }
    true
}

/// The end of a keyword's leading whole words in the label (a plural "S" counted).
fn keyword_end(normalized: &str, ends: &[usize], len: usize) -> usize {
    if ends.contains(&len) {
        len
    } else {
        len.saturating_add(1).min(normalized.len())
    }
}

/// The role, keyword and exactness of a label: the keyword must be the label's leading whole
/// words (`CASH TENDERED` and `PAYMENTS` match, `CASHEW NUTS` does not), as printed or with OCR's
/// digit-for-letter misreads undone (`T0TAL AMOUNT`, `SUBT0TAL`), or word by word fuzzily (see
/// [`words_similar`]). Exact means nothing but [`KEYWORD_QUALIFIERS`] and numbers follows the
/// keyword; the first exact match wins, else the first match.
fn classify_detail(label: &str) -> Option<(Role, &'static str, bool)> {
    let (normalized, ends) = words_of(label);
    if normalized.is_empty() {
        return None;
    }
    let mut first: Option<(Role, &'static str)> = None;
    for (role, keywords) in KEYWORDS {
        for keyword in keywords.iter() {
            if normalized.starts_with(*keyword) && whole_words(&normalized, &ends, keyword.len()) {
                if qualifiers_only(&normalized, &ends, keyword_end(&normalized, &ends, keyword.len())) {
                    return Some((*role, keyword, true));
                }
                first = first.or(Some((*role, keyword)));
            }
        }
    }
    let confused = misread_letters(label);
    if confused != label {
        let (normalized, ends) = words_of(&confused);
        for (role, keywords) in KEYWORDS {
            for keyword in keywords.iter() {
                if normalized.starts_with(*keyword) && whole_words(&normalized, &ends, keyword.len()) {
                    if qualifiers_only(&normalized, &ends, keyword_end(&normalized, &ends, keyword.len())) {
                        return Some((*role, keyword, true));
                    }
                    first = first.or(Some((*role, keyword)));
                }
            }
        }
    }
    if normalized.len() >= FUZZY_MIN_LEN {
        for (role, keywords) in KEYWORDS {
            for keyword in keywords.iter().filter(|keyword| keyword.len() >= FUZZY_MIN_LEN) {
                let Some(start) = normalized.get(..keyword.len()) else { continue };
                if whole_words(&normalized, &ends, start.len()) && words_similar(&normalized, &ends, keyword) {
                    if qualifiers_only(&normalized, &ends, keyword_end(&normalized, &ends, start.len())) {
                        return Some((*role, keyword, true));
                    }
                    first = first.or(Some((*role, keyword)));
                }
            }
        }
    }
    first.map(|(role, keyword)| (role, keyword, false))
}

/// Whether the label's words over the keyword's length each match the keyword's letters at the
/// same place: equal, or similar enough (`VATABIE SALES` is `VATABLESALES`). At 85 % a word under
/// seven letters must be exact, so `TOTAL TOY` is not `TOTALQTY`.
fn words_similar(normalized: &str, ends: &[usize], keyword: &str) -> bool {
    let mut start = 0_usize;
    for end in ends.iter().copied().take_while(|end| *end <= keyword.len()) {
        let (Some(word), Some(expected)) = (normalized.get(start..end), keyword.get(start..end)) else { return false };
        let close = similar_at_least(word, expected, FUZZY_MIN_PERCENT);
        if word != expected && !close {
            return false;
        }
        start = end;
    }
    start == keyword.len()
}

/// The role and keyword of a summary line: a keyword with nothing but qualifiers after it.
pub(crate) fn classify(label: &str) -> Option<(Role, &'static str)> {
    classify_detail(label).filter(|(_, _, exact)| *exact).map(|(role, keyword, _)| (role, keyword))
}

/// A label that starts with a keyword but goes on with other words ("CASH BOX", "TOTAL GYM
/// SHAKER"): a purchase candidate the review shows unchecked as a possible summary line.
pub(crate) fn keyword_led(label: &str) -> bool {
    classify_detail(label).is_some_and(|(_, _, exact)| !exact)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn exact_and_prefix_labels_take_the_first_matching_role() {
        assert_eq!(classify("Sub-Total:"), Some((Role::Subtotal, "SUBTOTAL")));
        assert_eq!(classify("TOTAL AMOUNT DUE"), Some((Role::Total, "TOTALAMOUNTDUE")));
        assert_eq!(classify("Total No. of Items"), Some((Role::NotTotal, "TOTALNOOFITEMS")));
        assert_eq!(classify("VATable Sales"), Some((Role::Vat, "VATABLESALES")));
        assert_eq!(classify("VAT 12%"), Some((Role::Vat, "VAT12")));
        assert_eq!(classify("Service Charge 10%"), Some((Role::Service, "SERVICECHARGE")));
        assert_eq!(classify("SC/PWD Discount"), None);
        assert_eq!(classify("Discount 20%"), Some((Role::Discount, "DISCOUNT")));
        assert_eq!(classify("CHANGE"), Some((Role::Tender, "CHANGE")));
        assert_eq!(classify("Chicken Adobo"), None);
        assert_eq!(classify("..."), None);
    }

    #[test]
    fn similarity_is_rapidfuzz_ratio() {
        assert!(similar_at_least("T0TAL", "TOTAL", 80));
        assert!(!similar_at_least("T0TAL", "TOTAL", 85));
        assert!(similar_at_least("", "", 85));
        assert_eq!(classify("VATabie sales"), Some((Role::Vat, "VATABLESALES")));
    }

    #[test]
    fn a_keyword_followed_by_other_words_is_a_purchase_candidate_not_a_summary_line() {
        for label in [
            "CASH BOX",
            "CHANGE PURSE",
            "POINTS CAFE LATTE",
            "DISCOUNT VARIETY SOAP",
            "AMOUNT TOY",
            "TOTAL GYM SHAKER",
            "BALANCE BIKE",
            "CREDIT CARD HOLDER",
            "VOUCHER 1000 GIFT",
            "GCASH CASH IN FEE",
        ] {
            assert_eq!(classify(label), None, "{label}");
            assert!(keyword_led(label), "{label}");
        }
        for label in [
            "TOTAL AMOUNT DUE",
            "CASH TENDERED",
            "Service Charge 10%",
            "LESS 20% SC DISC",
            "VAT 12%",
            "Total No. of Items",
            "VAT-Exempt Sales",
            "CHANGE DUE",
            "Sub Total",
            "AMOUNT DUE PHP",
            "POINTS EARNED",
        ] {
            assert!(classify(label).is_some(), "{label}");
            assert!(!keyword_led(label), "{label}");
        }
        assert!(!keyword_led("SM SUPERMARKET"));
    }

    #[test]
    fn keywords_match_whole_leading_words_only() {
        assert_eq!(classify("CASHEW NUTS"), None);
        assert_eq!(classify("DISCOVERY TOY"), None);
        assert_eq!(classify("TAXI TOY CAR"), None);
        assert_eq!(classify("LESSON BOOK"), None);
        assert_eq!(classify("SALESIAN CAP"), None);
        assert_eq!(classify("CASH TENDERED"), Some((Role::Tender, "CASH")));
        assert_eq!(classify("SERVICE CHARGE10%"), Some((Role::Service, "SERVICECHARGE")));
        assert_eq!(classify("VAT12%"), Some((Role::Vat, "VAT12")));
        assert_eq!(classify("TOTALDUE"), Some((Role::Total, "TOTALDUE")));
        assert_eq!(classify("Sub Total"), Some((Role::Subtotal, "SUBTOTAL")));
        assert_eq!(classify("Payments"), Some((Role::Tender, "PAYMENT")));
        assert_eq!(classify("Discounts 5%"), Some((Role::Discount, "DISCOUNT")));
    }

    #[test]
    fn balances_limits_and_minimum_dues_are_balance_lines_but_a_balance_due_is_the_total() {
        assert_eq!(classify("CREDIT LIMIT"), Some((Role::Balance, "CREDITLIMIT")));
        assert_eq!(classify("Available Credit"), Some((Role::Balance, "AVAILABLECREDIT")));
        assert_eq!(classify("MINIMUM AMOUNT DUE"), Some((Role::Balance, "MINIMUMAMOUNTDUE")));
        assert_eq!(classify("Statement Balance"), Some((Role::Balance, "STATEMENTBALANCE")));
        assert_eq!(classify("BALANCE"), Some((Role::Balance, "BALANCE")));
        assert_eq!(classify("BALANCE DUE"), Some((Role::Total, "BALANCEDUE")));
        assert_eq!(classify("CREDIT CARD"), Some((Role::Tender, "CREDITCARD")));
        assert_eq!(classify("Transfer Limit:"), Some((Role::Balance, "TRANSFERLIMIT")));
        assert_eq!(classify("Daily limit"), Some((Role::Balance, "DAILYLIMIT")));
    }

    #[test]
    fn ocr_misreads_of_long_keywords_still_match() {
        assert_eq!(classify("T0TAL AMOUNT"), Some((Role::Total, "TOTALAMOUNT")));
        assert_eq!(classify("SUBT0TAL"), Some((Role::Subtotal, "SUBTOTAL")));
        assert_eq!(classify("T0TAL"), Some((Role::Total, "TOTAL")));
        assert_eq!(classify("TOTAL TOY"), None);
        assert!(keyword_led("TOTAL TOY"));
    }
}
