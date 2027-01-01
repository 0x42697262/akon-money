use crate::error::{ErrorCode, StoreError};

const DECIMAL_BASE: i128 = 10;
const INVALID: ErrorCode = ErrorCode::AmountInvalid;
const NOT_POSITIVE: ErrorCode = ErrorCode::AmountNotPositive;
const DIVIDE_BY_ZERO: ErrorCode = ErrorCode::DivideByZero;
const TOO_LARGE: ErrorCode = ErrorCode::AmountTooLarge;
/// The most decimals an exact rate takes.
pub const MAX_EXACT_RATE_DECIMALS: u32 = 18;

#[derive(Debug, Clone, Copy, PartialEq)]
enum Token {
    Number(Ratio),
    Plus,
    Minus,
    Times,
    Divide,
    Open,
    Close,
}

#[derive(Debug, Clone, Copy, PartialEq)]
struct Ratio {
    numerator: i128,
    denominator: i128,
}

fn invalid(code: ErrorCode) -> StoreError {
    StoreError::Validation(code)
}

fn gcd(mut left: i128, mut right: i128) -> i128 {
    while right != 0 {
        (left, right) = (right, left.checked_rem(right).unwrap_or_default());
    }
    left.checked_abs().unwrap_or(1).max(1)
}

impl Ratio {
    fn new(numerator: i128, denominator: i128) -> Result<Self, StoreError> {
        if denominator == 0 {
            return Err(invalid(DIVIDE_BY_ZERO));
        }
        let sign = denominator.signum();
        let divisor = gcd(numerator, denominator);
        let reduce =
            |value: i128| Self::checked(value.checked_mul(sign).and_then(|signed| signed.checked_div(divisor)));
        Ok(Self { numerator: reduce(numerator)?, denominator: reduce(denominator)? })
    }

    fn checked(value: Option<i128>) -> Result<i128, StoreError> {
        value.ok_or_else(|| invalid(TOO_LARGE))
    }

    fn add(self, other: Self) -> Result<Self, StoreError> {
        let left = Self::checked(self.numerator.checked_mul(other.denominator))?;
        let right = Self::checked(other.numerator.checked_mul(self.denominator))?;
        let numerator = Self::checked(left.checked_add(right))?;
        Self::new(numerator, Self::checked(self.denominator.checked_mul(other.denominator))?)
    }

    fn negate(self) -> Result<Self, StoreError> {
        Ok(Self { numerator: Self::checked(self.numerator.checked_neg())?, denominator: self.denominator })
    }

    fn multiply(self, other: Self) -> Result<Self, StoreError> {
        Self::new(
            Self::checked(self.numerator.checked_mul(other.numerator))?,
            Self::checked(self.denominator.checked_mul(other.denominator))?,
        )
    }

    fn divide(self, other: Self) -> Result<Self, StoreError> {
        if other.numerator == 0 {
            return Err(invalid(DIVIDE_BY_ZERO));
        }
        self.multiply(Self { numerator: other.denominator, denominator: other.numerator })
    }

    fn round_to_minor(self, exponent: u32) -> Result<i128, StoreError> {
        let scale = Self::checked(DECIMAL_BASE.checked_pow(exponent))?;
        let scaled = Self::checked(self.numerator.checked_mul(scale))?;
        let quotient = Self::checked(scaled.checked_div(self.denominator))?;
        let remainder = Self::checked(scaled.checked_rem(self.denominator))?;
        let magnitude = Self::checked(remainder.checked_abs())?;
        if magnitude >= Self::checked(self.denominator.checked_sub(magnitude))? {
            Self::checked(quotient.checked_add(scaled.signum()))
        } else {
            Ok(quotient)
        }
    }
}

fn number(text: &str) -> Result<Ratio, StoreError> {
    let (whole, fraction) = text.split_once('.').unwrap_or((text, ""));
    if whole.is_empty() && fraction.is_empty() {
        return Err(invalid(INVALID));
    }
    let digits = format!("{whole}{fraction}");
    let numerator: i128 = digits.parse().map_err(|_| invalid(INVALID))?;
    let denominator = Ratio::checked(DECIMAL_BASE.checked_pow(fraction.len() as u32))?;
    Ratio::new(numerator, denominator)
}

fn tokenize(expression: &str) -> Result<Vec<Token>, StoreError> {
    let mut tokens = Vec::new();
    let mut characters = expression.chars().filter(|character| *character != ',').peekable();
    while let Some(character) = characters.next() {
        let token = match character {
            ' ' => continue,
            '+' => Token::Plus,
            '-' | '−' => Token::Minus,
            '*' | 'x' | 'X' | '×' => Token::Times,
            '/' | '÷' => Token::Divide,
            '(' => Token::Open,
            ')' => Token::Close,
            '0'..='9' | '.' => {
                let mut text = character.to_string();
                while let Some(next) = characters.peek().copied().filter(|next| next.is_ascii_digit() || *next == '.') {
                    text.push(next);
                    characters.next();
                }
                if text.matches('.').count() > 1 {
                    return Err(invalid(INVALID));
                }
                Token::Number(number(&text)?)
            }
            _ => return Err(invalid(INVALID)),
        };
        tokens.push(token);
    }
    Ok(tokens)
}

struct Parser {
    tokens: Vec<Token>,
    position: usize,
}

impl Parser {
    fn peek(&self) -> Option<Token> {
        self.tokens.get(self.position).copied()
    }

    fn next(&mut self) -> Option<Token> {
        let token = self.peek();
        self.advance();
        token
    }

    fn advance(&mut self) {
        self.position = self.position.saturating_add(1);
    }

    fn expression(&mut self) -> Result<Ratio, StoreError> {
        let mut value = self.term()?;
        while let Some(operator @ (Token::Plus | Token::Minus)) = self.peek() {
            self.advance();
            let right = self.term()?;
            value = if operator == Token::Plus { value.add(right)? } else { value.add(right.negate()?)? };
        }
        Ok(value)
    }

    fn term(&mut self) -> Result<Ratio, StoreError> {
        let mut value = self.factor()?;
        while let Some(operator @ (Token::Times | Token::Divide)) = self.peek() {
            self.advance();
            let right = self.factor()?;
            value = if operator == Token::Times { value.multiply(right)? } else { value.divide(right)? };
        }
        Ok(value)
    }

    fn parenthesized(&mut self) -> Result<Ratio, StoreError> {
        let value = self.expression()?;
        if self.next() == Some(Token::Close) {
            Ok(value)
        } else {
            Err(invalid(INVALID))
        }
    }

    fn factor(&mut self) -> Result<Ratio, StoreError> {
        match self.next() {
            Some(Token::Minus) => self.factor()?.negate(),
            Some(Token::Number(value)) => Ok(value),
            Some(Token::Open) => self.parenthesized(),
            _ => Err(invalid(INVALID)),
        }
    }
}

const INVALID_RATE: ErrorCode = ErrorCode::RateInvalid;
const CONVERTS_TO_ZERO: ErrorCode = ErrorCode::ConversionRoundsToZero;

pub fn parse_rate(rate: &str) -> Result<(), StoreError> {
    rate_ratio(rate).map(|_| ())
}

fn rate_ratio(rate: &str) -> Result<Ratio, StoreError> {
    let text = rate.trim();
    if text.is_empty() || !text.chars().all(|character| character.is_ascii_digit() || character == '.') {
        return Err(invalid(INVALID_RATE));
    }
    let value = number(text).map_err(|_| invalid(INVALID_RATE))?;
    if value.numerator <= 0 {
        return Err(invalid(INVALID_RATE));
    }
    Ok(value)
}

pub fn convert(amount_minor: u64, from_exponent: u32, rate: &str, to_exponent: u32) -> Result<u64, StoreError> {
    let scale = Ratio::checked(DECIMAL_BASE.checked_pow(from_exponent))?;
    let amount = Ratio::new(i128::from(amount_minor), scale)?;
    let minor = amount.multiply(rate_ratio(rate)?)?.round_to_minor(to_exponent)?;
    if minor <= 0 {
        return Err(invalid(CONVERTS_TO_ZERO));
    }
    u64::try_from(minor).map_err(|_| invalid(TOO_LARGE))
}

/// The shortest decimal rate (at most [`MAX_EXACT_RATE_DECIMALS`] decimals) that converts
/// `amount_minor` to exactly `main_minor` (a scanned purchase's printed main amount, decision 53);
/// `None` when none does.
pub fn exact_rate(amount_minor: u64, from_exponent: u32, main_minor: u64, to_exponent: u32) -> Option<String> {
    if amount_minor == 0 || main_minor == 0 {
        return None;
    }
    let denominator = i128::from(amount_minor).checked_mul(DECIMAL_BASE.checked_pow(to_exponent)?)?;
    (0..=MAX_EXACT_RATE_DECIMALS).find_map(|decimals| {
        let scale = DECIMAL_BASE.checked_pow(from_exponent.checked_add(decimals)?)?;
        let numerator = i128::from(main_minor).checked_mul(scale)?;
        let rounded = numerator.checked_add(denominator.checked_div(2)?)?.checked_div(denominator)?;
        let rate = decimal_text(rounded, decimals)?;
        (convert(amount_minor, from_exponent, &rate, to_exponent).ok() == Some(main_minor)).then_some(rate)
    })
}

/// `value` / 10^`decimals` as decimal text (`583`, 1 → `58.3`; `375`, 3 → `0.375`).
fn decimal_text(value: i128, decimals: u32) -> Option<String> {
    if value <= 0 {
        return None;
    }
    let width = usize::try_from(decimals).ok()?.checked_add(1)?;
    let digits = format!("{value:0width$}");
    let split = digits.len().checked_sub(usize::try_from(decimals).ok()?)?;
    let (whole, fraction) = (digits.get(..split)?, digits.get(split..)?);
    Some(if fraction.is_empty() { whole.to_string() } else { format!("{whole}.{fraction}") })
}

/// Whether `main_minor` is within `percent` % of `amount_minor` converted at `rate` (the same
/// rounding as [`convert`]): a scanned pair's main side against the day's rate (decision 53).
pub fn within_percent(
    amount_minor: u64,
    from_exponent: u32,
    main_minor: u64,
    to_exponent: u32,
    rate: &str,
    percent: u32,
) -> bool {
    let Ok(expected) = convert(amount_minor, from_exponent, rate, to_exponent) else { return false };
    let gap = i128::from(main_minor).checked_sub(i128::from(expected)).map(i128::unsigned_abs);
    let allowed = u128::from(expected).checked_mul(u128::from(percent));
    match (gap.and_then(|gap| gap.checked_mul(PERCENT)), allowed) {
        (Some(gap), Some(allowed)) => gap <= allowed,
        _ => false,
    }
}

const PERCENT: u128 = 100;

pub fn evaluate_amount(expression: &str, exponent: u32) -> Result<u64, StoreError> {
    let minor = evaluate_minor(expression, exponent)?;
    if minor <= 0 {
        return Err(invalid(NOT_POSITIVE));
    }
    u64::try_from(minor).map_err(|_| invalid(TOO_LARGE))
}

/// Like [`evaluate_amount`], but zero is allowed: a limit of nothing (a what-if's monthly cap).
pub fn evaluate_limit(expression: &str, exponent: u32) -> Result<u64, StoreError> {
    let minor = evaluate_minor(expression, exponent)?;
    if minor < 0 {
        return Err(invalid(NOT_POSITIVE));
    }
    u64::try_from(minor).map_err(|_| invalid(TOO_LARGE))
}

fn evaluate_minor(expression: &str, exponent: u32) -> Result<i128, StoreError> {
    let mut parser = Parser { tokens: tokenize(expression)?, position: 0 };
    let value = parser.expression()?;
    if parser.position != parser.tokens.len() {
        return Err(invalid(INVALID));
    }
    value.round_to_minor(exponent)
}

#[cfg(test)]
mod tests {
    use crate::error::{ErrorCode, StoreError};
    use crate::expression::{convert, evaluate_amount, evaluate_limit, exact_rate, within_percent};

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
    fn an_exact_rate_converts_the_amount_to_the_printed_main_amount() {
        assert_eq!(exact_rate(1_549, 2, 89_900, 2).as_deref(), Some("58.0374"));
        assert_eq!(exact_rate(1_000, 2, 58_000, 2).as_deref(), Some("58"));
        assert_eq!(exact_rate(1_200, 0, 45_000, 2).as_deref(), Some("0.375"));
        for (amount, from, main, to) in
            [(1_549, 2, 89_900, 2), (1, 2, 123_456_789, 2), (999_999, 0, 7, 2), (3, 3, 1, 0)]
        {
            let rate = exact_rate(amount, from, main, to).unwrap();
            assert_eq!(convert(amount, from, &rate, to).unwrap(), main, "{rate}");
        }
        assert_eq!(exact_rate(0, 2, 100, 2), None);
        assert_eq!(exact_rate(100, 2, 0, 2), None);
    }

    fn pesos(expression: &str) -> u64 {
        evaluate_amount(expression, 2).unwrap()
    }

    fn rejected(expression: &str) -> bool {
        matches!(evaluate_amount(expression, 2), Err(StoreError::Validation(_)))
    }

    #[test]
    fn a_limit_may_be_zero_but_never_negative_blank_or_a_lone_dot() {
        assert_eq!(evaluate_limit("0", 2).unwrap(), 0);
        assert_eq!(evaluate_limit("0.00", 2).unwrap(), 0);
        assert_eq!(evaluate_limit("3,000", 2).unwrap(), 300_000);
        for negative in ["-500", "5-10", "-0.01"] {
            assert!(
                matches!(evaluate_limit(negative, 2), Err(StoreError::Validation(ErrorCode::AmountNotPositive))),
                "{negative}"
            );
        }
        for bad in ["", ".", "-500", "abc", "1e", "5-10"] {
            assert!(matches!(evaluate_limit(bad, 2), Err(StoreError::Validation(_))), "{bad}");
        }
        assert!(matches!(evaluate_amount("0", 2), Err(StoreError::Validation(_))));
    }

    #[test]
    fn plain_amounts_become_minor_units() {
        assert_eq!(pesos("245"), 24_500);
        assert_eq!(pesos("1128.75"), 112_875);
        assert_eq!(pesos(" 12.5 "), 1_250);
        assert_eq!(pesos("1,250.50"), 125_050);
    }

    #[test]
    fn operators_follow_precedence_and_parentheses() {
        assert_eq!(pesos("120+35*2"), 19_000);
        assert_eq!(pesos("(120+35)*2"), 31_000);
        assert_eq!(pesos("100-25.5"), 7_450);
        assert_eq!(pesos("1000/3"), 33_333);
        assert_eq!(pesos("2x150"), 30_000);
        assert_eq!(pesos("300÷4"), 7_500);
        assert_eq!(pesos("-20+50"), 3_000);
    }

    #[test]
    fn results_round_half_away_from_zero_to_the_currency_exponent() {
        assert_eq!(pesos("10/8"), 125);
        assert_eq!(pesos("0.005"), 1);
        assert_eq!(evaluate_amount("1000/3", 0).unwrap(), 333);
        assert_eq!(evaluate_amount("2.5", 0).unwrap(), 3);
        assert_eq!(evaluate_amount("1.2345", 3).unwrap(), 1_235);
    }

    #[test]
    fn convert_scales_between_exponents_with_half_up_rounding() {
        use crate::expression::convert;
        assert_eq!(convert(2_000, 2, "63.813", 2).unwrap(), 127_626);
        assert_eq!(convert(1_500, 0, "0.39875", 2).unwrap(), 59_813);
        assert_eq!(convert(12_762, 2, "0.01567", 2).unwrap(), 200);
        assert!(convert(1, 0, "0.0001", 2).is_err());
        assert!(convert(100, 2, "-1", 2).is_err());
        assert!(convert(100, 2, "1/2", 2).is_err());
    }

    #[test]
    fn bad_expressions_are_validation_errors() {
        for expression in ["", "abc", "1+", "(1+2", "1+2)", "5/0", "10-20", "0", "1..2", "**3"] {
            assert!(rejected(expression), "{expression} should be rejected");
        }
    }

    #[test]
    fn a_remainder_above_half_the_integer_range_still_rounds_half_up() {
        assert_eq!(evaluate_amount("0.00999999999999999999999999999999999999", 2).unwrap(), 1);
        assert_eq!(crate::expression::convert(1, 0, "0.00999999999999999999999999999999999999", 2).unwrap(), 1);
    }

    #[test]
    fn results_at_the_edge_of_the_integer_range_are_too_large_instead_of_a_crash() {
        for expression in
            ["-18446744073709551616*9223372036854775808/-1", "-(-170141183460469231731687303715884105727-1)"]
        {
            assert_eq!(evaluate_amount(expression, 2).unwrap_err().to_string(), "amount is too large", "{expression}");
        }
    }
}
