//! Currency marks (ADR 0032, decisions 53 and 54): the ISO code, currency word or symbol printed
//! right next to an amount, and the currencies the app knows. Pure tables and lookups: which
//! currency a row ends up in is decided in [`crate::settle`].
//!
//! - A mark counts only right next to its number (spaces between are allowed): `USD 15.49`,
//!   `15.49 USD`, `¥1,200`, `1,200円`, `1,200 yen`.
//! - A code or a word beats a symbol, and a mark that names one currency beats a bare `$` (or the
//!   word "dollar"), which could be any dollar.
//! - `¥` is the yen, or the yuan on a page that prints `元` or `RMB`.

/// A currency the app knows: the same code, exponent and symbol as the store's table (a store
/// test keeps them equal).
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub struct Known {
    pub code: &'static str,
    pub exponent: u32,
    pub symbol: &'static str,
}

const fn known(code: &'static str, symbol: &'static str, exponent: u32) -> Known {
    Known { code, exponent, symbol }
}

/// Every currency the app knows (`store::currency::CURRENCIES`).
pub const KNOWN: &[Known] = &[
    known("PHP", "₱", 2),
    known("USD", "$", 2),
    known("EUR", "€", 2),
    known("JPY", "¥", 0),
    known("GBP", "£", 2),
    known("AUD", "A$", 2),
    known("BRL", "R$", 2),
    known("CAD", "C$", 2),
    known("CHF", "CHF ", 2),
    known("CNY", "CN¥", 2),
    known("CZK", "Kč ", 2),
    known("DKK", "kr ", 2),
    known("HKD", "HK$", 2),
    known("HUF", "Ft ", 2),
    known("IDR", "Rp ", 2),
    known("ILS", "₪", 2),
    known("INR", "₹", 2),
    known("ISK", "kr ", 0),
    known("KRW", "₩", 0),
    known("MXN", "MX$", 2),
    known("MYR", "RM ", 2),
    known("NOK", "kr ", 2),
    known("NZD", "NZ$", 2),
    known("PLN", "zł ", 2),
    known("RON", "lei ", 2),
    known("SEK", "kr ", 2),
    known("SGD", "S$", 2),
    known("THB", "฿", 2),
    known("TRY", "₺", 2),
    known("ZAR", "R ", 2),
    known("AED", "AED ", 2),
    known("SAR", "SAR ", 2),
    known("QAR", "QAR ", 2),
    known("KWD", "KWD ", 3),
    known("TWD", "NT$", 2),
    known("VND", "₫", 0),
];

/// The dollars a bare `$` may be, in the order the review's menu lists them after the user's
/// most used one.
pub const DOLLARS: &[&str] = &["USD", "SGD", "AUD", "HKD", "CAD", "NZD", "TWD"];

/// How far (in percent of the day's rate) the rate implied by a pair's unmarked main side may be
/// from the day's rate before the review drops it (decision 53, rule 3).
pub const PAIR_RATE_TOLERANCE_PERCENT: u32 = 20;

const DECIMAL_BASE: i128 = 10;
const PERCENT: i128 = 100;

/// A decimal rate (`58.15`) as a mantissa and its decimals; `None` unless it is digits with at
/// most one point and above zero.
fn decimal(text: &str) -> Option<(i128, u32)> {
    let text = text.trim();
    let (whole, fraction) = text.split_once('.').unwrap_or((text, ""));
    let digits = |part: &str| part.chars().all(|ch| ch.is_ascii_digit());
    if (whole.is_empty() && fraction.is_empty()) || !digits(whole) || !digits(fraction) {
        return None;
    }
    let mantissa: i128 = format!("{whole}{fraction}").parse().ok()?;
    let scale = u32::try_from(fraction.len()).ok()?;
    (mantissa > 0).then_some((mantissa, scale))
}

/// Whether `main_minor` is within `percent` % of `amount_minor` converted at `rate`, rounded once
/// half away from zero like the store's conversion: a pair's unmarked side against the day's
/// rate (decision 53, rule 2).
pub fn within_percent(
    amount_minor: i64,
    from_exponent: u32,
    main_minor: i64,
    to_exponent: u32,
    rate: &str,
    percent: u32,
) -> bool {
    let expected = decimal(rate).and_then(|(mantissa, scale)| {
        let numerator =
            i128::from(amount_minor).checked_mul(mantissa)?.checked_mul(DECIMAL_BASE.checked_pow(to_exponent)?)?;
        let denominator = DECIMAL_BASE.checked_pow(from_exponent.checked_add(scale)?)?;
        numerator.checked_mul(2)?.checked_add(denominator)?.checked_div(denominator.checked_mul(2)?)
    });
    let Some(expected) = expected.filter(|expected| *expected > 0 && amount_minor > 0) else { return false };
    let gap = i128::from(main_minor).checked_sub(expected).and_then(i128::checked_abs);
    match (gap.and_then(|gap| gap.checked_mul(PERCENT)), expected.checked_mul(i128::from(percent))) {
        (Some(gap), Some(allowed)) => gap <= allowed,
        _ => false,
    }
}

/// The currency assumed for a bare `$` when the user has never saved a dollar.
pub const DEFAULT_DOLLAR: &str = "USD";

/// The known currency with this code.
pub fn lookup(code: &str) -> Option<&'static Known> {
    KNOWN.iter().find(|known| known.code.eq_ignore_ascii_case(code.trim()))
}

/// Whether `code` is one of the [`DOLLARS`].
pub fn is_dollar(code: &str) -> bool {
    DOLLARS.iter().any(|dollar| dollar.eq_ignore_ascii_case(code))
}

/// Why a row is in its currency.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum Source {
    /// A code, word or symbol right next to the row's own amount.
    Line,
    /// The page names its currency ("Prices in SGD", a column header "Amount (USD)").
    Page,
    /// Every marked amount on the page is in it.
    Rows,
    /// A bare `$` (or "dollar") read as the user's most used dollar: unsure (the review shows it
    /// amber).
    Dollar,
    /// No mark anywhere: the main currency.
    Main,
}

/// The currency of a row's amount and why.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct RowCurrency {
    pub code: String,
    pub source: Source,
    /// A guess the owner should check (shown amber): a bare `$` read as the most used dollar, or
    /// a currency taken from the other rows on a page that also prints unmarked amounts.
    pub unsure: bool,
}

impl RowCurrency {
    pub(crate) fn main(code: &str) -> Self {
        Self { code: code.to_string(), source: Source::Main, unsure: false }
    }

    pub fn unsure(&self) -> bool {
        self.unsure
    }
}

/// What a mark names.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub(crate) enum Names {
    Code(&'static str),
    /// A bare `$` or the word "dollar": any of the [`DOLLARS`].
    Dollar,
    /// `¥`: the yen, or the yuan on a page that prints `元` or `RMB`.
    Yen,
}

/// How a mark is printed: a code or a word beats a symbol.
#[derive(Debug, Clone, Copy, PartialEq, Eq, PartialOrd, Ord)]
pub(crate) enum Strength {
    Symbol,
    Word,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub(crate) struct Mark {
    pub names: Names,
    pub strength: Strength,
}

impl Mark {
    /// The order two marks of one amount are weighed in: one currency beats any dollar, then a
    /// code or word beats a symbol.
    fn rank(self) -> (bool, Strength) {
        (self.names != Names::Dollar, self.strength)
    }

    /// The stronger of two marks; the first on a tie.
    pub fn best(first: Option<Self>, second: Option<Self>) -> Option<Self> {
        match (first, second) {
            (Some(one), Some(two)) if two.rank() > one.rank() => Some(two),
            (Some(one), _) => Some(one),
            (None, two) => two,
        }
    }

    /// The code this mark names on a page (`yuan_page`: the page prints `元` or `RMB`); `None` for
    /// a dollar, which the page or the user's most used dollar decides.
    pub fn code(self, yuan_page: bool) -> Option<&'static str> {
        match self.names {
            Names::Code(code) => Some(code),
            Names::Yen if yuan_page => Some(YUAN),
            Names::Yen => Some(YEN),
            Names::Dollar => None,
        }
    }
}

const YEN: &str = "JPY";
const YUAN: &str = "CNY";

/// Currency words (whole words, any case).
const WORDS: &[(&str, Names)] = &[
    ("YEN", Names::Code(YEN)),
    ("DOLLAR", Names::Dollar),
    ("DOLLARS", Names::Dollar),
    ("EURO", Names::Code("EUR")),
    ("EUROS", Names::Code("EUR")),
    ("POUND", Names::Code("GBP")),
    ("POUNDS", Names::Code("GBP")),
    ("WON", Names::Code("KRW")),
    ("YUAN", Names::Code(YUAN)),
    ("RMB", Names::Code(YUAN)),
    ("BAHT", Names::Code("THB")),
    ("RINGGIT", Names::Code("MYR")),
    ("RUPIAH", Names::Code("IDR")),
    ("DONG", Names::Code("VND")),
    ("RUPEE", Names::Code("INR")),
    ("RUPEES", Names::Code("INR")),
    ("DIRHAM", Names::Code("AED")),
    ("DIRHAMS", Names::Code("AED")),
    ("RIYAL", Names::Code("SAR")),
    ("RIYALS", Names::Code("SAR")),
    ("FRANC", Names::Code("CHF")),
    ("FRANCS", Names::Code("CHF")),
    ("PESO", Names::Code("PHP")),
    ("PESOS", Names::Code("PHP")),
];

/// Currency symbols, exactly as printed; longer ones first so `US$` is never read as `$`. A
/// dollar's prefix may sit one space away from its sign (OCR spacing: `US $12.00`).
const SYMBOLS: &[(&str, Names)] = &[
    ("US $", Names::Code("USD")),
    ("SG $", Names::Code("SGD")),
    ("HK $", Names::Code("HKD")),
    ("NT $", Names::Code("TWD")),
    ("US$", Names::Code("USD")),
    ("SG$", Names::Code("SGD")),
    ("HK$", Names::Code("HKD")),
    ("AU$", Names::Code("AUD")),
    ("CA$", Names::Code("CAD")),
    ("NT$", Names::Code("TWD")),
    ("NZ$", Names::Code("NZD")),
    ("CN¥", Names::Code(YUAN)),
    ("S $", Names::Code("SGD")),
    ("A $", Names::Code("AUD")),
    ("C $", Names::Code("CAD")),
    ("S$", Names::Code("SGD")),
    ("A$", Names::Code("AUD")),
    ("C$", Names::Code("CAD")),
    ("RM", Names::Code("MYR")),
    ("Rp", Names::Code("IDR")),
    ("Php", Names::Code("PHP")),
    ("¥", Names::Yen),
    ("円", Names::Code(YEN)),
    ("元", Names::Code(YUAN)),
    ("€", Names::Code("EUR")),
    ("£", Names::Code("GBP")),
    ("₩", Names::Code("KRW")),
    ("฿", Names::Code("THB")),
    ("₫", Names::Code("VND")),
    ("₹", Names::Code("INR")),
    ("₱", Names::Code("PHP")),
    ("$", Names::Dollar),
];

/// What tells a page's own currency: a code in parentheses ("Amount (USD)") or after one of these
/// words ("Prices in SGD", "Currency: JPY"), on a line with a header word.
const PAGE_CUES: &[&str] = &["IN", "CURRENCY"];

/// A line declares the page's currency only with one of these words ("(RON)" alone is a name,
/// "DINE IN USD" an order type).
const HEADER_WORDS: &[&str] = &["AMOUNT", "AMT", "PRICE", "PRICES", "TOTAL", "CURRENCY"];

/// Text that makes `¥` the yuan.
const YUAN_SIGNS: &[&str] = &["元", "RMB"];

fn letter(ch: char) -> bool {
    ch.is_alphabetic()
}

fn number_start(text: &[char]) -> bool {
    let mut rest = text.iter().skip_while(|ch| ch.is_whitespace());
    match rest.next() {
        Some(ch) if ch.is_ascii_digit() => true,
        Some('-' | '(') => rest.next().is_some_and(char::is_ascii_digit),
        _ => false,
    }
}

/// `mark` at `text[start..]`, with a non-letter (or the text's edge) on both outer sides when the
/// mark begins or ends with a letter.
fn bounded(text: &[char], start: usize, mark: &str) -> bool {
    let len = mark.chars().count();
    let Some(end) = start.checked_add(len) else { return false };
    let Some(found) = text.get(start..end) else { return false };
    if !found.iter().copied().eq(mark.chars()) {
        return false;
    }
    let before_ok = !mark.chars().next().is_some_and(letter)
        || start.checked_sub(1).and_then(|index| text.get(index)).is_none_or(|ch| !letter(*ch));
    let after_ok = !mark.chars().last().is_some_and(letter) || text.get(end).is_none_or(|ch| !letter(*ch));
    before_ok && after_ok
}

fn word_at(text: &[char], start: usize, words: bool) -> Option<(Mark, usize)> {
    let end = text.get(start..)?.iter().position(|ch| !letter(*ch)).map_or(text.len(), |len| start.saturating_add(len));
    let before_ok = start.checked_sub(1).and_then(|index| text.get(index)).is_none_or(|ch| !letter(*ch));
    if end == start || !before_ok {
        return None;
    }
    let word: String = text.get(start..end)?.iter().collect();
    let upper = word.to_uppercase();
    if let Some((_, names)) = WORDS.iter().find(|(known, _)| words && *known == upper) {
        return Some((Mark { names: *names, strength: Strength::Word }, end.saturating_sub(start)));
    }
    let code = KNOWN.iter().find(|known| known.code == word)?;
    Some((Mark { names: Names::Code(code.code), strength: Strength::Word }, end.saturating_sub(start)))
}

fn symbol_at(text: &[char], start: usize) -> Option<(Mark, usize)> {
    SYMBOLS.iter().find_map(|(symbol, names)| {
        bounded(text, start, symbol)
            .then(|| (Mark { names: *names, strength: Strength::Symbol }, symbol.chars().count()))
    })
}

/// A symbol that ends exactly at `end`, and where it starts.
fn symbol_ending(text: &[char], end: usize) -> Option<(Mark, usize)> {
    SYMBOLS.iter().find_map(|(symbol, names)| {
        let start = end.checked_sub(symbol.chars().count())?;
        bounded(text, start, symbol).then_some((Mark { names: *names, strength: Strength::Symbol }, start))
    })
}

/// A mark that starts at `start`: a word or code first, then a symbol.
fn mark_at(text: &[char], start: usize) -> Option<(Mark, usize)> {
    word_at(text, start, true).or_else(|| symbol_at(text, start))
}

/// A code or symbol at the very end of `text` (before an amount), and how many chars it and the
/// spaces after it take. Words count only after the amount ("1,200 yen"): before it they are
/// item names ("QUARTER POUND").
pub(crate) fn before(text: &[char]) -> Option<(Mark, usize)> {
    let trimmed = text.len().saturating_sub(text.iter().rev().take_while(|ch| ch.is_whitespace()).count());
    let body = text.get(..trimmed)?;
    let word_start = body.iter().rposition(|ch| !letter(*ch)).map_or(0, |index| index.saturating_add(1));
    let word = (word_start < trimmed)
        .then(|| word_at(body, word_start, false))
        .flatten()
        .filter(|(_, len)| word_start.checked_add(*len) == Some(trimmed));
    let (mark, start) = word.map(|(mark, _)| (mark, word_start)).or_else(|| symbol_ending(body, trimmed))?;
    Some((mark, text.len().saturating_sub(start)))
}

/// A mark at the very start of `text` (after an amount), and how many chars it and the spaces
/// before it take; `None` when a number follows it (then it marks that number).
pub(crate) fn after(text: &[char]) -> Option<(Mark, usize)> {
    let spaces = text.iter().take_while(|ch| ch.is_whitespace()).count();
    let (mark, len) = mark_at(text, spaces)?;
    let end = spaces.saturating_add(len);
    if number_start(text.get(end..).unwrap_or_default()) {
        return None;
    }
    Some((mark, end))
}

/// The page's own currency from a line without amounts: a known code in parentheses or after a
/// cue word ("Prices in SGD", "Amount (USD)").
pub(crate) fn declared(text: &str) -> Option<&'static str> {
    let headed = text
        .split(|ch: char| !ch.is_alphabetic())
        .any(|word| HEADER_WORDS.iter().any(|header| header.eq_ignore_ascii_case(word)));
    if !headed {
        return None;
    }
    let chars: Vec<char> = text.chars().collect();
    let mut found: Option<&'static str> = None;
    let mut previous: Option<String> = None;
    let mut index = 0;
    while index < chars.len() {
        let Some(ch) = chars.get(index) else { break };
        if !letter(*ch) {
            index = index.saturating_add(1);
            continue;
        }
        let end = chars
            .get(index..)
            .and_then(|rest| rest.iter().position(|ch| !letter(*ch)))
            .map_or(chars.len(), |len| index.saturating_add(len));
        let word: String = chars.get(index..end).unwrap_or_default().iter().collect();
        let opened = index.checked_sub(1).and_then(|at| chars.get(at)) == Some(&'(');
        let cued = previous.as_deref().is_some_and(|before| PAGE_CUES.contains(&before.to_uppercase().as_str()));
        if let Some(code) = KNOWN.iter().find(|known| known.code == word).filter(|_| opened || cued) {
            if found.is_some_and(|seen| seen != code.code) {
                return None;
            }
            found = Some(code.code);
        }
        previous = Some(word);
        index = end;
    }
    found
}

/// Whether the page's text makes `¥` the yuan.
pub(crate) fn yuan_sign(text: &str) -> bool {
    let chars: Vec<char> = text.chars().collect();
    YUAN_SIGNS.iter().any(|sign| (0..chars.len()).any(|start| bounded(&chars, start, sign)))
}

#[cfg(test)]
mod tests {
    use super::*;

    fn chars(text: &str) -> Vec<char> {
        text.chars().collect()
    }

    fn code_before(text: &str) -> Option<(Option<&'static str>, Strength, usize)> {
        before(&chars(text)).map(|(mark, len)| (mark.code(false), mark.strength, len))
    }

    fn code_after(text: &str) -> Option<(Option<&'static str>, Strength, usize)> {
        after(&chars(text)).map(|(mark, len)| (mark.code(false), mark.strength, len))
    }

    #[test]
    fn codes_words_and_symbols_right_before_an_amount() {
        assert_eq!(code_before("Netflix USD "), Some((Some("USD"), Strength::Word, 4)));
        assert_eq!(code_before("Steam ¥"), Some((Some("JPY"), Strength::Symbol, 1)));
        assert_eq!(code_before("Lunch S$"), Some((Some("SGD"), Strength::Symbol, 2)));
        assert_eq!(code_before("Taxi US$ "), Some((Some("USD"), Strength::Symbol, 4)));
        assert_eq!(code_before("Nasi lemak RM"), Some((Some("MYR"), Strength::Symbol, 2)));
        assert_eq!(code_before("Burger $"), Some((None, Strength::Symbol, 1)));
        assert_eq!(code_before("Grab ₱ "), Some((Some("PHP"), Strength::Symbol, 2)));
        assert_eq!(code_before("Taxi US $"), Some((Some("USD"), Strength::Symbol, 4)));
        assert_eq!(code_before("Kopi S $"), Some((Some("SGD"), Strength::Symbol, 3)));
        assert_eq!(code_before("DOGS $"), Some((None, Strength::Symbol, 1)), "a word ending in S is not S$");
    }

    #[test]
    fn codes_and_words_right_after_an_amount() {
        assert_eq!(code_after(" EUR"), Some((Some("EUR"), Strength::Word, 4)));
        assert_eq!(code_after("円"), Some((Some("JPY"), Strength::Symbol, 1)));
        assert_eq!(code_after(" yen"), Some((Some("JPY"), Strength::Word, 4)));
        assert_eq!(code_after(" Dollars"), Some((None, Strength::Word, 8)));
        assert_eq!(code_after(" baht only"), Some((Some("THB"), Strength::Word, 5)));
    }

    #[test]
    fn a_mark_counts_only_next_to_its_number_and_as_a_whole_word() {
        assert_eq!(code_before("USD rate table"), None);
        assert_eq!(code_before("FARM"), None);
        assert_eq!(code_before("CHEESEBURGER"), None);
        assert_eq!(code_before("usd "), None);
        assert_eq!(code_before("QUARTER POUND "), None, "a word before an amount is an item name");
        assert_eq!(code_after(" EURO GARAGE"), Some((Some("EUR"), Strength::Word, 5)));
        assert_eq!(code_after(" items"), None);
        assert_eq!(code_after(" · PHP 899.00"), None);
        assert_eq!(code_after(" PHP 899.00"), None, "a mark before the next number is that number's");
        assert_eq!(code_after(" Rpm"), None);
    }

    #[test]
    fn a_code_or_word_beats_a_symbol_and_one_currency_beats_any_dollar() {
        let symbol = |names| Some(Mark { names, strength: Strength::Symbol });
        let word = |names| Some(Mark { names, strength: Strength::Word });
        assert_eq!(Mark::best(symbol(Names::Dollar), word(Names::Code("USD"))), word(Names::Code("USD")));
        assert_eq!(Mark::best(symbol(Names::Yen), word(Names::Code("JPY"))), word(Names::Code("JPY")));
        assert_eq!(Mark::best(symbol(Names::Code("USD")), word(Names::Dollar)), symbol(Names::Code("USD")));
        assert_eq!(Mark::best(None, symbol(Names::Dollar)), symbol(Names::Dollar));
        assert_eq!(Mark::best(word(Names::Code("EUR")), word(Names::Code("GBP"))), word(Names::Code("EUR")));
    }

    #[test]
    fn the_yen_sign_is_the_yuan_on_a_page_with_yuan_signs() {
        let yen = Mark { names: Names::Yen, strength: Strength::Symbol };
        assert_eq!(yen.code(false), Some("JPY"));
        assert_eq!(yen.code(true), Some("CNY"));
        assert!(yuan_sign("合计 元"));
        assert!(yuan_sign("Total RMB"));
        assert!(!yuan_sign("FARMBOX"));
        assert!(!yuan_sign("Total ¥"));
    }

    #[test]
    fn a_page_declares_its_currency_in_parentheses_or_after_a_cue() {
        assert_eq!(declared("Prices in SGD"), Some("SGD"));
        assert_eq!(declared("Date  Description  Amount (USD)"), Some("USD"));
        assert_eq!(declared("Currency: JPY"), Some("JPY"));
        assert_eq!(declared("TRY OUR NEW MENU"), None);
        assert_eq!(declared("Pay in USD or (EUR)"), None);
        assert_eq!(declared("Thank you"), None);
        assert_eq!(declared("(RON)"), None, "a code alone in parentheses is a name");
        assert_eq!(declared("DINE IN USD"), None, "a cue word needs a header word");
        assert_eq!(declared("All prices in SGD"), Some("SGD"));
    }

    #[test]
    fn a_main_amount_is_plausible_within_the_percent_of_the_converted_amount() {
        assert!(within_percent(1_549, 2, 89_900, 2, "58.15", 20));
        assert!(within_percent(1_000, 2, 69_780, 2, "58.15", 20), "58,150 + 20 % = 69,780");
        assert!(!within_percent(1_000, 2, 69_781, 2, "58.15", 20));
        assert!(within_percent(1_000, 2, 46_520, 2, "58.15", 20), "58,150 − 20 % = 46,520");
        assert!(!within_percent(1_000, 2, 46_519, 2, "58.15", 20));
        assert!(!within_percent(1_200, 2, 1_320, 2, "63.10", 20), "a tax column is not a peso amount");
        assert!(!within_percent(1_000, 2, 1_250, 2, "58.15", 20));
        assert!(within_percent(1_200, 0, 44_640, 2, "0.372", 20));
        assert!(!within_percent(1_000, 2, 58_150, 2, "not a rate", 20));
        assert!(!within_percent(0, 2, 100, 2, "58.15", 20));
    }

    #[test]
    fn every_dollar_is_a_known_currency() {
        assert!(DOLLARS.iter().all(|code| lookup(code).is_some()));
        assert!(is_dollar(DEFAULT_DOLLAR));
        assert!(!is_dollar("PHP"));
        assert!(SYMBOLS.iter().chain(WORDS).all(|(_, names)| match names {
            Names::Code(code) => lookup(code).is_some(),
            Names::Dollar | Names::Yen => true,
        }));
    }
}
