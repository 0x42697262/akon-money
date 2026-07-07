//! The `Expense` value type — money, modeled without floats.

use chrono::{DateTime, Utc};

use crate::error::ValidationError;
use crate::iso4217;

const MAX_NOTE_LEN: usize = 64;
const MAX_TAGS_COUNT: usize = 8;

/// A validated expense.
///
/// The fields are **private**, and the only constructor is `new`, which
/// validates. So if you're holding an `Expense`, it is *by construction* valid
/// — there's no way to build an invalid one. (This is the "parse, don't
/// validate" idea: push checks to the boundary, then trust the type.)
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct Expense {
    amount_minor: u64, // minor units, e.g. cents. `u64` makes negatives impossible.
    currency: u16,     // ISO-4217 *numeric* code, e.g. 840 = USD.
    tags: Vec<String>,
    note: String,
    occurred_at: DateTime<Utc>,
}

impl Expense {
    pub fn new(
        amount_minor: u64,
        currency: u16,
        tags: Vec<String>,
        note: &str,
        occurred_at: DateTime<Utc>,
    ) -> Result<Self, ValidationError> {
        if amount_minor == 0 {
            return Err(ValidationError::AmountMustBeNonZero);
        }

        if note.chars().count() > MAX_NOTE_LEN {
            return Err(ValidationError::NoteTooLong { max: MAX_NOTE_LEN });
        }

        if iso4217::lookup(currency).is_none() {
            return Err(ValidationError::InvalidCurrency { code: currency });
        }

        if tags.len() > MAX_TAGS_COUNT {
            return Err(ValidationError::TagsTooLong {
                max: MAX_TAGS_COUNT,
            });
        }

        Ok(Self {
            amount_minor,
            currency,
            tags,
            note: note.to_string(),
            occurred_at,
        })
    }

    // Fields are private, so we expose read-only getters.
    // `&self` = borrow, don't consume. `u16`/`u64` are `Copy`, so we return them
    // by value; for `tags` we lend a slice view (`&[String]`) without cloning.
    pub fn amount_minor(&self) -> u64 {
        self.amount_minor
    }
    pub fn currency(&self) -> u16 {
        self.currency
    }
    pub fn tags(&self) -> &[String] {
        &self.tags
    }
    pub fn note(&self) -> &str {
        &self.note
    }
    pub fn occurred_at(&self) -> DateTime<Utc> {
        self.occurred_at
    }
}

// `#[cfg(test)]` = compile this module only when running tests.
#[cfg(test)]
mod tests {
    use super::*;

    fn now() -> DateTime<Utc> {
        Utc::now()
    }

    #[test]
    fn rejects_zero_amount_minor() {
        let result = Expense::new(0, 840, vec![], "lunch", now());
        assert_eq!(result, Err(ValidationError::AmountMustBeNonZero));
    }

    #[test]
    fn rejects_invalid_currency() {
        let result = Expense::new(100, 1234, vec![], "lunch", now());
        assert_eq!(result, Err(ValidationError::InvalidCurrency { code: 1234 }));
    }

    #[test]
    fn rejects_overlong_note() {
        let long_note = "a".repeat(MAX_NOTE_LEN + 1);
        let result = Expense::new(100, 840, vec![], &long_note, now());
        assert!(matches!(result, Err(ValidationError::NoteTooLong { .. })));
    }

    #[test]
    fn accepts_a_valid_expense() {
        let e = Expense::new(1299, 840, vec!["food".to_string()], "lunch", now()).unwrap();
        assert_eq!(e.amount_minor(), 1299);
        assert_eq!(e.currency(), 840);
        assert_eq!(e.tags().len(), 1);
        assert_eq!(e.tags()[0].as_str(), "food");
        assert_eq!(e.note(), "lunch");
    }

    #[test]
    fn accepts_note_at_max_length() {
        let note = "a".repeat(MAX_NOTE_LEN);

        let result = Expense::new(100, 840, vec![], &note, now());
        assert!(result.is_ok());
    }

    #[test]
    fn accepts_minimum_positive_amount() {
        let result = Expense::new(1, 840, vec![], "x", now());

        assert!(result.is_ok());
    }

    #[test]
    fn rejects_unknown_but_three_digit_currency() {
        let result = Expense::new(100, 996, vec![], "lunch", now());

        assert_eq!(result, Err(ValidationError::InvalidCurrency { code: 996 }));
    }

    #[test]
    fn preserves_tags() {
        let e = Expense::new(
            100,
            840,
            vec!["food".to_string(), "work".to_string()],
            "lunch",
            now(),
        )
        .unwrap();

        assert_eq!(e.tags().len(), 2);
        assert!(e.tags().contains(&"food".to_string()));
        assert!(e.tags().contains(&"work".to_string()));
    }

    #[test]
    fn accepts_empty_tags() {
        let e = Expense::new(100, 840, Vec::new(), "lunch", now()).unwrap();

        assert!(e.tags().is_empty());
    }
    #[test]
    fn accepts_max_tags_count() {
        let tags = (0..MAX_TAGS_COUNT).map(|i| format!("tag{i}")).collect();

        let result = Expense::new(100, 840, tags, "lunch", now());

        assert!(result.is_ok());
    }

    #[test]
    fn rejects_too_many_tags() {
        let tags = (0..MAX_TAGS_COUNT + 1).map(|i| format!("tag{i}")).collect();
        let result = Expense::new(100, 840, tags, "party", now());

        assert!(matches!(result, Err(ValidationError::TagsTooLong { .. })));
    }

    #[test]
    fn accepts_empty_note() {
        let result = Expense::new(100, 840, vec![], "", now());

        assert!(result.is_ok());
    }

    #[test]
    fn preserves_occurred_at() {
        let occurred_at = now();

        let e = Expense::new(100, 840, vec![], "lunch", occurred_at).unwrap();

        assert_eq!(e.occurred_at(), occurred_at);
    }
}
