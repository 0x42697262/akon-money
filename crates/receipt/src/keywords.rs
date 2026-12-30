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

/// Fuzzy matching starts at labels and keywords this long.
const FUZZY_MIN_LEN: usize = 5;
/// The fuzzy match needs this similarity (percent) between the label's start and the keyword.
const FUZZY_MIN_PERCENT: usize = 85;
const PERCENT: usize = 100;

/// Uppercase letters and digits only (`T0TAL:` → `T0TAL`).
pub(crate) fn norm(text: &str) -> String {
    text.chars().flat_map(char::to_uppercase).filter(char::is_ascii_alphanumeric).collect()
}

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

/// The role and keyword of a label: the keyword must be the label's leading whole words
/// (`CASH TENDERED` and `PAYMENTS` match, `CASHEW NUTS` does not), matched exactly or, for keywords of at
/// least five letters, fuzzily (OCR's `T0TAL AMOUNT`, `SUBT0TAL`).
pub(crate) fn classify(label: &str) -> Option<(Role, &'static str)> {
    let (normalized, ends) = words_of(label);
    if normalized.is_empty() {
        return None;
    }
    for (role, keywords) in KEYWORDS {
        let found = keywords
            .iter()
            .find(|keyword| normalized.starts_with(**keyword) && whole_words(&normalized, &ends, keyword.len()));
        if let Some(keyword) = found {
            return Some((*role, keyword));
        }
    }
    if normalized.len() < FUZZY_MIN_LEN {
        return None;
    }
    for (role, keywords) in KEYWORDS {
        for keyword in keywords.iter().filter(|keyword| keyword.len() >= FUZZY_MIN_LEN) {
            let start: String = normalized.chars().take(keyword.len()).collect();
            if whole_words(&normalized, &ends, start.len()) && similar_at_least(&start, keyword, FUZZY_MIN_PERCENT) {
                return Some((*role, keyword));
            }
        }
    }
    None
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
    }

    #[test]
    fn ocr_misreads_of_long_keywords_still_match() {
        assert_eq!(classify("T0TAL AMOUNT"), Some((Role::Total, "TOTALAMOUNT")));
        assert_eq!(classify("SUBT0TAL"), Some((Role::Subtotal, "SUBTOTAL")));
        assert_eq!(classify("T0TAL"), None);
    }

    #[test]
    fn similarity_is_rapidfuzz_ratio() {
        assert!(similar_at_least("T0TAL", "TOTAL", 80));
        assert!(!similar_at_least("T0TAL", "TOTAL", 85));
        assert!(similar_at_least("", "", 85));
    }
}
