//! Domain error types. We add variants as the rules demand them — don't invent
//! errors you don't yet raise (that's the TDD rhythm).

use thiserror::Error;

/// The ways a single `Expense` can fail validation.
///
/// `#[derive(Error)]` (from the `thiserror` crate) writes the `std::error::Error`
/// impl for us, and each `#[error("…")]` string becomes the `Display` output —
/// so we get proper, printable error types without boilerplate.
#[derive(Debug, Clone, PartialEq, Eq, Error)]
pub enum ValidationError {
    #[error("invalid currency code: {code}")]
    InvalidCurrency { code: u16 },

    #[error("amount must be positive")]
    AmountMustBeNonZero,

    #[error("note exceeds the maximum length of {max} characters")]
    NoteTooLong { max: usize },

    #[error("tags exceeds the maximum count of {max} characters")]
    TagsTooLong { max: usize },
}
